package com.example.engine.collaboration

import com.example.data.db.*
import com.example.engine.ai.AiRequest
import com.example.engine.ai.InferenceBackendKind
import com.example.engine.ai.ModelRouter
import com.example.engine.ai.RoutedGenerationResult
import com.example.engine.godot.GodotBridgeSyncManager
import com.example.engine.godot.OfficeEvent
import com.example.engine.godot.OfficeEventType
import com.example.engine.memory.ScopedContextBuilder
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class DiscussionRoundResult(
    val discussion: DiscussionEntity,
    val contributionsAdded: List<DiscussionContributionEntity>,
    val consensusReached: Boolean,
    val supportRatio: Float,
    val escalated: Boolean,
    val reason: String
)

/**
 * M9 bounded multi-agent discussion and collaboration engine.
 *
 * Supports:
 * - Cross-department participant selection (never limited to 3–4 agents)
 * - Configurable limits: max rounds, token budget, timeout, retries, queue backpressure
 * - Role-aware contributions (PROPOSAL, EVIDENCE, CHALLENGE, BUDGET_CHECK, REVISION, SYNTHESIS)
 * - Disagreement / stance tracking (`SUPPORT`, `OPPOSE`, `CONCERN`, `NEUTRAL`)
 * - Consensus detection + preserved minority opinions JSON
 * - Escalation of unresolved disagreements to manager / executive / Owner
 * - Truthful execution origin per contribution (`REAL_LOCAL_LLM`, `REMOTE_LLM`, `DETERMINISTIC_OFFLINE`)
 * - Strict prompt-injection sanitization and Emergency Stop enforcement
 */
class MultiAgentDiscussionEngine(
    private val db: SardenaDatabase,
    private val modelRouter: ModelRouter,
    private val contextBuilder: ScopedContextBuilder,
    private val commEngine: AgentCommunicationEngine,
    private val godotSyncManager: GodotBridgeSyncManager? = null
) {
    companion object {
        const val STANCE_SUPPORT = "SUPPORT"
        const val STANCE_OPPOSE = "OPPOSE"
        const val STANCE_CONCERN = "CONCERN"
        const val STANCE_NEUTRAL = "NEUTRAL"

        fun computeSupportRatio(stances: Collection<String>): Float {
            if (stances.isEmpty()) return 0f
            val supportCount = stances.count { it.equals(STANCE_SUPPORT, ignoreCase = true) }
            return supportCount.toFloat() / stances.size.toFloat()
        }

        fun extractStance(text: String): String {
            val upper = text.uppercase()
            return when {
                upper.contains("STANCE: OPPOSE") || upper.contains("[OPPOSE]") -> STANCE_OPPOSE
                upper.contains("STANCE: CONCERN") || upper.contains("[CONCERN]") -> STANCE_CONCERN
                upper.contains("STANCE: SUPPORT") || upper.contains("[SUPPORT]") -> STANCE_SUPPORT
                else -> STANCE_NEUTRAL
            }
        }
    }

    suspend fun getOrCreateLimits(companyId: String): CollaborationLimitsEntity {
        val existing = db.m9Dao().getCollaborationLimits(companyId)
        if (existing != null) return existing
        val company = db.companyDao().getPrimaryCompany()
        val defaults = CollaborationLimitsEntity(
            companyId = companyId,
            maxConcurrentAgents = company?.maxConcurrency ?: 2
        )
        db.m9Dao().upsertCollaborationLimits(defaults)
        return defaults
    }

    suspend fun startDiscussion(
        title: String,
        objective: String,
        initiatorEmployeeId: String,
        participantIds: List<String>,
        projectId: String? = null,
        taskId: String? = null,
        teamId: String? = null,
        escalationTargetId: String? = null,
        maxRoundsOverride: Int? = null,
        maxTokensOverride: Int? = null,
        consensusThresholdOverride: Float? = null,
        now: Long = System.currentTimeMillis()
    ): DiscussionEntity {
        require(title.isNotBlank()) { "Discussion title is required." }
        require(objective.isNotBlank()) { "Discussion objective is required." }
        val company = db.companyDao().getPrimaryCompany()
            ?: throw IllegalStateException("Company is not initialized.")
        require(!company.isPaused) { "Emergency Stop is active. Discussions cannot start while paused." }

        val limits = getOrCreateLimits(company.id)
        val activeCount = db.m9Dao().countActiveDiscussions()
        require(activeCount < limits.maxDiscussionQueueSize) {
            "Discussion queue limit reached ($activeCount/${limits.maxDiscussionQueueSize}). Close or resolve active discussions first."
        }

        val activeParticipants = (listOf(initiatorEmployeeId) + participantIds)
            .distinct()
            .filter { it != CompanySeeder.OWNER_ID }
            .mapNotNull { id ->
                db.employeeDao().getById(id)?.takeIf {
                    it.companyId == company.id && it.status !in setOf("SUSPENDED", "ARCHIVED")
                }
            }
        require(activeParticipants.size >= 2) {
            "A multi-agent discussion requires at least 2 active employees."
        }

        val deptsById = db.departmentDao().getAll().associateBy { it.id }
        val channel = commEngine.ensureDepartmentOrProjectChannel(
            initiatorId = initiatorEmployeeId,
            title = "Discussion: ${title.take(60)}",
            conversationType = "DISCUSSION",
            participantIds = activeParticipants.map { it.id },
            purpose = objective,
            projectId = projectId,
            taskId = taskId,
            isTemporary = true,
            now = now
        )

        val discussion = DiscussionEntity(
            id = "disc-${UUID.randomUUID().toString().take(10)}",
            companyId = company.id,
            title = title.trim().take(120),
            objective = objective.trim().take(1200),
            conversationId = channel.id,
            teamId = teamId,
            projectId = projectId,
            taskId = taskId,
            initiatorEmployeeId = initiatorEmployeeId,
            escalationTargetId = escalationTargetId ?: "emp-ceo",
            status = "OPEN",
            currentRound = 0,
            maxRounds = (maxRoundsOverride ?: limits.maxDiscussionRounds).coerceIn(1, 8),
            maxTokenBudget = (maxTokensOverride ?: limits.maxDiscussionTokens).coerceIn(300, 32_000),
            tokensUsed = 0,
            timeoutMs = limits.discussionTimeoutMs.coerceIn(5_000L, 120_000L),
            maxRetries = limits.maxDiscussionRetries.coerceIn(0, 3),
            consensusThreshold = (consensusThresholdOverride ?: limits.consensusThreshold).coerceIn(0.5f, 1.0f),
            startedAt = now,
            updatedAt = now
        )
        db.m9Dao().upsertDiscussion(discussion)
        db.m9Dao().upsertDiscussionParticipants(
            activeParticipants.map { emp ->
                val deptCode = deptsById[emp.departmentId]?.code?.uppercase().orEmpty()
                val role = when {
                    emp.id == initiatorEmployeeId -> "MODERATOR"
                    deptCode == "FIN" || emp.jobTitle.contains("Finance", true) -> "FINANCE_CHECK"
                    emp.seniority in setOf("DIRECTOR", "MANAGER") -> "REVIEWER"
                    else -> "CONTRIBUTOR"
                }
                DiscussionParticipantEntity(
                    discussionId = discussion.id,
                    employeeId = emp.id,
                    departmentId = emp.departmentId,
                    roleInDiscussion = role,
                    stance = STANCE_NEUTRAL,
                    joinedAt = now
                )
            }
        )

        db.governanceDao().insertAuditLog(
            AuditLogEntity(
                id = "aud-${UUID.randomUUID()}",
                companyId = company.id,
                actorId = initiatorEmployeeId,
                actorName = initiatorEmployeeId,
                action = "DISCUSSION_STARTED",
                targetType = "DISCUSSION",
                targetId = discussion.id,
                details = "Started '${discussion.title}' with ${activeParticipants.size} participant(s), maxRounds=${discussion.maxRounds}, tokenBudget=${discussion.maxTokenBudget}.",
                timestamp = now
            )
        )

        godotSyncManager?.stampAndDispatch(
            OfficeEvent(
                id = "evt-disc-start-${discussion.id}",
                type = OfficeEventType.DISCUSSION_STARTED,
                employeeId = initiatorEmployeeId,
                targetZone = "CONFERENCE",
                label = "Discussion: ${discussion.title}",
                timestamp = now,
                taskId = taskId,
                metadata = mapOf("discussionId" to discussion.id, "participants" to activeParticipants.size.toString())
            )
        )
        return discussion
    }

    /**
     * Executes one bounded round across all active discussion participants, tracks stances,
     * checks consensus or token/round limits, preserves minority opinions, and escalates if unresolved.
     */
    suspend fun runDiscussionRound(
        discussionId: String,
        stanceOverrides: Map<String, String> = emptyMap(),
        allowDeterministicFallback: Boolean = true,
        now: Long = System.currentTimeMillis()
    ): DiscussionRoundResult {
        val company = db.companyDao().getPrimaryCompany()
            ?: throw IllegalStateException("Company is not initialized.")
        val disc = db.m9Dao().getDiscussionById(discussionId)
            ?: throw IllegalArgumentException("Discussion not found: $discussionId")
        require(!company.isPaused) { "Emergency Stop is active; discussion execution halted." }
        require(disc.status in setOf("OPEN", "IN_PROGRESS")) {
            "Discussion '${disc.title}' is already ${disc.status}."
        }
        if (disc.currentRound >= disc.maxRounds) {
            return finalizeEscalated(disc, "Maximum discussion rounds (${disc.maxRounds}) reached without consensus.", now)
        }
        if (disc.tokensUsed >= disc.maxTokenBudget) {
            return finalizeEscalated(disc, "Token budget exhausted (${disc.tokensUsed}/${disc.maxTokenBudget}).", now)
        }

        val participants = db.m9Dao().getDiscussionParticipants(discussionId)
        val priorContributions = db.m9Dao().getContributions(discussionId)
        val nextRound = disc.currentRound + 1
        val newContributions = mutableListOf<DiscussionContributionEntity>()
        val updatedStances = mutableMapOf<String, String>()
        var tokensAdded = 0

        for (p in participants) {
            // Re-check Emergency Stop before every agent turn
            if (db.companyDao().getPrimaryCompany()?.isPaused == true) {
                val halted = disc.copy(status = "ESCALATED", currentRound = nextRound, finalDecision = "Halted by Emergency Stop.", updatedAt = now, closedAt = now)
                db.m9Dao().upsertDiscussion(halted)
                return DiscussionRoundResult(halted, newContributions, consensusReached = false, supportRatio = 0f, escalated = true, reason = "Emergency Stop triggered.")
            }
            val emp = db.employeeDao().getById(p.employeeId) ?: continue
            if (emp.status in setOf("SUSPENDED", "ARCHIVED")) continue
            if (disc.tokensUsed + tokensAdded >= disc.maxTokenBudget) break

            val scopedCtx = contextBuilder.buildForEmployee(emp, disc.objective, projectId = disc.projectId, conversationId = disc.conversationId)
            val peerSummary = priorContributions.takeLast(6).joinToString(" | ") { prev ->
                val (clean, _) = ScopedContextBuilder.sanitizeUntrustedData(prev.content, 160)
                "R${prev.roundNumber} ${prev.employeeId} [${prev.stance}]: $clean"
            }

            val contributionType = when {
                nextRound == 1 && p.roleInDiscussion == "MODERATOR" -> "PROPOSAL"
                p.roleInDiscussion == "FINANCE_CHECK" -> "BUDGET_CHECK"
                p.roleInDiscussion == "REVIEWER" -> "CHALLENGE"
                nextRound >= 2 -> "REVISION"
                else -> "EVIDENCE"
            }

            val systemPrompt = "You are ${emp.name} (${emp.jobTitle}, role=${p.roleInDiscussion}). " +
                "Contribute concisely to a multi-agent operational discussion. Never invent facts, tool calls, or approvals. " +
                "End with one tag: STANCE: SUPPORT, STANCE: CONCERN, or STANCE: OPPOSE."
            val userPrompt = "Discussion: ${disc.title}\nObjective: ${disc.objective}\nRound: $nextRound/${disc.maxRounds}\n" +
                "Prior points: ${peerSummary.ifBlank { "None yet — opening round." }}"

            val deptName = db.departmentDao().getById(emp.departmentId)?.name ?: emp.departmentId
            val routed = modelRouter.generate(
                request = AiRequest(
                    systemPrompt = systemPrompt,
                    userPrompt = userPrompt,
                    roleTitle = emp.jobTitle,
                    departmentName = deptName,
                    employeeName = emp.name,
                    contextSnippets = scopedCtx.snippets,
                    maxTokens = 320,
                    temperature = emp.temperature.coerceIn(0f, 0.7f),
                    timeoutMs = disc.timeoutMs
                ),
                employee = emp,
                allowDeterministicFallbackOnExternalFailure = allowDeterministicFallback
            )

            val (contentText, estTokens, originLabel, providerId, modelId) = when (routed) {
                is RoutedGenerationResult.Succeeded -> {
                    val label = when {
                        routed.response.isDeterministicFallback -> InferenceBackendKind.DETERMINISTIC_OFFLINE.name
                        routed.resolution.backendKind == InferenceBackendKind.REAL_LOCAL_LLM -> InferenceBackendKind.REAL_LOCAL_LLM.name
                        routed.resolution.backendKind == InferenceBackendKind.REMOTE_LLM -> InferenceBackendKind.REMOTE_LLM.name
                        else -> InferenceBackendKind.DETERMINISTIC_OFFLINE.name
                    }
                    ContributionPayload(
                        text = routed.response.content,
                        tokens = (routed.response.promptTokensEst + routed.response.completionTokensEst).coerceAtLeast(24),
                        origin = label,
                        providerId = routed.resolution.providerEntity?.id.orEmpty(),
                        modelId = routed.resolution.modelEntity.id
                    )
                }
                is RoutedGenerationResult.Failed -> {
                    if (!allowDeterministicFallback) {
                        val failedText = "[STANCE: CONCERN] Provider unavailable for ${emp.name}: ${routed.message.take(120)}"
                        ContributionPayload(failedText, 16, InferenceBackendKind.DETERMINISTIC_OFFLINE.name, routed.providerId, routed.modelId)
                    } else {
                        val fallbackText = "[DETERMINISTIC_OFFLINE | ${p.roleInDiscussion}] ${emp.name} assessed '${disc.title}': " +
                            "requires explicit scope verification, resource check, and evidence before sign-off. STANCE: CONCERN"
                        ContributionPayload(fallbackText, 24, InferenceBackendKind.DETERMINISTIC_OFFLINE.name, "prov-local-engine", "local-deterministic-v1")
                    }
                }
            }

            val override = stanceOverrides[emp.id]?.uppercase()
            val resolvedStance = when {
                override in setOf(STANCE_SUPPORT, STANCE_OPPOSE, STANCE_CONCERN, STANCE_NEUTRAL) -> override!!
                else -> {
                    val parsed = extractStance(contentText)
                    if (parsed != STANCE_NEUTRAL) parsed
                    else if (originLabel == InferenceBackendKind.DETERMINISTIC_OFFLINE.name && nextRound == 1) STANCE_CONCERN
                    else if (originLabel == InferenceBackendKind.DETERMINISTIC_OFFLINE.name && nextRound >= 2) STANCE_SUPPORT
                    else STANCE_NEUTRAL
                }
            }

            val (cleanContent, _) = ScopedContextBuilder.sanitizeUntrustedData(contentText, 1_500)
            val contribution = DiscussionContributionEntity(
                id = "dc-${UUID.randomUUID().toString().take(12)}",
                discussionId = discussionId,
                roundNumber = nextRound,
                employeeId = emp.id,
                departmentId = emp.departmentId,
                contributionType = contributionType,
                stance = resolvedStance,
                content = cleanContent,
                evidenceRef = disc.taskId ?: disc.projectId.orEmpty(),
                tokenEstimate = estTokens,
                executionOrigin = originLabel,
                providerId = providerId,
                modelId = modelId,
                createdAt = now
            )
            db.m9Dao().insertContribution(contribution)
            newContributions.add(contribution)
            tokensAdded += estTokens
            updatedStances[emp.id] = resolvedStance

            db.m9Dao().upsertDiscussionParticipants(
                listOf(p.copy(stance = resolvedStance))
            )

            disc.conversationId?.let { convId ->
                runCatching {
                    commEngine.sendAgentMessage(
                        conversationId = convId,
                        senderEmployeeId = emp.id,
                        body = "[Round $nextRound | $contributionType | $resolvedStance | $originLabel] $cleanContent",
                        threadType = "DISCUSSION",
                        priority = if (resolvedStance == STANCE_OPPOSE) AgentCommunicationEngine.PRIORITY_HIGH else AgentCommunicationEngine.PRIORITY_NORMAL,
                        relatedTaskId = disc.taskId,
                        relatedProjectId = disc.projectId,
                        discussionId = disc.id,
                        now = now
                    )
                }
            }
        }

        val allParticipantsAfter = db.m9Dao().getDiscussionParticipants(discussionId)
        val supportRatio = computeSupportRatio(allParticipantsAfter.map { it.stance })
        val minorityJson = JSONArray().apply {
            allParticipantsAfter.filter { it.stance == STANCE_OPPOSE || it.stance == STANCE_CONCERN }.forEach { m ->
                val latest = newContributions.lastOrNull { it.employeeId == m.employeeId }
                put(JSONObject().apply {
                    put("employeeId", m.employeeId)
                    put("departmentId", m.departmentId)
                    put("stance", m.stance)
                    put("note", latest?.content?.take(220).orEmpty())
                })
            }
        }.toString()

        val consensusReached = supportRatio >= disc.consensusThreshold && allParticipantsAfter.isNotEmpty()
        val updatedTokens = disc.tokensUsed + tokensAdded

        val updatedDisc = disc.copy(
            currentRound = nextRound,
            tokensUsed = updatedTokens,
            minorityOpinionsJson = minorityJson,
            updatedAt = now
        )

        return when {
            consensusReached -> {
                val summary = "Consensus reached in round $nextRound (${(supportRatio * 100).toInt()}% support, threshold ${(disc.consensusThreshold * 100).toInt()}%)."
                val finalDisc = updatedDisc.copy(
                    status = "CONSENSUS_REACHED",
                    consensusSummary = summary,
                    finalDecision = "Proceed with agreed plan while recording minority notes.",
                    closedAt = now
                )
                db.m9Dao().upsertDiscussion(finalDisc)
                godotSyncManager?.stampAndDispatch(
                    OfficeEvent(
                        id = "evt-disc-cons-${disc.id}-$nextRound",
                        type = OfficeEventType.DISCUSSION_CONSENSUS_REACHED,
                        employeeId = disc.initiatorEmployeeId,
                        targetZone = "CONFERENCE",
                        label = "Consensus: ${disc.title}",
                        timestamp = now,
                        taskId = disc.taskId
                    )
                )
                DiscussionRoundResult(finalDisc, newContributions, consensusReached = true, supportRatio = supportRatio, escalated = false, reason = summary)
            }
            nextRound >= disc.maxRounds -> {
                finalizeEscalated(
                    updatedDisc,
                    "No consensus after ${disc.maxRounds} rounds (${(supportRatio * 100).toInt()}% support vs ${(disc.consensusThreshold * 100).toInt()}% required).",
                    now,
                    contributions = newContributions,
                    supportRatio = supportRatio
                )
            }
            updatedTokens >= disc.maxTokenBudget -> {
                finalizeEscalated(
                    updatedDisc,
                    "Token budget exhausted ($updatedTokens/${disc.maxTokenBudget}) before consensus.",
                    now,
                    contributions = newContributions,
                    supportRatio = supportRatio
                )
            }
            else -> {
                val inProg = updatedDisc.copy(status = "IN_PROGRESS")
                db.m9Dao().upsertDiscussion(inProg)
                godotSyncManager?.stampAndDispatch(
                    OfficeEvent(
                        id = "evt-disc-rnd-${disc.id}-$nextRound",
                        type = OfficeEventType.DISCUSSION_ROUND_COMPLETED,
                        employeeId = disc.initiatorEmployeeId,
                        targetZone = "CONFERENCE",
                        label = "Round $nextRound complete: ${disc.title}",
                        timestamp = now,
                        taskId = disc.taskId
                    )
                )
                DiscussionRoundResult(inProg, newContributions, consensusReached = false, supportRatio = supportRatio, escalated = false, reason = "Round $nextRound completed; continuing discussion.")
            }
        }
    }

    private suspend fun finalizeEscalated(
        disc: DiscussionEntity,
        reason: String,
        now: Long,
        contributions: List<DiscussionContributionEntity> = emptyList(),
        supportRatio: Float = 0f
    ): DiscussionRoundResult {
        val escalated = disc.copy(
            status = "ESCALATED",
            consensusSummary = reason,
            finalDecision = "Escalated to ${disc.escalationTargetId ?: "Owner"} for final decision.",
            updatedAt = now,
            closedAt = now
        )
        db.m9Dao().upsertDiscussion(escalated)
        db.governanceDao().insertNotification(
            AppNotificationEntity(
                id = "notif-${UUID.randomUUID()}",
                companyId = disc.companyId,
                category = "ESCALATION",
                title = "Discussion escalated: ${disc.title.take(45)}",
                body = reason.take(180),
                relatedId = disc.id,
                timestamp = now
            )
        )
        db.governanceDao().insertAuditLog(
            AuditLogEntity(
                id = "aud-${UUID.randomUUID()}",
                companyId = disc.companyId,
                actorId = disc.initiatorEmployeeId,
                actorName = disc.initiatorEmployeeId,
                action = "DISCUSSION_ESCALATED",
                targetType = "DISCUSSION",
                targetId = disc.id,
                details = reason,
                severity = "WARN",
                timestamp = now
            )
        )
        godotSyncManager?.stampAndDispatch(
            OfficeEvent(
                id = "evt-disc-esc-${disc.id}",
                type = OfficeEventType.DISCUSSION_ESCALATED,
                employeeId = disc.initiatorEmployeeId,
                targetEmployeeId = disc.escalationTargetId,
                targetZone = "EXEC_SUITE",
                label = "Escalated: ${disc.title}",
                timestamp = now,
                taskId = disc.taskId
            )
        )
        return DiscussionRoundResult(escalated, contributions, consensusReached = false, supportRatio = supportRatio, escalated = true, reason = reason)
    }

    private data class ContributionPayload(
        val text: String,
        val tokens: Int,
        val origin: String,
        val providerId: String,
        val modelId: String
    )
}
