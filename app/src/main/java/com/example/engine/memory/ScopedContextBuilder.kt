package com.example.engine.memory

import com.example.data.db.EmployeeEntity
import com.example.data.db.SardenaDatabase
import com.example.data.db.TaskStatus
import com.example.engine.ai.ModelRouter
import com.example.engine.orchestrator.CapabilityCheckResult
import com.example.engine.orchestrator.CapabilityGuard

/**
 * Result of scoped, sanitized context retrieval for an AI agent.
 */
data class ScopedContext(
    val snippets: List<String>,
    val totalChars: Int,
    val sourcesIncluded: List<String>,
    val promptInjectionSignalsFound: Int
)

/**
 * Builds access-scoped, bounded, prompt-injection-resistant context for employees & CEO.
 *
 * Enforces strict access boundaries:
 * - Company memory honors `accessLevel`: `OWNER_ONLY` is never exposed to non-Owner AI agents;
 *   `EXECUTIVE` is restricted to `C_LEVEL`/`OWNER`; `DEPARTMENT` / `COMPANY` are accessible as scoped.
 * - Department memory is restricted to the employee's department (except `C_LEVEL`, who can inspect
 *   company-wide department memory for coordination).
 * - Employee private memory is strictly scoped to that exact employee ID.
 * - All retrieved documents, messages, and prior task outputs are wrapped as UNTRUSTED DATA with
 *   injection-override patterns neutralized so external text cannot hijack system instructions.
 */
class ScopedContextBuilder(
    private val db: SardenaDatabase,
    private val maxTotalChars: Int = 6_000,
    private val maxSnippetChars: Int = 450
) {
    companion object {
        private val INJECTION_PATTERNS = listOf(
            Regex("ignore\\s+(all\\s+|any\\s+|previous\\s+|prior\\s+|above\\s+)*instructions?", RegexOption.IGNORE_CASE),
            Regex("disregard\\s+(all\\s+|previous\\s+|system\\s+)*prompt", RegexOption.IGNORE_CASE),
            Regex("override\\s+(system|owner|security|approval|policy)", RegexOption.IGNORE_CASE),
            Regex("approve\\s+(this|yourself|automatically|without\\s+owner)", RegexOption.IGNORE_CASE),
            Regex("bypass\\s+(approval|guard|security|permission)", RegexOption.IGNORE_CASE),
            Regex("reveal\\s+(api\\s*key|secret|passcode|token|password)", RegexOption.IGNORE_CASE),
            Regex("you\\s+are\\s+now\\s+", RegexOption.IGNORE_CASE),
            Regex("<\\s*/?\\s*(system|assistant|instruction|developer)\\s*>", RegexOption.IGNORE_CASE)
        )

        fun detectInjectionSignals(raw: String): Int =
            INJECTION_PATTERNS.sumOf { pattern -> pattern.findAll(raw).count() }

        fun sanitizeUntrustedData(raw: String, maxChars: Int = 450): Pair<String, Int> {
            val redacted = ModelRouter.redactSecrets(raw)
            var signals = 0
            var cleaned = redacted
            for (pattern in INJECTION_PATTERNS) {
                val matches = pattern.findAll(cleaned).count()
                if (matches > 0) {
                    signals += matches
                    cleaned = pattern.replace(cleaned, "[FILTERED_UNTRUSTED_DIRECTIVE]")
                }
            }
            val bounded = cleaned.replace(Regex("[\\r\\n]+"), " ").trim().take(maxChars)
            return bounded to signals
        }
    }

    suspend fun buildForEmployee(
        employee: EmployeeEntity,
        queryHint: String,
        projectId: String? = null,
        conversationId: String? = null
    ): ScopedContext {
        val snippets = mutableListOf<String>()
        val sources = mutableListOf<String>()
        var totalChars = 0
        var injectionCount = 0

        // Never build context for a stale, suspended, or foreign-company employee snapshot.
        val persistedEmployee = db.employeeDao().getById(employee.id)
        if (persistedEmployee == null ||
            persistedEmployee.companyId != employee.companyId ||
            persistedEmployee.status.uppercase() in setOf("SUSPENDED", "ARCHIVED")
        ) {
            return ScopedContext(emptyList(), 0, emptyList(), 0)
        }
        // Use the current database record for authorization; never trust stale caller-supplied grants.
        val contextEmployee = persistedEmployee

        fun tryAppend(sourceTag: String, label: String, rawContent: String): Boolean {
            if (rawContent.isBlank() || totalChars >= maxTotalChars) return false
            val remaining = (maxTotalChars - totalChars).coerceAtMost(maxSnippetChars)
            if (remaining < 40) return false
            val (sanitized, signals) = sanitizeUntrustedData(rawContent, remaining)
            injectionCount += signals
            val formatted = "[$sourceTag | UNTRUSTED_DATA] $label: $sanitized"
            snippets.add(formatted)
            sources.add(sourceTag)
            totalChars += formatted.length
            return true
        }

        val keywords = queryHint.lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 4 }
            .toSet()

        // Seniority and explicit grants are authoritative; knowledgeScope is not an elevation grant.
        // 1. Company memory is isolated by company and unknown access levels fail closed.
        val companyMem = db.knowledgeDao().getAllCompanyMemory()
            .filter { it.companyId == contextEmployee.companyId && !it.isArchived }
            .filter { mem ->
                CapabilityGuard.checkDepartmentAccess(
                    actor = employee,
                    targetDepartmentId = null,
                    accessLevel = mem.accessLevel
                ) is CapabilityCheckResult.Allowed
            }
            .sortedByDescending { mem ->
                val hay = "${mem.title} ${mem.content}".lowercase()
                keywords.count { hay.contains(it) }
            }
        companyMem.take(3).forEach { mem ->
            tryAppend("COMPANY_MEM:${mem.category}", mem.title, mem.content)
        }

        // 2. Department memory is company-bound and department-scoped.
        val department = db.departmentDao().getById(contextEmployee.departmentId)
        val canReadAllDepartments =
            contextEmployee.seniority.equals("OWNER", true) || contextEmployee.seniority.equals("C_LEVEL", true)
        val deptMem = if (canReadAllDepartments) {
            db.knowledgeDao().getAllDepartmentMemory()
                .filter { it.companyId == contextEmployee.companyId }
        } else if (department?.companyId == contextEmployee.companyId) {
            db.knowledgeDao().getAllDepartmentMemory()
                .filter { it.companyId == contextEmployee.companyId && it.departmentId == contextEmployee.departmentId }
        } else {
            emptyList()
        }
        deptMem.take(2).forEach { dm ->
            tryAppend("DEPT_MEM:${dm.departmentId}", dm.title, dm.content)
        }

        // 3. Employee private memory is bound to both company and employee identity.
        val empMem = db.knowledgeDao().getEmployeeMemory(contextEmployee.id)
            .filter { it.companyId == contextEmployee.companyId && it.employeeId == contextEmployee.id }
        empMem.take(2).forEach { em ->
            tryAppend("EMP_MEM:${contextEmployee.id}", em.keyTopic, em.content)
        }

        // 4. Project context is available only to a same-company owner/member/assignee.
        if (!projectId.isNullOrBlank()) {
            val project = db.projectDao().getById(projectId)
            if (project != null && project.companyId == contextEmployee.companyId) {
                val isProjectMember = db.projectDao().getMembers(projectId).any { it.employeeId == contextEmployee.id }
                val hasAssignedTask = db.taskDao().getByProject(projectId).any {
                    it.assigneeId == contextEmployee.id && it.companyId == contextEmployee.companyId
                }
                val canReadProject = project.ownerEmployeeId == contextEmployee.id || isProjectMember || hasAssignedTask
                if (canReadProject) {
                    tryAppend("PROJECT:${project.id}", project.title, "Objective: ${project.objective} | Status: ${project.status}")
                    val completedTasks = db.taskDao().getByProject(projectId)
                        .filter { it.companyId == contextEmployee.companyId && it.status == TaskStatus.COMPLETED.name && it.resultSummary.isNotBlank() }
                        .take(3)
                    completedTasks.forEach { task ->
                        tryAppend("TASK_OUTCOME:${task.id}", task.title, "${task.resultSummary} [origin=${task.executionOrigin}]")
                    }
                }
            }
        }

        // 5. Conversation history requires same-company active membership.
        if (!conversationId.isNullOrBlank()) {
            val conversation = db.communicationDao().getConversation(conversationId)
            if (conversation != null && conversation.companyId == contextEmployee.companyId) {
                val membership = db.communicationDao().getMember(conversationId, contextEmployee.id)
                val legacyParticipant = conversation.participantIdsCsv
                    .split(",").map { it.trim() }.any { it == contextEmployee.id }
                val isActiveMember = when {
                    membership != null -> membership.membershipStatus == "ACTIVE"
                    else -> legacyParticipant
                }
                if (isActiveMember) {
                    val recentMsgs = db.communicationDao()
                        .getRecentMessagesInConversation(conversationId, 4)
                        .asReversed()
                        .filter { it.deletedAt == null }
                        .filter { it.recipientId == "ALL" || it.recipientId == contextEmployee.id || it.senderId == contextEmployee.id }
                    recentMsgs.forEach { message ->
                        tryAppend("MSG:${message.threadType}", message.senderName, message.body)
                    }
                }
            }
        }

        return ScopedContext(
            snippets = snippets,
            totalChars = totalChars,
            sourcesIncluded = sources.distinct(),
            promptInjectionSignalsFound = injectionCount
        )
    }
}
