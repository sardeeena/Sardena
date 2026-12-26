package com.example.engine.memory

import androidx.room.withTransaction
import com.example.data.db.*
import com.example.engine.godot.GodotBridgeSyncManager
import com.example.engine.godot.OfficeEvent
import com.example.engine.godot.OfficeEventType
import com.example.engine.orchestrator.CapabilityCheckResult
import com.example.engine.orchestrator.CapabilityGuard
import java.util.UUID

data class KnowledgeSearchHit(
    val memory: CompanyMemoryEntity,
    val score: Int,
    val isExpired: Boolean,
    val isReviewDue: Boolean,
    val matchedTerms: List<String>
)

data class KnowledgeConflict(
    val topicKey: String,
    val entryAId: String,
    val entryATitle: String,
    val entryBId: String,
    val entryBTitle: String,
    val reason: String
)

/**
 * M9 persistent organizational knowledge service.
 *
 * Honesty note: Uses deterministic **lexical keyword relevance ranking** (tokenized overlap
 * and term frequency). It intentionally does NOT claim semantic vector embeddings exist.
 *
 * Security guarantees:
 * - Enforces OWNER_ONLY / EXECUTIVE / RESTRICTED / DEPARTMENT / COMPANY access boundaries.
 * - Sanitizes stored and retrieved knowledge against prompt-injection directives.
 * - Preserves full immutable version snapshots in `knowledge_versions` on every update.
 * - Detects conflicting entries sharing a topicKey or contradicting polarity terms.
 * - Surfaces expired or review-due records cleanly without silently deleting history.
 */
class OrganizationalKnowledgeService(
    private val db: SardenaDatabase,
    private val godotSyncManager: GodotBridgeSyncManager? = null
) {
    companion object {
        private val STOP_WORDS = setOf(
            "the", "and", "for", "with", "that", "this", "from", "into", "about", "when", "will", "have", "should"
        )
        private val NEGATION_TOKENS = setOf("not", "never", "avoid", "forbidden", "cancel", "pause", "reject", "stop")

        fun tokenize(raw: String): List<String> = raw
            .lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 3 && it !in STOP_WORDS }
    }

    suspend fun recordKnowledge(
        companyId: String,
        title: String,
        category: String, // POLICY, LESSON_LEARNED, DECISION, PROJECT_OUTCOME, DELIVERABLE, NOTE
        content: String,
        accessLevel: String = "COMPANY", // OWNER_ONLY, EXECUTIVE, RESTRICTED, DEPARTMENT, COMPANY
        topicKey: String = "",
        sourceRef: String = "",
        ownerEmployeeId: String? = null,
        expiresAt: Long? = null,
        reviewDueAt: Long? = null,
        changeNote: String = "Initial entry",
        existingId: String? = null,
        now: Long = System.currentTimeMillis()
    ): CompanyMemoryEntity = db.withTransaction {
        require(title.isNotBlank()) { "Knowledge title is required." }
        require(content.isNotBlank()) { "Knowledge content is required." }
        val (cleanContent, signals) = ScopedContextBuilder.sanitizeUntrustedData(content, maxChars = 6_000)
        val normalizedTopic = topicKey.trim().lowercase().ifBlank {
            tokenize(title).take(3).joinToString("-")
        }
        val existing = existingId?.let { id ->
            db.knowledgeDao().getAllCompanyMemory().firstOrNull { it.id == id }
        }
        val versionNum = (existing?.versionNumber ?: 0) + 1
        val entity = CompanyMemoryEntity(
            id = existing?.id ?: "mem-${UUID.randomUUID().toString().take(10)}",
            companyId = companyId,
            title = title.trim().take(140),
            category = category.uppercase(),
            content = cleanContent,
            accessLevel = accessLevel.uppercase(),
            sourceRef = sourceRef.take(200),
            isArchived = false,
            updatedAt = now,
            ownerEmployeeId = ownerEmployeeId ?: existing?.ownerEmployeeId,
            versionNumber = versionNum,
            topicKey = normalizedTopic,
            expiresAt = expiresAt,
            reviewDueAt = reviewDueAt
        )
        db.knowledgeDao().upsertCompanyMemory(entity)
        db.m9Dao().insertKnowledgeVersion(
            KnowledgeVersionEntity(
                id = "kv-${UUID.randomUUID().toString().take(10)}",
                memoryId = entity.id,
                versionNumber = versionNum,
                title = entity.title,
                content = entity.content,
                editedByEmployeeId = ownerEmployeeId ?: CompanySeeder.OWNER_ID,
                changeNote = changeNote.take(240),
                createdAt = now
            )
        )
        if (signals > 0) {
            db.governanceDao().insertAuditLog(
                AuditLogEntity(
                    id = "aud-${UUID.randomUUID()}",
                    companyId = companyId,
                    actorId = ownerEmployeeId ?: CompanySeeder.OWNER_ID,
                    actorName = ownerEmployeeId ?: "Owner",
                    action = "PROMPT_INJECTION_FILTERED",
                    targetType = "KNOWLEDGE",
                    targetId = entity.id,
                    details = "Neutralized $signals injection signal(s) while recording '${entity.title}'.",
                    severity = "WARN",
                    timestamp = now
                )
            )
        }
        godotSyncManager?.stampAndDispatch(
            OfficeEvent(
                id = "evt-know-${entity.id}-v$versionNum",
                type = OfficeEventType.KNOWLEDGE_SHARED,
                employeeId = ownerEmployeeId ?: CompanySeeder.OWNER_ID,
                targetZone = "EXEC_SUITE",
                label = "Knowledge v$versionNum: ${entity.title.take(36)}",
                timestamp = now
            )
        )
        entity
    }

    /**
     * Searches organizational knowledge using deterministic lexical keyword ranking,
     * strictly filtered by the requesting employee's access level.
     */
    suspend fun searchForEmployee(
        employee: EmployeeEntity,
        query: String,
        includeExpired: Boolean = false,
        limit: Int = 10,
        now: Long = System.currentTimeMillis()
    ): List<KnowledgeSearchHit> {
        val persistedEmployee = db.employeeDao().getById(employee.id) ?: return emptyList()
        if (
            persistedEmployee.companyId != employee.companyId ||
            persistedEmployee.status.uppercase() in setOf("SUSPENDED", "ARCHIVED")
        ) {
            return emptyList()
        }
        // Authorization always uses the current persisted grants, never caller-supplied snapshots.
        val requester = persistedEmployee
        val queryTerms = tokenize(query).toSet()
        val all = db.knowledgeDao().getAllCompanyMemory()
            .filter { it.companyId == requester.companyId && !it.isArchived }

        return all.mapNotNull { mem ->
            val access = CapabilityGuard.checkDepartmentAccess(
                actor = requester,
                targetDepartmentId = null,
                accessLevel = mem.accessLevel
            )
            if (access is CapabilityCheckResult.Denied) return@mapNotNull null

            val isExpired = mem.expiresAt != null && now > mem.expiresAt
            if (isExpired && !includeExpired) return@mapNotNull null
            val isReviewDue = mem.reviewDueAt != null && now >= mem.reviewDueAt

            val titleTokens = tokenize(mem.title)
            val contentTokens = tokenize(mem.content)
            val matched = queryTerms.filter { q ->
                q in titleTokens || q in contentTokens || mem.topicKey.contains(q)
            }
            val score = if (queryTerms.isEmpty()) {
                1
            } else {
                val titleHits = titleTokens.count { it in queryTerms } * 3
                val contentHits = contentTokens.count { it in queryTerms }
                val topicHits = if (queryTerms.any { mem.topicKey.contains(it) }) 4 else 0
                titleHits + contentHits + topicHits
            }
            if (queryTerms.isNotEmpty() && score == 0) return@mapNotNull null

            KnowledgeSearchHit(
                memory = mem,
                score = score,
                isExpired = isExpired,
                isReviewDue = isReviewDue,
                matchedTerms = matched
            )
        }
            .sortedWith(compareByDescending<KnowledgeSearchHit> { it.score }.thenByDescending { it.memory.updatedAt })
            .take(limit)
    }

    /**
     * Detects potential conflicts among active knowledge entries sharing a topicKey
     * whose content differs materially or carries opposing polarity tokens.
     */
    suspend fun detectConflicts(companyId: String): List<KnowledgeConflict> {
        val active = db.knowledgeDao().getAllCompanyMemory()
            .filter { it.companyId == companyId && !it.isArchived && it.topicKey.isNotBlank() }
        val conflicts = mutableListOf<KnowledgeConflict>()
        active.groupBy { it.topicKey.lowercase() }.forEach { (topic, entries) ->
            if (entries.size < 2) return@forEach
            for (i in 0 until entries.size) {
                for (j in i + 1 until entries.size) {
                    val a = entries[i]
                    val b = entries[j]
                    val tokensA = tokenize(a.content).toSet()
                    val tokensB = tokenize(b.content).toSet()
                    val negA = tokensA.any { it in NEGATION_TOKENS }
                    val negB = tokensB.any { it in NEGATION_TOKENS }
                    val contentDiffers = a.content.trim().lowercase() != b.content.trim().lowercase()
                    if (contentDiffers && (negA != negB || (tokensA intersect tokensB).size < (tokensA union tokensB).size / 2)) {
                        conflicts.add(
                            KnowledgeConflict(
                                topicKey = topic,
                                entryAId = a.id,
                                entryATitle = a.title,
                                entryBId = b.id,
                                entryBTitle = b.title,
                                reason = if (negA != negB) "Opposing guidance/polarity on topic '$topic'."
                                else "Diverging statements stored under topic '$topic'."
                            )
                        )
                    }
                }
            }
        }
        return conflicts
    }

    suspend fun getVersionHistory(memoryId: String): List<KnowledgeVersionEntity> =
        db.m9Dao().getKnowledgeVersions(memoryId)
}
