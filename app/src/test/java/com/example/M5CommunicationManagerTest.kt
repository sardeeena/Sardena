package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.db.*
import com.example.data.backup.BackupManager
import com.example.engine.communication.ConversationMembershipManager
import com.example.data.files.DeliverableFileManager
import com.example.data.prefs.SecurityPreferences
import com.example.engine.godot.UnavailableGodotBridge
import com.example.engine.orchestrator.OrchestrationEngine
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class M5CommunicationManagerTest {
    private lateinit var db: SardenaDatabase
    private lateinit var manager: ConversationMembershipManager
    private lateinit var prefs: SecurityPreferences
    private lateinit var files: DeliverableFileManager
    private val engines = mutableListOf<OrchestrationEngine>()

    @Before
    fun setup() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, SardenaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        CompanySeeder.seedIfNeeded(db, "M5 Test Company", "Technology", "Owner")
        prefs = SecurityPreferences(context)
        files = DeliverableFileManager(context, db)
        manager = ConversationMembershipManager(db)
    }

    @After
    fun tearDown() = runBlocking { engines.forEach { it.shutdown() }; db.close() }

    @Test
    fun freshSeedCreatesNormalizedOwnerCeoExecutiveAndAnnouncementMembership() = runBlocking {
        val employees = db.employeeDao().getAll().filter { it.status == "ACTIVE" }
        val announcements = db.communicationDao().getActiveMembers("conv-announcements")
        val ownerCeo = db.communicationDao().getActiveMembers("conv-owner-ceo")
        val executive = db.communicationDao().getActiveMembers("conv-exec-room")
        assertEquals(employees.size, announcements.size)
        assertTrue(ownerCeo.any { it.participantId == CompanySeeder.OWNER_ID })
        assertTrue(ownerCeo.any { it.participantId == "emp-ceo" })
        assertTrue(executive.any { it.participantId == CompanySeeder.OWNER_ID })
    }

    @Test
    fun createGroup_persistsOwnerAndActiveEmployeeMembership() = runBlocking {
        val employee = db.employeeDao().getAll().first { it.seniority != "OWNER" }
        val group = manager.createGroup(
            CompanySeeder.DEFAULT_COMPANY_ID,
            "Launch Team",
            CompanySeeder.OWNER_ID,
            listOf(employee.id),
            now = 100L
        )
        val members = db.communicationDao().getActiveMembers(group.id)
        assertEquals(setOf(CompanySeeder.OWNER_ID, employee.id), members.map { it.participantId }.toSet())
        assertEquals("GROUP", group.conversationType)
    }

    @Test
    fun createGroup_rejectsSuspendedEmployee() = runBlocking {
        val employee = db.employeeDao().getAll().first { it.seniority != "OWNER" }
        db.employeeDao().update(employee.copy(status = "SUSPENDED"))
        val result = runCatching {
            manager.createGroup(
                CompanySeeder.DEFAULT_COMPANY_ID,
                "Restricted Group",
                CompanySeeder.OWNER_ID,
                listOf(employee.id)
            )
        }
        assertTrue(result.isFailure)
    }

    @Test
    fun nonOwnerCannotAddGroupParticipants() = runBlocking {
        val employees = db.employeeDao().getAll().filter { it.seniority != "OWNER" }
        val group = manager.createGroup(
            CompanySeeder.DEFAULT_COMPANY_ID,
            "Operations",
            CompanySeeder.OWNER_ID,
            listOf(employees[0].id)
        )
        val result = runCatching {
            manager.addEmployee(group.id, employees[0].id, employees[1].id)
        }
        assertTrue(result.isFailure)
    }

    @Test
    fun readStateAndReactionsArePersistentAndDeduplicated() = runBlocking {
        val employee = db.employeeDao().getAll().first { it.seniority != "OWNER" }
        val group = manager.createGroup(
            CompanySeeder.DEFAULT_COMPANY_ID,
            "Daily Standup",
            CompanySeeder.OWNER_ID,
            listOf(employee.id),
            now = 100L
        )
        val message = manager.sendOwnerMessage(group.id, "Morning update", now = 200L)
        assertEquals(1, db.communicationDao().getUnreadCount(group.id, employee.id))
        manager.react(message.id, employee.id, "👍", now = 210L)
        manager.react(message.id, employee.id, "👍", now = 211L)
        assertEquals(1, db.communicationDao().getAllReactions().size)
        manager.toggleReaction(message.id, employee.id, "👍")
        assertEquals(0, db.communicationDao().getAllReactions().size)
        manager.toggleReaction(message.id, employee.id, "👍")
        assertEquals(1, db.communicationDao().getAllReactions().size)
        manager.markRead(group.id, employee.id, now = 220L)
        assertEquals(0, db.communicationDao().getUnreadCount(group.id, employee.id))
    }

    @Test
    fun mutedConversationSuppressesEmployeeReplyNotification() = runBlocking {
        val employee = db.employeeDao().getAll().first { it.seniority != "OWNER" }
        val group = manager.createGroup(
            CompanySeeder.DEFAULT_COMPANY_ID,
            "Muted Team",
            CompanySeeder.OWNER_ID,
            listOf(employee.id)
        )
        manager.setMuted(group.id, CompanySeeder.OWNER_ID, true)
        val body = "@${employee.name} send a quick status."
        manager.sendOwnerMessage(group.id, body)
        val engine = OrchestrationEngine(
            db = db,
            prefs = prefs,
            files = files,
            godotBridge = UnavailableGodotBridge()
        ).also(engines::add)
        engine.sendDirectMessage(
            group.id,
            CompanySeeder.OWNER_ID,
            "Owner",
            body,
            employee,
            persistOwnerMessage = false
        )
        assertFalse(db.governanceDao().observeNotifications().first().any { it.category == "MESSAGE" && it.relatedId == group.id })
    }

    @Test
    fun scopedDepartmentProjectAndTaskChannelsLinkToRealRecords() = runBlocking {
        val employee = db.employeeDao().getAll().first { it.seniority != "OWNER" }
        val department = db.departmentDao().getById(employee.departmentId)!!
        val departmentChannel = manager.createDepartmentChannel(department.id, CompanySeeder.OWNER_ID)
        assertEquals("DEPARTMENT", departmentChannel.conversationType)
        assertEquals(department.id, departmentChannel.departmentId)

        val project = ProjectEntity(
            id = "m5-project",
            companyId = CompanySeeder.DEFAULT_COMPANY_ID,
            title = "M5 Delivery",
            objective = "Test scoped communication",
            leadDepartmentId = department.id,
            ownerEmployeeId = employee.id
        )
        db.projectDao().upsert(project)
        db.projectDao().upsertMembers(listOf(ProjectMemberEntity(project.id, employee.id, "LEAD")))
        val projectChannel = manager.createProjectChannel(project.id, CompanySeeder.OWNER_ID)
        assertEquals(project.id, projectChannel.projectId)

        val task = TaskEntity(
            id = "m5-task",
            companyId = CompanySeeder.DEFAULT_COMPANY_ID,
            departmentId = department.id,
            title = "Prepare report",
            description = "Test task thread",
            creatorId = CompanySeeder.OWNER_ID,
            assigneeId = employee.id
        )
        db.taskDao().upsert(task)
        val taskChannel = manager.createTaskDiscussion(task.id, CompanySeeder.OWNER_ID)
        assertEquals(task.id, taskChannel.taskId)
        assertEquals(project.id, projectChannel.projectId)
    }

    @Test
    fun fullHistorySearchFindsOlderMessagesAndExcludesSoftDeletedOnes() = runBlocking {
        val employee = db.employeeDao().getAll().first { it.seniority != "OWNER" }
        val group = manager.createGroup(
            CompanySeeder.DEFAULT_COMPANY_ID, "Searchable", CompanySeeder.OWNER_ID, listOf(employee.id)
        )
        val oldMessage = manager.sendOwnerMessage(group.id, "Unique quarterly forecast keyword")
        val deletedMessage = manager.sendOwnerMessage(group.id, "Unique deleted keyword")
        manager.deleteOwnMessage(deletedMessage.id, CompanySeeder.OWNER_ID)
        val matches = db.communicationDao().searchMessages("Unique")
        assertTrue(matches.any { it.id == oldMessage.id })
        assertFalse(matches.any { it.id == deletedMessage.id })
    }

    @Test
    fun ownerMuteAndArchivePreferencesPersistPerConversation() = runBlocking {
        val employee = db.employeeDao().getAll().first { it.seniority != "OWNER" }
        val group = manager.createGroup(
            CompanySeeder.DEFAULT_COMPANY_ID, "Preferences", CompanySeeder.OWNER_ID, listOf(employee.id)
        )
        manager.setMuted(group.id, CompanySeeder.OWNER_ID, true)
        manager.setArchived(group.id, CompanySeeder.OWNER_ID, true)
        val member = db.communicationDao().getMember(group.id, CompanySeeder.OWNER_ID)!!
        assertTrue(member.isMuted)
        assertTrue(member.isArchived)
        manager.setMuted(group.id, CompanySeeder.OWNER_ID, false)
        manager.setArchived(group.id, CompanySeeder.OWNER_ID, false)
        val restored = db.communicationDao().getMember(group.id, CompanySeeder.OWNER_ID)!!
        assertFalse(restored.isMuted)
        assertFalse(restored.isArchived)
    }

    @Test
    fun ownerCanRenameManagedGroupButCannotRenameSystemConversation() = runBlocking {
        val employee = db.employeeDao().getAll().first { it.seniority != "OWNER" }
        val group = manager.createGroup(
            CompanySeeder.DEFAULT_COMPANY_ID,
            "Original Group",
            CompanySeeder.OWNER_ID,
            listOf(employee.id)
        )
        manager.renameConversation(group.id, CompanySeeder.OWNER_ID, "Renamed Group")
        assertEquals("Renamed Group", db.communicationDao().getConversation(group.id)?.title)
        assertTrue(runCatching {
            manager.renameConversation("conv-owner-ceo", CompanySeeder.OWNER_ID, "Override CEO")
        }.isFailure)
    }

    @Test
    fun ownerCanEditPinAndSoftDeleteOwnMessage() = runBlocking {
        val employee = db.employeeDao().getAll().first { it.seniority != "OWNER" }
        val group = manager.createGroup(
            CompanySeeder.DEFAULT_COMPANY_ID,
            "Message Controls",
            CompanySeeder.OWNER_ID,
            listOf(employee.id)
        )
        val message = manager.sendOwnerMessage(group.id, "Original text")
        manager.editOwnMessage(message.id, CompanySeeder.OWNER_ID, "Corrected text")
        manager.setPinned(message.id, CompanySeeder.OWNER_ID, true)
        val edited = db.communicationDao().getMessage(message.id)!!
        assertEquals("Corrected text", edited.body)
        assertNotNull(edited.editedAt)
        assertTrue(edited.isPinned)
        manager.deleteOwnMessage(message.id, CompanySeeder.OWNER_ID)
        val deleted = db.communicationDao().getMessage(message.id)!!
        assertNotNull(deleted.deletedAt)
        assertEquals("", deleted.body)
    }

    @Test
    fun encryptedBackupRoundTripPreservesM5MembershipAndReactions() = runBlocking {
        val employee = db.employeeDao().getAll().first { it.seniority != "OWNER" }
        val group = manager.createGroup(
            CompanySeeder.DEFAULT_COMPANY_ID,
            "Backup Test",
            CompanySeeder.OWNER_ID,
            listOf(employee.id)
        )
        val attachmentBytes = "%PDF-1.4\\nM5 attachment backup test".toByteArray()
        val attachment = files.restoreConversationAttachment(
            id = "m5-backup-attachment",
            title = "brief.pdf",
            fileName = "brief.pdf",
            mimeType = "application/pdf",
            bytes = attachmentBytes,
            createdByEmployeeId = CompanySeeder.OWNER_ID,
            companyId = CompanySeeder.DEFAULT_COMPANY_ID,
            createdAt = 100L,
            expectedSha256 = java.security.MessageDigest.getInstance("SHA-256")
                .digest(attachmentBytes).joinToString("") { "%02x".format(it) }
        )
        db.knowledgeDao().upsertDeliverable(attachment)
        val message = manager.sendOwnerMessage(
            group.id, "Attachment: ${attachment.title}", attachmentDeliverableId = attachment.id
        )
        manager.react(message.id, employee.id, "🎉")
        val backupManager = BackupManager(db, files)
        val (archive, _) = backupManager.createEncryptedBackupBytes("secure-test-password")
        val preview = (backupManager.inspectAndDecrypt(archive, "secure-test-password") as com.example.data.backup.RestoreResult.Success).preview
        assertEquals(8, preview.schemaVersion)
        backupManager.applyRestore(preview, "Test Owner")
        assertTrue(db.communicationDao().getActiveMembers(group.id).any { it.participantId == employee.id })
        assertTrue(db.communicationDao().getAllReactions().any { it.messageId == message.id && it.reaction == "🎉" })
        val restored = db.knowledgeDao().getDeliverable(attachment.id)!!
        assertArrayEquals(attachmentBytes, files.readStoredBytes(restored.id, CompanySeeder.OWNER_ID, CompanySeeder.DEFAULT_COMPANY_ID))
    }

    @Test
    fun attachmentStorageRejectsUnsupportedTypesOversizedAndInvalidSignatures() {
        assertTrue(runCatching {
            files.validateConversationAttachmentPayload("application/octet-stream", byteArrayOf(1))
        }.isFailure)
        assertTrue(runCatching {
            files.validateConversationAttachmentPayload("application/pdf", "not a pdf".toByteArray())
        }.isFailure)
        assertTrue(runCatching {
            files.validateConversationAttachmentPayload("text/plain", ByteArray(20 * 1024 * 1024 + 1))
        }.isFailure)
    }

    @Test
    fun meetingCreatesInvitationChannelAndPostsOwnerSummaryOnCompletion() = runBlocking {
        val employee = db.employeeDao().getAll().first { it.seniority != "OWNER" && it.status == "ACTIVE" }
        val engine = OrchestrationEngine(
            db = db, prefs = prefs, files = files, godotBridge = UnavailableGodotBridge()
        ).also(engines::add)
        val meeting = engine.scheduleMeeting("M5 Planning", "Review milestones and blockers.", listOf(employee.id))
        val channel = db.communicationDao().getConversation("conv-meeting-${meeting.id}")!!
        assertEquals("MEETING", channel.conversationType)
        assertTrue(db.communicationDao().getActiveMembers(channel.id).any { it.participantId == employee.id })
        assertTrue(db.communicationDao().getRecentMessagesInConversation(channel.id, 5).any { it.messageType == "MEETING_INVITATION" })
        engine.completeMeeting(meeting, "Decision: proceed after CI is green.")
        val summary = db.communicationDao().getRecentMessagesInConversation(channel.id, 5).first { it.messageType == "MEETING_SUMMARY" }
        assertTrue(summary.body.contains("Decision: proceed"))
    }

    @Test
    fun explicitlyAddressedGroupEmployeeProducesPersistedRealAgentReply() = runBlocking {
        val employee = db.employeeDao().getAll().first { it.seniority != "OWNER" }
        val group = manager.createGroup(
            CompanySeeder.DEFAULT_COMPANY_ID,
            "Agent Collaboration",
            CompanySeeder.OWNER_ID,
            listOf(employee.id)
        )
        val body = "@${employee.name} please provide a status update."
        manager.sendOwnerMessage(group.id, body)
        val engine = OrchestrationEngine(
            db = db,
            prefs = prefs,
            files = files,
            godotBridge = UnavailableGodotBridge()
        ).also(engines::add)
        engine.sendDirectMessage(
            group.id,
            CompanySeeder.OWNER_ID,
            "Owner",
            body,
            employee,
            persistOwnerMessage = false
        )
        val messages = db.communicationDao().getRecentMessagesInConversation(group.id, 10)
        assertTrue(messages.any { it.senderId == employee.id })
        assertTrue(db.governanceDao().observeNotifications().first().any { it.category == "MESSAGE" && it.relatedId == group.id })
    }

    @Test
    fun ownerInitiatedCollaborationRunsBothAgentsAndPersistsHandoffThread() = runBlocking {
        val collaborators = db.employeeDao().getAll().filter { employee ->
            employee.status == "ACTIVE" && employee.seniority != "OWNER" &&
                employee.toolsCsv.split(",").map { it.trim() }.contains("MSG_SEND")
        }.take(2)
        assertEquals(2, collaborators.size)
        val channel = manager.createGroup(
            CompanySeeder.DEFAULT_COMPANY_ID,
            "Cross-team Review",
            CompanySeeder.OWNER_ID,
            collaborators.map { it.id }
        )
        val engine = OrchestrationEngine(
            db = db, prefs = prefs, files = files, godotBridge = UnavailableGodotBridge()
        ).also(engines::add)
        engine.requestAgentCollaboration(
            channel.id, collaborators[0].id, collaborators[1].id,
            "Review the launch risks and identify missing evidence."
        )
        val messages = db.communicationDao().getRecentMessagesInConversation(channel.id, 20)
        assertTrue(messages.any { it.senderId == collaborators[0].id && it.threadType == "CHAT" })
        val handoff = messages.first { it.senderId == collaborators[0].id && it.threadType == "HANDOFF" }
        val recipientReply = messages.first { it.senderId == collaborators[1].id }
        assertEquals(handoff.id, recipientReply.replyToMessageId)
        assertTrue(messages.any { it.senderId == CompanySeeder.OWNER_ID && it.threadType == "DELEGATION" })
    }

    @Test
    fun teamRoundtableInvitesEverySelectedAgentForIndependentAndCrossReviewRounds() = runBlocking {
        val collaborators = db.employeeDao().getAll().filter { employee ->
            employee.status == "ACTIVE" && employee.seniority != "OWNER" &&
                employee.toolsCsv.split(",").map { it.trim() }.contains("MSG_SEND")
        }.take(3)
        assertEquals(3, collaborators.size)
        val channel = manager.createGroup(
            CompanySeeder.DEFAULT_COMPANY_ID,
            "Company Quality Roundtable",
            CompanySeeder.OWNER_ID,
            collaborators.map { it.id }
        )
        val engine = OrchestrationEngine(
            db = db, prefs = prefs, files = files, godotBridge = UnavailableGodotBridge()
        ).also(engines::add)
        val responses = engine.requestTeamCollaboration(
            channel.id,
            collaborators.map { it.id },
            "Verify the release plan, identify missing evidence, and challenge unsupported completion claims."
        )
        assertEquals(6, responses.size)
        collaborators.forEach { employee ->
            assertEquals(2, responses.count { it.senderId == employee.id })
        }
        val messages = db.communicationDao().getRecentMessagesInConversation(channel.id, 40)
        assertTrue(messages.count { it.threadType == "COLLABORATION" } >= 5)
        assertTrue(
            db.governanceDao().getAllAuditLogs().any {
                it.action == "TEAM_COLLABORATION_COMPLETED" && it.targetId == channel.id
            }
        )
    }

    @Test
    fun nonMemberCannotReactOrMarkConversationRead() = runBlocking {
        val employees = db.employeeDao().getAll().filter { it.seniority != "OWNER" }
        val group = manager.createGroup(
            CompanySeeder.DEFAULT_COMPANY_ID,
            "Private Team",
            CompanySeeder.OWNER_ID,
            listOf(employees[0].id)
        )
        val message = manager.sendOwnerMessage(group.id, "Restricted context")
        assertTrue(runCatching { manager.react(message.id, employees[1].id, "❤️") }.isFailure)
        assertTrue(runCatching { manager.markRead(group.id, employees[1].id) }.isFailure)
    }
}
