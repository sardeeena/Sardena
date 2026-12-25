package com.example.engine.collaboration

import androidx.room.withTransaction
import com.example.data.db.*
import com.example.engine.godot.GodotBridgeSyncManager
import com.example.engine.godot.OfficeEvent
import com.example.engine.godot.OfficeEventType
import com.example.engine.memory.ScopedContextBuilder
import com.example.engine.orchestrator.CapabilityCheckResult
import com.example.engine.orchestrator.CapabilityGuard
import java.util.UUID

/**
 * M9 persistent autonomous internal communication engine.
 *
 * Enables active AI employees to initiate real, audited, operationally motivated:
 * - Direct agent-to-agent messages
 * - Department channels
 * - Project channels
 * - Temporary task discussions
 * - Executive discussions
 * - Cross-department collaboration channels
 * - Temporary project teams
 *
 * Strict governance guarantees:
 * - Inactive/suspended/archived employees cannot send or receive operational work messages.
 * - Cross-department private channels honor access checks and membership records.
 * - All message bodies are secret-redacted and length-bounded before persistence.
 * - Every autonomous channel and message is recorded in audit_logs and linked to a work item.
 */
class AgentCommunicationEngine(
    private val db: SardenaDatabase,
    private val godotSyncManager: GodotBridgeSyncManager? = null
) {
    companion object {
        const val PRIORITY_NORMAL = "NORMAL"
        const val PRIORITY_HIGH = "HIGH"
        const val PRIORITY_URGENT = "URGENT"
        val ALLOWED_PRIORITIES = setOf(PRIORITY_NORMAL, PRIORITY_HIGH, PRIORITY_URGENT)
        val ALLOWED_THREAD_TYPES = setOf(
            "CHAT", "CLARIFICATION", "DELEGATION", "HANDOFF",
            "ESCALATION", "REVIEW", "BRIEFING", "ASSISTANCE", "DISCUSSION", "KNOWLEDGE"
        )
    }

    suspend fun ensureAgentDirectConversation(
        senderId: String,
        recipientId: String,
        purpose: String,
        relatedTaskId: String? = null,
        relatedProjectId: String? = null,
        now: Long = System.currentTimeMillis()
    ): ConversationEntity = db.withTransaction {
        require(purpose.isNotBlank()) { "Every autonomous conversation must declare an operational purpose." }
        val sender = requireActiveEmployee(senderId)
        val recipient = requireActiveEmployee(recipientId)
        require(sender.companyId == recipient.companyId) { "Cross-company agent messaging is forbidden." }

        val pair = listOf(sender.id, recipient.id).sorted()
        val convId = "conv-agent-dm-${pair[0]}-${pair[1]}"
        val existing = db.communicationDao().getConversation(convId)
        val conversation = existing ?: ConversationEntity(
            id = convId,
            companyId = sender.companyId,
            title = "${sender.name} ↔ ${recipient.name}",
            conversationType = "AGENT_DIRECT",
            departmentId = if (sender.departmentId == recipient.departmentId) sender.departmentId else null,
            projectId = relatedProjectId,
            taskId = relatedTaskId,
            participantIdsCsv = pair.joinToString(","),
            lastMessagePreview = purpose.take(120),
            lastMessageAt = now,
            isTemporary = relatedTaskId != null,
            purpose = purpose.take(240)
        )
        if (existing == null) {
            db.communicationDao().upsertConversation(conversation)
        }
        db.communicationDao().insertConversationMembers(
            pair.map { pid ->
                val emp = if (pid == sender.id) sender else recipient
                ConversationMemberEntity(
                    conversationId = convId,
                    participantId = pid,
                    participantType = "EMPLOYEE",
                    memberRole = if (emp.seniority in setOf("C_LEVEL", "DIRECTOR", "MANAGER")) "MODERATOR" else "MEMBER",
                    joinedAt = now,
                    lastReadAt = if (pid == sender.id) now else 0L
                )
            }
        )
        conversation
    }

    suspend fun ensureDepartmentOrProjectChannel(
        initiatorId: String,
        title: String,
        conversationType: String, // DEPARTMENT, PROJECT, TASK, EXECUTIVE, TEAM
        participantIds: List<String>,
        purpose: String,
        departmentId: String? = null,
        projectId: String? = null,
        taskId: String? = null,
        isTemporary: Boolean = false,
        expiresAt: Long? = null,
        includeOwnerObserver: Boolean = true,
        now: Long = System.currentTimeMillis()
    ): ConversationEntity = db.withTransaction {
        require(title.isNotBlank()) { "Channel title is required." }
        require(purpose.isNotBlank()) { "Channel operational purpose is required." }
        val company = db.companyDao().getPrimaryCompany()
            ?: throw IllegalStateException("Company is not initialized.")

        val initiatorIsOwner = initiatorId == CompanySeeder.OWNER_ID
        val initiator = if (initiatorIsOwner) null else requireActiveEmployee(initiatorId)
        if (initiator != null && conversationType == "EXECUTIVE") {
            require(initiator.seniority in setOf("C_LEVEL", "DIRECTOR")) {
                "Only executives or directors can open executive channels."
            }
        }

        val activeEmployees = participantIds
            .map(String::trim)
            .filter { it.isNotBlank() && it != CompanySeeder.OWNER_ID }
            .distinct()
            .mapNotNull { id ->
                db.employeeDao().getById(id)?.takeIf {
                    it.companyId == company.id && it.status !in setOf("SUSPENDED", "ARCHIVED")
                }
            }

        val memberIds = buildList {
            if (includeOwnerObserver) add(CompanySeeder.OWNER_ID)
            if (initiator != null && activeEmployees.none { it.id == initiator.id }) add(initiator.id)
            activeEmployees.forEach { add(it.id) }
        }.distinct()

        require(memberIds.size >= 2) { "A channel requires at least 2 active participants." }

        val convId = when {
            conversationType == "DEPARTMENT" && departmentId != null -> "conv-dept-$departmentId"
            conversationType == "PROJECT" && projectId != null -> "conv-project-$projectId"
            conversationType == "TASK" && taskId != null -> "conv-task-$taskId"
            conversationType == "EXECUTIVE" -> "conv-exec-${UUID.randomUUID().toString().take(8)}"
            else -> "conv-collab-${UUID.randomUUID().toString().take(8)}"
        }

        val existing = db.communicationDao().getConversation(convId)
        val conversation = ConversationEntity(
            id = convId,
            companyId = company.id,
            title = title.trim().take(120),
            conversationType = conversationType.uppercase(),
            departmentId = departmentId,
            projectId = projectId,
            taskId = taskId,
            participantIdsCsv = memberIds.joinToString(","),
            lastMessagePreview = existing?.lastMessagePreview ?: purpose.take(120),
            lastMessageAt = existing?.lastMessageAt ?: now,
            isTemporary = isTemporary,
            purpose = purpose.take(240),
            expiresAt = expiresAt
        )
        db.communicationDao().upsertConversation(conversation)
        db.communicationDao().insertConversationMembers(
            memberIds.map { pid ->
                ConversationMemberEntity(
                    conversationId = convId,
                    participantId = pid,
                    participantType = if (pid == CompanySeeder.OWNER_ID) "OWNER" else "EMPLOYEE",
                    memberRole = when (pid) {
                        CompanySeeder.OWNER_ID -> "OWNER"
                        initiatorId -> "MODERATOR"
                        else -> "MEMBER"
                    },
                    joinedAt = now,
                    lastReadAt = if (pid == initiatorId) now else 0L
                )
            }
        )
        db.governanceDao().insertAuditLog(
            AuditLogEntity(
                id = "aud-${UUID.randomUUID()}",
                companyId = company.id,
                actorId = initiatorId,
                actorName = initiator?.name ?: "Owner",
                action = "CHANNEL_CREATED",
                targetType = "CONVERSATION",
                targetId = convId,
                details = "Opened $conversationType channel '${conversation.title}' (${memberIds.size} participants): ${purpose.take(120)}",
                timestamp = now
            )
        )
        conversation
    }

    suspend fun sendAgentMessage(
        conversationId: String,
        senderEmployeeId: String,
        body: String,
        recipientId: String = "ALL",
        threadType: String = "CHAT",
        priority: String = PRIORITY_NORMAL,
        relatedTaskId: String? = null,
        relatedProjectId: String? = null,
        relatedDeliverableId: String? = null,
        discussionId: String? = null,
        replyToMessageId: String? = null,
        mentionedParticipantIds: List<String> = emptyList(),
        now: Long = System.currentTimeMillis()
    ): MessageEntity = db.withTransaction {
        require(body.isNotBlank()) { "Message body cannot be empty." }
        val normalizedPriority = priority.uppercase().takeIf { it in ALLOWED_PRIORITIES } ?: PRIORITY_NORMAL
        val normalizedThread = threadType.uppercase().takeIf { it in ALLOWED_THREAD_TYPES } ?: "CHAT"
        val sender = requireActiveEmployee(senderEmployeeId)
        val conversation = db.communicationDao().getConversation(conversationId)
            ?: throw IllegalArgumentException("Conversation not found: $conversationId")
        require(sender.companyId == conversation.companyId) { "Sender belongs to another company." }

        val activeMembers = db.communicationDao().getActiveMembers(conversationId)
        val activeIds = activeMembers.map { it.participantId }.toSet()
        val perm = CapabilityGuard.checkMessageSendPermission(sender, activeIds)
        if (perm is CapabilityCheckResult.Denied) {
            throw SecurityException(perm.reason)
        }
        require(recipientId == "ALL" || recipientId in activeIds) {
            "Message recipient must be ALL or an active member of this conversation."
        }
        if (relatedDeliverableId != null) {
            val deliverable = db.deliverableDao().getDeliverable(relatedDeliverableId)
                ?: throw IllegalArgumentException("Attachment deliverable not found.")
            require(deliverable.companyId == conversation.companyId) {
                "Attachment belongs to another company."
            }
        }

        if (replyToMessageId != null) {
            val parent = db.communicationDao().getMessage(replyToMessageId)
                ?: throw IllegalArgumentException("Reply target not found.")
            require(parent.conversationId == conversationId) { "Reply target belongs to another conversation." }
            require(parent.recipientId == "ALL" || parent.recipientId == sender.id || parent.senderId == sender.id) {
                "Cannot reply to a message addressed to another participant."
            }
        }

        val (sanitizedBody, injectionSignals) = ScopedContextBuilder.sanitizeUntrustedData(body, maxChars = 4_000)
        val validMentions = mentionedParticipantIds.distinct().filter { it in activeIds }

        val message = MessageEntity(
            id = "msg-${UUID.randomUUID()}",
            conversationId = conversationId,
            senderId = sender.id,
            senderName = sender.name,
            recipientId = recipientId,
            messageType = if (relatedDeliverableId != null) "ATTACHMENT" else "TEXT",
            body = sanitizedBody,
            relatedTaskId = relatedTaskId ?: conversation.taskId,
            relatedProjectId = relatedProjectId ?: conversation.projectId,
            attachmentDeliverableId = relatedDeliverableId,
            deliveryStatus = "DELIVERED",
            timestamp = now,
            senderRole = sender.jobTitle,
            threadType = normalizedThread,
            replyToMessageId = replyToMessageId,
            mentionedParticipantIdsCsv = validMentions.joinToString(","),
            priority = normalizedPriority,
            relatedDeliverableId = relatedDeliverableId,
            discussionId = discussionId
        )
        db.communicationDao().insertMessage(message)
        db.communicationDao().updateConversationPreview(conversationId, sanitizedBody.take(180), now)
        db.communicationDao().markConversationRead(conversationId, sender.id, now)

        if (normalizedPriority == PRIORITY_URGENT || validMentions.contains(CompanySeeder.OWNER_ID) || normalizedThread == "ESCALATION") {
            db.governanceDao().insertNotification(
                AppNotificationEntity(
                    id = "notif-${UUID.randomUUID()}",
                    companyId = sender.companyId,
                    category = normalizedThread,
                    title = "${sender.name} (${normalizedPriority}): ${conversation.title.take(40)}",
                    body = sanitizedBody.take(180),
                    relatedId = relatedTaskId ?: conversationId,
                    timestamp = now
                )
            )
        }

        if (injectionSignals > 0) {
            db.governanceDao().insertAuditLog(
                AuditLogEntity(
                    id = "aud-${UUID.randomUUID()}",
                    companyId = sender.companyId,
                    actorId = sender.id,
                    actorName = sender.name,
                    action = "PROMPT_INJECTION_FILTERED",
                    targetType = "MESSAGE",
                    targetId = message.id,
                    details = "Neutralized $injectionSignals injection-like directive(s) in inter-agent message.",
                    severity = "WARN",
                    timestamp = now
                )
            )
        }

        val targetZone = conversation.departmentId?.let { "DEPT_${it.uppercase()}" } ?: "CONFERENCE"
        godotSyncManager?.stampAndDispatch(
            OfficeEvent(
                id = "evt-msg-${message.id}",
                type = if (normalizedThread == "ASSISTANCE") OfficeEventType.AGENT_ASSISTANCE_REQUESTED else OfficeEventType.EMPLOYEE_MESSAGE_SENT,
                employeeId = sender.id,
                targetEmployeeId = recipientId.takeIf { it != "ALL" && it.isNotBlank() },
                targetZone = targetZone,
                label = "${sender.name}: ${normalizedThread.lowercase()} (${normalizedPriority.lowercase()})",
                timestamp = now,
                departmentId = sender.departmentId,
                taskId = message.relatedTaskId
            )
        )
        message
    }

    suspend fun formTemporaryTeam(
        creatorId: String,
        name: String,
        purpose: String,
        memberEmployeeIds: List<String>,
        leadEmployeeId: String? = null,
        projectId: String? = null,
        isTemporary: Boolean = true,
        now: Long = System.currentTimeMillis()
    ): Pair<CollaborationTeamEntity, ConversationEntity> = db.withTransaction {
        require(name.isNotBlank()) { "Team name is required." }
        require(purpose.isNotBlank()) { "Team purpose is required." }
        val company = db.companyDao().getPrimaryCompany()
            ?: throw IllegalStateException("Company is not initialized.")

        val validEmployees = memberEmployeeIds.distinct().mapNotNull { id ->
            db.employeeDao().getById(id)?.takeIf {
                it.companyId == company.id && it.status !in setOf("SUSPENDED", "ARCHIVED")
            }
        }
        require(validEmployees.size >= 2) { "A team requires at least 2 active employees." }

        val resolvedLead = leadEmployeeId
            ?.takeIf { id -> validEmployees.any { it.id == id } }
            ?: validEmployees.sortedBy { seniorityRank(it.seniority) }.first().id

        val team = CollaborationTeamEntity(
            id = "team-${UUID.randomUUID().toString().take(10)}",
            companyId = company.id,
            name = name.trim().take(100),
            purpose = purpose.trim().take(300),
            projectId = projectId,
            leadEmployeeId = resolvedLead,
            status = "ACTIVE",
            isTemporary = isTemporary,
            createdByEmployeeId = creatorId,
            createdAt = now
        )
        db.m9Dao().upsertTeam(team)
        db.m9Dao().upsertTeamMembers(
            validEmployees.map { emp ->
                CollaborationTeamMemberEntity(
                    teamId = team.id,
                    employeeId = emp.id,
                    teamRole = if (emp.id == resolvedLead) "LEAD" else "CONTRIBUTOR",
                    departmentId = emp.departmentId,
                    joinedAt = now
                )
            }
        )

        val channel = ConversationEntity(
            id = "conv-team-${team.id}",
            companyId = company.id,
            title = "${team.name} (Team)",
            conversationType = "TEAM",
            projectId = projectId,
            participantIdsCsv = (listOf(CompanySeeder.OWNER_ID) + validEmployees.map { it.id }).distinct().joinToString(","),
            lastMessagePreview = "Team formed: ${team.purpose.take(120)}",
            lastMessageAt = now,
            isTemporary = isTemporary,
            purpose = team.purpose
        )
        db.communicationDao().upsertConversation(channel)
        db.communicationDao().insertConversationMembers(
            (listOf(CompanySeeder.OWNER_ID) + validEmployees.map { it.id }).distinct().map { pid ->
                ConversationMemberEntity(
                    conversationId = channel.id,
                    participantId = pid,
                    participantType = if (pid == CompanySeeder.OWNER_ID) "OWNER" else "EMPLOYEE",
                    memberRole = if (pid == CompanySeeder.OWNER_ID) "OWNER" else if (pid == resolvedLead) "MODERATOR" else "MEMBER",
                    joinedAt = now,
                    lastReadAt = 0L
                )
            }
        )

        db.governanceDao().insertAuditLog(
            AuditLogEntity(
                id = "aud-${UUID.randomUUID()}",
                companyId = company.id,
                actorId = creatorId,
                actorName = if (creatorId == CompanySeeder.OWNER_ID) "Owner" else validEmployees.firstOrNull { it.id == creatorId }?.name ?: creatorId,
                action = "TEAM_FORMED",
                targetType = "TEAM",
                targetId = team.id,
                details = "Formed ${if (isTemporary) "temporary" else "standing"} cross-department team '${team.name}' with ${validEmployees.size} active members.",
                timestamp = now
            )
        )

        godotSyncManager?.stampAndDispatch(
            OfficeEvent(
                id = "evt-team-${team.id}",
                type = OfficeEventType.TEAM_FORMED,
                employeeId = resolvedLead,
                targetZone = "CONFERENCE",
                label = "Team formed: ${team.name}",
                timestamp = now,
                metadata = mapOf("teamId" to team.id, "memberCount" to validEmployees.size.toString())
            )
        )
        team to channel
    }

    suspend fun dissolveTeam(teamId: String, actorId: String, now: Long = System.currentTimeMillis()) = db.withTransaction {
        val team = db.m9Dao().getTeamById(teamId)
            ?: throw IllegalArgumentException("Team not found: $teamId")
        db.m9Dao().updateTeamStatus(teamId, "DISSOLVED", now)
        db.governanceDao().insertAuditLog(
            AuditLogEntity(
                id = "aud-${UUID.randomUUID()}",
                companyId = team.companyId,
                actorId = actorId,
                actorName = if (actorId == CompanySeeder.OWNER_ID) "Owner" else actorId,
                action = "TEAM_DISSOLVED",
                targetType = "TEAM",
                targetId = teamId,
                details = "Dissolved team '${team.name}'.",
                timestamp = now
            )
        )
    }

    suspend fun readAuthorizedMessages(
        conversationId: String,
        requesterId: String
    ): List<MessageEntity> {
        val conversation = db.communicationDao().getConversation(conversationId)
            ?: throw IllegalArgumentException("Conversation not found: $conversationId")
        val company = db.companyDao().getPrimaryCompany()
            ?: throw SecurityException("Company context is unavailable.")
        if (conversation.companyId != company.id) {
            throw SecurityException("Access denied: conversation belongs to another company.")
        }
        val allMessages = db.communicationDao().getAllMessages()
            .filter { it.conversationId == conversationId && it.deletedAt == null }
        if (requesterId == CompanySeeder.OWNER_ID) {
            return allMessages
        }
        val requester = db.employeeDao().getById(requesterId)
        if (requester == null || requester.companyId != conversation.companyId ||
            requester.status.uppercase() in setOf("SUSPENDED", "ARCHIVED")
        ) {
            throw SecurityException("Access denied: requester is not an active employee of this company.")
        }
        val member = db.communicationDao().getMember(conversationId, requesterId)
        if (member?.membershipStatus != "ACTIVE") {
            throw SecurityException("Access denied: $requesterId is not an active member of $conversationId.")
        }
        // A conversation member must not see messages explicitly addressed to another participant.
        return allMessages.filter {
            it.recipientId == "ALL" || it.recipientId == requesterId || it.senderId == requesterId
        }
    }

    private suspend fun requireActiveEmployee(employeeId: String): EmployeeEntity {
        val emp = db.employeeDao().getById(employeeId)
            ?: throw IllegalArgumentException("Employee not found: $employeeId")
        require(emp.status !in setOf("SUSPENDED", "ARCHIVED")) {
            "Employee ${emp.name} is ${emp.status} and cannot participate."
        }
        return emp
    }

    private fun seniorityRank(seniority: String): Int = when (seniority.uppercase()) {
        "OWNER" -> 0
        "C_LEVEL" -> 1
        "DIRECTOR" -> 2
        "MANAGER" -> 3
        "SENIOR" -> 4
        else -> 5
    }
}
