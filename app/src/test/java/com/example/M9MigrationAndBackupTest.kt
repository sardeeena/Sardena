package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.backup.BackupManager
import com.example.data.backup.RestoreResult
import com.example.data.db.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class M9MigrationAndBackupTest {

    @Test
    fun migration5To6_preservesLegacyRowsAndCreatesAllM9TablesAndColumns() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "sardena_migration_5_6_test.db"
        context.deleteDatabase(dbName)

        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(5) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE tasks (id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, status TEXT NOT NULL)")
                        db.execSQL("CREATE TABLE conversations (id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL)")
                        db.execSQL("CREATE TABLE messages (id TEXT NOT NULL PRIMARY KEY, body TEXT NOT NULL)")
                        db.execSQL("CREATE TABLE company_memory (id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, content TEXT NOT NULL)")
                        db.execSQL("INSERT INTO tasks VALUES ('t-legacy', 'Legacy Task', 'IN_PROGRESS')")
                        db.execSQL("INSERT INTO conversations VALUES ('c-legacy', 'Legacy Thread')")
                        db.execSQL("INSERT INTO messages VALUES ('m-legacy', 'Preserved message')")
                        db.execSQL("INSERT INTO company_memory VALUES ('mem-legacy', 'Legacy Policy', 'Keep intact')")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )

        val raw = helper.writableDatabase
        SardenaDatabase.MIGRATION_5_6.migrate(raw)

        // Verify preserved legacy rows + new column defaults
        raw.query("SELECT title, status, requiresIndependentReview, blockerReason FROM tasks WHERE id = 't-legacy'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Legacy Task", c.getString(0))
            assertEquals("IN_PROGRESS", c.getString(1))
            assertEquals(0, c.getInt(2))
            assertEquals("", c.getString(3))
        }
        raw.query("SELECT title, isTemporary, purpose FROM conversations WHERE id = 'c-legacy'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Legacy Thread", c.getString(0))
            assertEquals(0, c.getInt(1))
            assertEquals("", c.getString(2))
        }
        raw.query("SELECT body, priority FROM messages WHERE id = 'm-legacy'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Preserved message", c.getString(0))
            assertEquals("NORMAL", c.getString(1))
        }
        raw.query("SELECT title, versionNumber, topicKey FROM company_memory WHERE id = 'mem-legacy'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Legacy Policy", c.getString(0))
            assertEquals(1, c.getInt(1))
            assertEquals("", c.getString(2))
        }

        // Verify all 9 new M9 tables exist
        val expectedTables = listOf(
            "collaboration_teams",
            "collaboration_team_members",
            "delegation_policies",
            "discussions",
            "discussion_participants",
            "discussion_contributions",
            "knowledge_versions",
            "department_model_policies",
            "collaboration_limits"
        )
        expectedTables.forEach { table ->
            raw.query("SELECT name FROM sqlite_master WHERE type='table' AND name=?", arrayOf(table)).use { c ->
                assertTrue("Expected table $table to exist after MIGRATION_5_6", c.moveToFirst())
            }
        }

        helper.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun encryptedBackupV7_roundTripsAllM9Entities() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, SardenaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            db.companyDao().upsertCompany(CompanyEntity(id = "comp-1", name = "Sardena Backup Test", tagline = "Test", industry = "AI", headquarters = "Remote"))
            db.departmentDao().upsert(DepartmentEntity("dept-tech", "comp-1", "Tech", "TECH", "Eng", "Ship reliable systems"))
            db.employeeDao().upsert(EmployeeEntity("emp-1", "comp-1", "Alice", "Lead", "dept-tech", "DIRECTOR"))
            db.employeeDao().upsert(EmployeeEntity("emp-2", "comp-1", "Bob", "Eng", "dept-tech", "SENIOR"))

            db.taskDao().upsert(
                TaskEntity(
                    id = "t-1", companyId = "comp-1", title = "Audit", description = "Desc",
                    departmentId = "dept-tech", assigneeId = "emp-2", creatorId = "emp-1", status = TaskStatus.REVIEW.name,
                    reviewerEmployeeId = "emp-1", requiresIndependentReview = true,
                    blockerReason = "Needs sign-off", escalationTargetId = "emp-1"
                )
            )
            db.communicationDao().upsertConversation(
                ConversationEntity(
                    id = "conv-1", companyId = "comp-1", title = "Team Chat",
                    conversationType = "TEAM", participantIdsCsv = "emp-1,emp-2",
                    isTemporary = true, purpose = "Launch coordination"
                )
            )
            db.communicationDao().insertMessage(
                MessageEntity(
                    id = "msg-1", conversationId = "conv-1", senderId = "emp-1", senderName = "Alice",
                    recipientId = "emp-2", messageType = "TEXT", body = "Check doc",
                    priority = "HIGH", relatedDeliverableId = "del-1", discussionId = "disc-1"
                )
            )
            db.knowledgeDao().upsertCompanyMemory(
                CompanyMemoryEntity(
                    id = "mem-1", companyId = "comp-1", title = "Policy", category = "POLICY",
                    content = "Run tests", ownerEmployeeId = "emp-1", versionNumber = 2, topicKey = "qa-policy"
                )
            )
            db.m9Dao().upsertTeam(
                CollaborationTeamEntity("team-1", "comp-1", "Strike Team", "Ship M9", leadEmployeeId = "emp-1", createdByEmployeeId = "emp-1")
            )
            db.m9Dao().upsertTeamMembers(
                listOf(
                    CollaborationTeamMemberEntity("team-1", "emp-1", "LEAD", "dept-tech"),
                    CollaborationTeamMemberEntity("team-1", "emp-2", "CONTRIBUTOR", "dept-tech")
                )
            )
            db.m9Dao().upsertDelegationPolicy(
                DelegationPolicyEntity("pol-1", "comp-1", "dept-tech", "DIRECTOR", canDelegateCrossDepartment = true, maxActiveTasksPerAssignee = 6)
            )
            db.m9Dao().upsertDiscussion(
                DiscussionEntity(
                    id = "disc-1", companyId = "comp-1", title = "Architecture", objective = "Pick DB index",
                    initiatorEmployeeId = "emp-1", status = "CONSENSUS_REACHED", currentRound = 2,
                    minorityOpinionsJson = "[{\"employeeId\":\"emp-2\",\"stance\":\"CONCERN\"}]"
                )
            )
            db.m9Dao().upsertDiscussionParticipants(
                listOf(DiscussionParticipantEntity("disc-1", "emp-1", "dept-tech", "MODERATOR", "SUPPORT"))
            )
            db.m9Dao().insertContribution(
                DiscussionContributionEntity("dc-1", "disc-1", 1, "emp-1", "dept-tech", "PROPOSAL", "SUPPORT", "Add index")
            )
            db.m9Dao().insertKnowledgeVersion(
                KnowledgeVersionEntity("kv-1", "mem-1", 1, "Policy", "Draft", "emp-1", "Initial")
            )
            db.m9Dao().upsertDepartmentModelPolicy(
                DepartmentModelPolicyEntity("dept-tech", "comp-1", preferredModelId = "local-deterministic-v1", allowRemoteLlm = false)
            )
            db.m9Dao().upsertCollaborationLimits(
                CollaborationLimitsEntity("comp-1", maxDiscussionRounds = 4, maxDiscussionTokens = 6000, maxDiscussionQueueSize = 15)
            )

            val backupManager = BackupManager(db)
            val (archiveBytes, meta) = backupManager.createEncryptedBackupBytes("strongpass123")
            assertTrue(archiveBytes.isNotEmpty())
            assertNotNull(meta.checksumSha256)

            val inspected = backupManager.inspectAndDecrypt(archiveBytes, "strongpass123")
            assertTrue("Expected RestoreResult.Success, got $inspected", inspected is RestoreResult.Success)
            val preview = (inspected as RestoreResult.Success).preview
            assertEquals(7, preview.schemaVersion)

            // Restore into a fresh empty DB
            val targetDb = Room.inMemoryDatabaseBuilder(context, SardenaDatabase::class.java)
                .allowMainThreadQueries()
                .build()
            try {
                val targetBackup = BackupManager(targetDb)
                targetBackup.applyRestore(preview, "Owner")

                assertEquals(1, targetDb.m9Dao().getAllTeams().size)
                assertEquals(2, targetDb.m9Dao().getAllTeamMembers().size)
                assertEquals(1, targetDb.m9Dao().getDelegationPolicies().size)
                assertEquals(1, targetDb.m9Dao().getAllDiscussions().size)
                assertEquals(1, targetDb.m9Dao().getAllDiscussionParticipants().size)
                assertEquals(1, targetDb.m9Dao().getAllContributions().size)
                assertEquals(1, targetDb.m9Dao().getAllKnowledgeVersions().size)
                assertEquals(false, targetDb.m9Dao().getDepartmentModelPolicy("dept-tech")?.allowRemoteLlm)
                assertEquals(4, targetDb.m9Dao().getCollaborationLimits("comp-1")?.maxDiscussionRounds)
                assertEquals("HIGH", targetDb.communicationDao().getMessage("msg-1")?.priority)
                assertEquals("disc-1", targetDb.communicationDao().getMessage("msg-1")?.discussionId)
                assertEquals("emp-1", targetDb.taskDao().getById("t-1")?.reviewerEmployeeId)
                assertEquals("qa-policy", targetDb.knowledgeDao().getAllCompanyMemory().first().topicKey)
            } finally {
                targetDb.close()
            }
        } finally {
            db.close()
        }
    }
}
