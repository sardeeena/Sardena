package com.example.engine.memory

import com.example.data.db.EmployeeEntity
import com.example.data.db.SardenaDatabase
import com.example.data.db.TaskStatus
import com.example.engine.ai.ModelRouter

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

        val isExecutive = employee.seniority in setOf("C_LEVEL", "OWNER") ||
            employee.knowledgeScope.equals("COMPANY", ignoreCase = true)

        // 1. Company memory (strictly filtered by accessLevel)
        val companyMem = db.knowledgeDao().getAllCompanyMemory()
            .filter { !it.isArchived }
            .filter { mem ->
                when (mem.accessLevel.uppercase()) {
                    "OWNER_ONLY" -> employee.seniority == "OWNER"
                    "EXECUTIVE" -> isExecutive
                    "RESTRICTED" -> isExecutive || employee.permissionsCsv.contains("READ_RESTRICTED")
                    else -> true // COMPANY / PUBLIC
                }
            }
            .sortedByDescending { mem ->
                val hay = "${mem.title} ${mem.content}".lowercase()
                keywords.count { hay.contains(it) }
            }
        companyMem.take(3).forEach { mem ->
            tryAppend("COMPANY_MEM:${mem.category}", mem.title, mem.content)
        }

        // 2. Department memory (strictly isolated to own department unless C-level/OWNER)
        val deptMem = if (employee.seniority == "OWNER" || employee.seniority == "C_LEVEL") {
            db.knowledgeDao().getAllDepartmentMemory()
        } else {
            db.knowledgeDao().getDepartmentMemory(employee.departmentId)
        }
        deptMem.take(2).forEach { dm ->
            tryAppend("DEPT_MEM:${dm.departmentId}", dm.title, dm.content)
        }

        // 3. Employee private memory (strictly isolated to this employeeId)
        val empMem = db.knowledgeDao().getEmployeeMemory(employee.id)
        empMem.take(2).forEach { em ->
            tryAppend("EMP_MEM:${employee.id}", em.keyTopic, em.content)
        }

        // 4. Shared project context & prior completed task outcomes
        if (!projectId.isNullOrBlank()) {
            val project = db.projectDao().getById(projectId)
            if (project != null) {
                tryAppend("PROJECT:${project.id}", project.title, "Objective: ${project.objective} | Status: ${project.status}")
            }
            val completedTasks = db.taskDao().getByProject(projectId)
                .filter { it.status == TaskStatus.COMPLETED.name && it.resultSummary.isNotBlank() }
                .take(3)
            completedTasks.forEach { t ->
                tryAppend("TASK_OUTCOME:${t.id}", t.title, "${t.resultSummary} [origin=${t.executionOrigin}]")
            }
        }

        // 5. Recent conversation history (bounded)
        if (!conversationId.isNullOrBlank()) {
            val recentMsgs = db.communicationDao().getRecentMessagesInConversation(conversationId, 4).reversed()
            recentMsgs.forEach { m ->
                tryAppend("MSG:${m.threadType}", m.senderName, m.body)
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
