package com.example.engine.communication

import androidx.room.withTransaction
import com.example.data.db.*
import java.util.UUID

/**
 * Transactional membership and group-conversation operations for M5.
 *
 * This component deliberately does not execute AI work. The existing
 * OrchestrationEngine remains the only path for CEO planning and agent execution.
 */
class ConversationMembershipManager(private val db: SardenaDatabase) {

    suspend fun ensureDirectConversation(employee: EmployeeEntity): String = db.withTransaction {
        val company = db.companyDao().getPrimaryCompany()
            ?: throw IllegalStateException("Company is not initialized.")
        require(employee.companyId == company.id && employee.status == "ACTIVE") {
            "Only active employees from this company can be contacted."
        }
        val conversationId = "conv-dm-${employee.id}"
        val existing = db.communicationDao().getConversation(conversationId)
        if (existing == null) {
            db.communicationDao().upsertConversation(
                ConversationEntity(
                    id = conversationId,
                    companyId = company.id,
                    title = "${employee.name} (${employee.jobTitle})",
                    conversationType = "PRIVATE",
                    departmentId = employee.departmentId,
                    participantIdsCsv = "${CompanySeeder.OWNER_ID},${employee.id}",
                    lastMessagePreview = "Direct line ready."
                )
            )
        }
        val now = System.currentTimeMillis()
        db.communicationDao().insertConversationMembers(
            listOf(
                ConversationMemberEntity(conversationId, CompanySeeder.OWNER_ID, "OWNER", "OWNER", now, now),
                ConversationMemberEntity(conversationId, employee.id, "EMPLOYEE", "MEMBER", now, now)
            )
        )
        conversationId
    }

    suspend fun createGroup(
        companyId: String,
        title: String,
        ownerId: String,
        participantIds: List<String>,
        now: Long = System.currentTimeMillis()
    ): ConversationEntity = db.withTransaction {
        require(title.isNotBlank()) { "Conversation title is required." }
        require(ownerId == CompanySeeder.OWNER_ID) { "Only the Owner can create company group conversations." }
        val company = db.companyDao().getPrimaryCompany()
            ?: throw IllegalStateException("Company is not initialized.")
        require(company.id == companyId) { "Conversation company does not match the active company." }

        val uniqueIds = (participantIds + ownerId).map(String::trim).filter(String::isNotEmpty).distinct()
        uniqueIds.filter { it != ownerId }.forEach { id ->
            val employee = db.employeeDao().getById(id)
                ?: throw IllegalArgumentException("Unknown employee participant: $id")
            require(employee.companyId == companyId && employee.status == "ACTIVE") {
                "Employee $id is not an active member of this company."
            }
        }

        val conversation = ConversationEntity(
            id = "conv-group-${UUID.randomUUID()}",
            companyId = companyId,
            title = title.trim(),
            conversationType = "GROUP",
            participantIdsCsv = uniqueIds.joinToString(","),
            lastMessagePreview = "Group created",
            lastMessageAt = now
        )
        db.communicationDao().upsertConversation(conversation)
        db.communicationDao().insertConversationMembers(uniqueIds.map { id ->
            ConversationMemberEntity(
                conversationId = conversation.id,
                participantId = id,
                participantType = if (id == ownerId) "OWNER" else "EMPLOYEE",
                memberRole = if (id == ownerId) "OWNER" else "MEMBER",
                joinedAt = now,
                lastReadAt = now
            )
        })
        conversation
    }

    suspend fun createDepartmentChannel(departmentId: String, actorId: String): ConversationEntity = db.withTransaction {
        requireOwner(actorId)
        val department = db.departmentDao().getById(departmentId)
            ?: throw IllegalArgumentException("Department not found.")
        val employees = db.employeeDao().getByDepartment(departmentId).filter { it.status == "ACTIVE" }
        createScopedConversation(
            id = "conv-dept-$departmentId",
            companyId = department.companyId,
            title = "${department.name} — Team Channel",
            type = "DEPARTMENT",
            departmentId = departmentId,
            employeeIds = employees.map { it.id }
        )
    }

    suspend fun createProjectChannel(projectId: String, actorId: String): ConversationEntity = db.withTransaction {
        requireOwner(actorId)
        val project = db.projectDao().getById(projectId)
            ?: throw IllegalArgumentException("Project not found.")
        val members = db.projectDao().getMembers(projectId).map { it.employeeId }.toMutableSet()
        project.ownerEmployeeId?.let { members.add(it) }
        createScopedConversation(
            id = "conv-project-$projectId",
            companyId = project.companyId,
            title = "${project.title} — Project Channel",
            type = "PROJECT",
            departmentId = project.leadDepartmentId,
            projectId = projectId,
            employeeIds = members.toList()
        )
    }

    suspend fun createTaskDiscussion(taskId: String, actorId: String): ConversationEntity = db.withTransaction {
        requireOwner(actorId)
        val task = db.taskDao().getById(taskId)
            ?: throw IllegalArgumentException("Task not found.")
        val participants = listOf(task.assigneeId, task.creatorId)
            .filter { it != CompanySeeder.OWNER_ID }
            .distinct()
        createScopedConversation(
            id = "conv-task-$taskId",
            companyId = task.companyId,
            title = "${task.title} — Discussion",
            type = "TASK",
            departmentId = task.departmentId,
            projectId = task.projectId,
            taskId = taskId,
            employeeIds = participants
        )
    }

    private suspend fun createScopedConversation(
        id: String,
        companyId: String,
        title: String,
        type: String,
        departmentId: String? = null,
        projectId: String? = null,
        taskId: String? = null,
        employeeIds: List<String>
    ): ConversationEntity {
        val company = db.companyDao().getPrimaryCompany()
            ?: throw IllegalStateException("Company is not initialized.")
        require(company.id == companyId) { "Scoped conversation belongs to another company." }
        val activeIds = employeeIds.distinct().filter { id ->
            val employee = db.employeeDao().getById(id)
            employee != null && employee.companyId == companyId && employee.status == "ACTIVE"
        }
        val ids = (listOf(CompanySeeder.OWNER_ID) + activeIds).distinct()
        val now = System.currentTimeMillis()
        val existing = db.communicationDao().getConversation(id)
        val conversation = ConversationEntity(
            id = id,
            companyId = companyId,
            title = title,
            conversationType = type,
            departmentId = departmentId,
            projectId = projectId,
            taskId = taskId,
            participantIdsCsv = ids.joinToString(","),
            lastMessagePreview = existing?.lastMessagePreview ?: "Channel created",
            lastMessageAt = existing?.lastMessageAt ?: now
        )
        db.communicationDao().upsertConversation(conversation)
        db.communicationDao().insertConversationMembers(ids.map { participantId ->
            ConversationMemberEntity(
                conversationId = id,
                participantId = participantId,
                participantType = if (participantId == CompanySeeder.OWNER_ID) "OWNER" else "EMPLOYEE",
                memberRole = if (participantId == CompanySeeder.OWNER_ID) "OWNER" else "MEMBER",
                joinedAt = now,
                lastReadAt = now
            )
        })
        return conversation
    }

    suspend fun renameConversation(conversationId: String, actorId: String, title: String) = db.withTransaction {
        requireOwner(actorId)
        require(title.isNotBlank() && title.length <= 100) { "Conversation name must contain 1–100 characters." }
        val conversation = db.communicationDao().getConversation(conversationId)
            ?: throw IllegalArgumentException("Conversation not found.")
        require(conversation.conversationType in setOf("GROUP", "DEPARTMENT", "PROJECT", "TASK")) {
            "This system conversation cannot be renamed."
        }
        val changed = db.communicationDao().renameConversation(conversationId, title.trim())
        require(changed == 1) { "Conversation could not be renamed." }
    }

    suspend fun addEmployee(
        conversationId: String,
        actorId: String,
        employeeId: String,
        now: Long = System.currentTimeMillis()
    ) = db.withTransaction {
        requireOwner(actorId)
        val conversation = db.communicationDao().getConversation(conversationId)
            ?: throw IllegalArgumentException("Conversation not found.")
        require(conversation.conversationType in setOf("GROUP", "DEPARTMENT", "PROJECT", "TASK")) {
            "Participants cannot be added to this protected conversation type."
        }
        val employee = db.employeeDao().getById(employeeId)
            ?: throw IllegalArgumentException("Employee not found.")
        require(employee.companyId == conversation.companyId && employee.status == "ACTIVE") {
            "Only active employees from this company can join."
        }
        db.communicationDao().upsertConversationMember(
            ConversationMemberEntity(
                conversationId = conversationId,
                participantId = employeeId,
                participantType = "EMPLOYEE",
                memberRole = "MEMBER",
                joinedAt = now,
                lastReadAt = now
            )
        )
        val participants = (conversation.participantIdsCsv.split(",") + employeeId).map { it.trim() }.filter { it.isNotBlank() && it != "ALL" }.distinct()
        db.communicationDao().upsertConversation(conversation.copy(participantIdsCsv = participants.joinToString(",")))
    }

    suspend fun removeParticipant(conversationId: String, actorId: String, participantId: String) =
        db.withTransaction {
            requireOwner(actorId)
            require(participantId != CompanySeeder.OWNER_ID) { "The Owner cannot be removed." }
            val conversation = db.communicationDao().getConversation(conversationId)
                ?: throw IllegalArgumentException("Conversation not found.")
            require(conversation.conversationType in setOf("GROUP", "DEPARTMENT", "PROJECT", "TASK")) {
                "Membership cannot be changed for this protected conversation type."
            }
            db.communicationDao().getMember(conversationId, participantId)
                ?: throw IllegalArgumentException("Participant is not a member.")
            db.communicationDao().updateMembershipStatus(conversationId, participantId, "REMOVED")
            val remaining = db.communicationDao().getActiveMembers(conversationId).map { it.participantId }
            db.communicationDao().upsertConversation(conversation.copy(participantIdsCsv = remaining.joinToString(",")))
        }

    suspend fun sendOwnerMessage(
        conversationId: String,
        body: String,
        replyToMessageId: String? = null,
        mentionedParticipantIds: List<String> = emptyList(),
        attachmentDeliverableId: String? = null,
        now: Long = System.currentTimeMillis()
    ): MessageEntity =
        db.withTransaction {
            require(body.isNotBlank()) { "Message cannot be empty." }
            require(body.length <= 20_000) { "Message is too long." }
            val conversation = db.communicationDao().getConversation(conversationId)
                ?: throw IllegalArgumentException("Conversation not found.")
            requireActiveMember(conversationId, CompanySeeder.OWNER_ID)
            if (replyToMessageId != null) {
                val parent = db.communicationDao().getMessage(replyToMessageId)
                    ?: throw IllegalArgumentException("Reply target not found.")
                require(parent.conversationId == conversationId) { "Reply target belongs to another conversation." }
            }
            val validMentions = mentionedParticipantIds.distinct()
            validMentions.forEach { requireActiveMember(conversationId, it) }
            val message = MessageEntity(
                id = "msg-${UUID.randomUUID()}",
                conversationId = conversationId,
                senderId = CompanySeeder.OWNER_ID,
                senderName = db.ownerDao().getOwner()?.displayName ?: "Owner",
                recipientId = if (conversation.conversationType == "PRIVATE" || conversation.conversationType == "OWNER_CEO")
                    conversation.participantIdsCsv.split(",").firstOrNull { it != CompanySeeder.OWNER_ID }.orEmpty()
                else "ALL",
                messageType = if (attachmentDeliverableId == null) "TEXT" else "ATTACHMENT",
                body = body.trim(),
                attachmentDeliverableId = attachmentDeliverableId,
                timestamp = now,
                senderRole = "OWNER",
                threadType = "CHAT",
                replyToMessageId = replyToMessageId,
                mentionedParticipantIdsCsv = validMentions.joinToString(",")
            )
            db.communicationDao().insertMessage(message)
            db.communicationDao().updateConversationPreview(conversationId, body.trim().take(180), now)
            message
        }

    suspend fun editOwnMessage(messageId: String, actorId: String, newBody: String, now: Long = System.currentTimeMillis()) =
        db.withTransaction {
            require(newBody.isNotBlank() && newBody.length <= 20_000) { "Edited message must contain 1–20,000 characters." }
            val message = db.communicationDao().getMessage(messageId)
                ?: throw IllegalArgumentException("Message not found.")
            requireActiveMember(message.conversationId, actorId)
            require(message.senderId == actorId && message.deletedAt == null) { "Only the message author can edit it." }
            val changed = db.communicationDao().editMessage(messageId, actorId, newBody.trim(), now)
            require(changed == 1) { "Message could not be edited." }
        }

    suspend fun deleteOwnMessage(messageId: String, actorId: String, now: Long = System.currentTimeMillis()) =
        db.withTransaction {
            val message = db.communicationDao().getMessage(messageId)
                ?: throw IllegalArgumentException("Message not found.")
            requireActiveMember(message.conversationId, actorId)
            require(message.senderId == actorId) { "Only the message author can delete it." }
            val changed = db.communicationDao().softDeleteMessage(messageId, actorId, now)
            require(changed == 1) { "Message could not be deleted." }
        }

    suspend fun setPinned(messageId: String, actorId: String, pinned: Boolean) =
        db.withTransaction {
            val message = db.communicationDao().getMessage(messageId)
                ?: throw IllegalArgumentException("Message not found.")
            requireActiveMember(message.conversationId, actorId)
            require(actorId == CompanySeeder.OWNER_ID || message.senderId == actorId) {
                "Only the Owner or message author can pin/unpin this message."
            }
            require(message.deletedAt == null) { "Deleted messages cannot be pinned." }
            db.communicationDao().setMessagePinned(messageId, pinned)
        }

    suspend fun markRead(conversationId: String, participantId: String, now: Long = System.currentTimeMillis()) =
        db.withTransaction {
            requireActiveMember(conversationId, participantId)
            db.communicationDao().markConversationRead(conversationId, participantId, now)
        }

    suspend fun setMuted(conversationId: String, participantId: String, muted: Boolean) =
        db.withTransaction {
            requireActiveMember(conversationId, participantId)
            db.communicationDao().setConversationMuted(conversationId, participantId, muted)
        }

    suspend fun setArchived(conversationId: String, participantId: String, archived: Boolean) =
        db.withTransaction {
            requireActiveMember(conversationId, participantId)
            val changed = db.communicationDao().setConversationArchived(conversationId, participantId, archived)
            require(changed == 1) { "Conversation archive state could not be updated." }
        }

    suspend fun react(messageId: String, participantId: String, reaction: String, now: Long = System.currentTimeMillis()) =
        db.withTransaction {
            require(reaction in ALLOWED_REACTIONS) { "Unsupported reaction." }
            val message = db.communicationDao().getMessage(messageId)
                ?: throw IllegalArgumentException("Message not found.")
            requireActiveMember(message.conversationId, participantId)
            db.communicationDao().insertReaction(MessageReactionEntity(messageId, participantId, reaction, now))
        }

    suspend fun toggleReaction(messageId: String, participantId: String, reaction: String) =
        db.withTransaction {
            require(reaction in ALLOWED_REACTIONS) { "Unsupported reaction." }
            val message = db.communicationDao().getMessage(messageId)
                ?: throw IllegalArgumentException("Message not found.")
            requireActiveMember(message.conversationId, participantId)
            val existing = db.communicationDao().getReaction(messageId, participantId, reaction)
            if (existing == null) {
                db.communicationDao().insertReaction(MessageReactionEntity(messageId, participantId, reaction))
            } else {
                db.communicationDao().removeReaction(messageId, participantId, reaction)
            }
        }

    suspend fun removeReaction(messageId: String, participantId: String, reaction: String) =
        db.withTransaction {
            val message = db.communicationDao().getMessage(messageId)
                ?: throw IllegalArgumentException("Message not found.")
            requireActiveMember(message.conversationId, participantId)
            db.communicationDao().removeReaction(messageId, participantId, reaction)
        }

    suspend fun unreadCount(conversationId: String, participantId: String): Int {
        requireActiveMember(conversationId, participantId)
        return db.communicationDao().getUnreadCount(conversationId, participantId)
    }

    private suspend fun requireActiveMember(conversationId: String, participantId: String) {
        val conversation = db.communicationDao().getConversation(conversationId)
            ?: throw IllegalArgumentException("Conversation not found.")
        val member = db.communicationDao().getMember(conversationId, participantId)
        require(member?.membershipStatus == "ACTIVE") { "Participant is not an active conversation member." }
        if (participantId != CompanySeeder.OWNER_ID) {
            val employee = db.employeeDao().getById(participantId)
            require(employee != null && employee.companyId == conversation.companyId && employee.status == "ACTIVE") {
                "Employee is not active in this company."
            }
        }
    }

    private fun requireOwner(actorId: String) {
        require(actorId == CompanySeeder.OWNER_ID) { "Owner authorization is required." }
    }

    companion object {
        val ALLOWED_REACTIONS = setOf("👍", "❤️", "😂", "🎉", "👀", "🙏")
    }
}
