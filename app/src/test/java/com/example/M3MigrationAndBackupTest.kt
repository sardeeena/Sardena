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
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class M3MigrationAndBackupTest {

    @Test
    fun migration3To4_addsRequiredToolsColumnAndPreservesExistingTasks() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "sardena_migration_3_4_test.db"
        context.deleteDatabase(dbName)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(3) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE tasks (id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL)")
                        db.execSQL("INSERT INTO tasks (id, title) VALUES ('existing-task', 'Preserve me')")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                }).build()
        )
        val raw = helper.writableDatabase
        SardenaDatabase.MIGRATION_3_4.migrate(raw)
        raw.query("SELECT title, requiredToolsCsv FROM tasks WHERE id='existing-task'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Preserve me", c.getString(0))
            assertEquals("", c.getString(1))
        }
        helper.close()
        context.deleteDatabase(dbName)
    }
    @Test
    fun migration2To3_preservesExistingV2Rows_andCreatesM3Tables() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "sardena_migration_2_3_test.db"
        context.deleteDatabase(dbName)

        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(2) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("""
                            CREATE TABLE IF NOT EXISTS task_executions (
                                id TEXT NOT NULL PRIMARY KEY, taskId TEXT NOT NULL, employeeId TEXT NOT NULL,
                                modelId TEXT NOT NULL, status TEXT NOT NULL, inputPrompt TEXT NOT NULL,
                                outputText TEXT NOT NULL, errorText TEXT NOT NULL, durationMs INTEGER NOT NULL,
                                tokenEstimate INTEGER NOT NULL, startedAt INTEGER NOT NULL, finishedAt INTEGER,
                                attemptNumber INTEGER NOT NULL DEFAULT 1, executionOrigin TEXT NOT NULL DEFAULT 'NONE',
                                providerId TEXT NOT NULL DEFAULT '', fallbackUsed INTEGER NOT NULL DEFAULT 0,
                                fallbackReason TEXT NOT NULL DEFAULT '', idempotencyKey TEXT NOT NULL DEFAULT ''
                            )
                        """.trimIndent())
                        db.execSQL("""
                            CREATE TABLE IF NOT EXISTS messages (
                                id TEXT NOT NULL PRIMARY KEY, conversationId TEXT NOT NULL, senderId TEXT NOT NULL,
                                senderName TEXT NOT NULL, recipientId TEXT NOT NULL, messageType TEXT NOT NULL,
                                body TEXT NOT NULL, relatedTaskId TEXT, relatedProjectId TEXT,
                                attachmentDeliverableId TEXT, deliveryStatus TEXT NOT NULL, timestamp INTEGER NOT NULL
                            )
                        """.trimIndent())
                        db.execSQL("""
                            CREATE TABLE IF NOT EXISTS deliverables (
                                id TEXT NOT NULL PRIMARY KEY, companyId TEXT NOT NULL, title TEXT NOT NULL,
                                format TEXT NOT NULL, fileName TEXT NOT NULL, filePath TEXT NOT NULL,
                                sizeBytes INTEGER NOT NULL, createdByEmployeeId TEXT NOT NULL, departmentId TEXT,
                                projectId TEXT, taskId TEXT, summary TEXT NOT NULL, sha256 TEXT NOT NULL,
                                createdAt INTEGER NOT NULL
                            )
                        """.trimIndent())

                        db.execSQL("INSERT INTO task_executions VALUES ('ex-v2','t1','e1','m1','SUCCEEDED','in','out','',50,10,1,2,1,'DETERMINISTIC_OFFLINE','prov-local-engine',0,'','k1')")
                        db.execSQL("INSERT INTO messages VALUES ('m-v2','conv-1','owner','Owner','emp-ceo','TEXT','Hello v2',NULL,NULL,NULL,'DELIVERED',100)")
                        db.execSQL("INSERT INTO deliverables VALUES ('d-v2','c1','Old Report','MD','old.md','/tmp/old.md',120,'emp-ceo','dept-exec',NULL,'t1','sum','abc',100)")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                }).build()
        )
        val raw = helper.writableDatabase
        SardenaDatabase.MIGRATION_2_3.migrate(raw)

        // Verify v2 rows survived with M3 defaults
        raw.query("SELECT validationStatus, validationNotes, estimatedCostUsd FROM task_executions WHERE id='ex-v2'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("PENDING", c.getString(0))
            assertEquals("", c.getString(1))
            assertEquals(0.0, c.getDouble(2), 0.0001)
        }
        raw.query("SELECT senderRole, threadType, body FROM messages WHERE id='m-v2'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("", c.getString(0))
            assertEquals("CHAT", c.getString(1))
            assertEquals("Hello v2", c.getString(2))
        }
        raw.query("SELECT executionOrigin, validationStatus, currentVersion, title FROM deliverables WHERE id='d-v2'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("NONE", c.getString(0))
            assertEquals("PENDING", c.getString(1))
            assertEquals(1, c.getInt(2))
            assertEquals("Old Report", c.getString(3))
        }

        // Verify all 4 new M3 tables exist and are queryable
        listOf("ceo_plans", "ceo_plan_steps", "deliverable_versions", "agent_performance_records").forEach { table ->
            raw.query("SELECT name FROM sqlite_master WHERE type='table' AND name='$table'").use { c ->
                assertTrue("Expected table $table to exist after MIGRATION_2_3", c.moveToFirst())
            }
        }

        helper.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun encryptedBackupV4_roundTripsM3EntitiesAndRequiredTaskTools_withoutSecrets() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, SardenaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            CompanySeeder.seedIfNeeded(db, "Sardena M3 Corp", "AI", "Owner M3")
            val plan = CeoPlanEntity(
                id = "plan-1", companyId = CompanySeeder.DEFAULT_COMPANY_ID,
                conversationId = "conv-owner-ceo", ownerRequest = "Launch product research",
                status = "PROPOSED", summary = "2-step plan", reasoningSummary = "Scoped to RES + FIN",
                executionOrigin = ExecutionOrigin.DETERMINISTIC_OFFLINE.name, providerId = "prov-local-engine",
                modelId = "local-deterministic-v1"
            )
            val step = CeoPlanStepEntity(
                id = "step-1", planId = "plan-1", stepOrder = 1, title = "Market brief",
                objective = "Research pricing", departmentId = "dept-res", assigneeId = "emp-ceo",
                expectedFormat = "MD"
            )
            val deliv = DeliverableEntity(
                id = "deliv-1", companyId = CompanySeeder.DEFAULT_COMPANY_ID, title = "Brief",
                format = "MD", fileName = "brief.md", filePath = "/tmp/brief.md", sizeBytes = 42,
                createdByEmployeeId = "emp-ceo", executionOrigin = ExecutionOrigin.DETERMINISTIC_OFFLINE.name,
                validationStatus = "VALID", validationNotes = "OK", currentVersion = 2
            )
            val version = DeliverableVersionEntity(
                id = "ver-1", deliverableId = "deliv-1", versionNumber = 2, format = "MD",
                fileName = "brief.md", filePath = "/tmp/brief.md", sizeBytes = 42, sha256 = "deadbeef",
                executionOrigin = ExecutionOrigin.DETERMINISTIC_OFFLINE.name, validationStatus = "VALID",
                validationNotes = "OK", createdByEmployeeId = "emp-ceo"
            )
            val perf = AgentPerformanceRecordEntity(
                id = "perf-1", companyId = CompanySeeder.DEFAULT_COMPANY_ID, employeeId = "emp-ceo",
                taskId = "task-1", executionOrigin = ExecutionOrigin.DETERMINISTIC_OFFLINE.name,
                outcome = "VERIFIED", qualityScore = 90, validationPassed = true, durationMs = 150, tokenCount = 80
            )
            db.taskDao().upsert(
                TaskEntity(
                    id = "task-tools-1", companyId = CompanySeeder.DEFAULT_COMPANY_ID,
                    departmentId = "dept-res", title = "Tool-bound task", description = "Create report",
                    creatorId = "emp-ceo", assigneeId = "emp-ceo",
                    requiredToolsCsv = "DELIVERABLE_WRITE,RESEARCH_READ"
                )
            )
            db.ceoDao().upsertPlan(plan)
            db.ceoDao().upsertStep(step)
            db.knowledgeDao().upsertDeliverable(deliv)
            db.ceoDao().upsertVersion(version)
            db.ceoDao().insertPerformanceRecord(perf)
            db.knowledgeDao().upsertDepartmentMemory(
                DepartmentMemoryEntity("dm-1", CompanySeeder.DEFAULT_COMPANY_ID, "dept-res", "Research Playbook", "Verify top 5 competitors")
            )
            db.knowledgeDao().upsertEmployeeMemory(
                EmployeeMemoryEntity("em-1", CompanySeeder.DEFAULT_COMPANY_ID, "emp-ceo", "Tone", "Concise executive memos")
            )

            val manager = BackupManager(db)
            val (bytes, _) = manager.createEncryptedBackupBytes("VaultM3!2026")
            val inspect = manager.inspectAndDecrypt(bytes, "VaultM3!2026")
            assertTrue(inspect is RestoreResult.Success)
            val preview = (inspect as RestoreResult.Success).preview
            assertEquals(8, preview.schemaVersion)
            assertEquals(1, preview.ceoPlanCount)
            assertEquals(1, preview.deliverableVersionCount)
            assertEquals(1, preview.performanceRecordCount)

            val rawStr = preview.rawJson.toString()
            assertFalse(rawStr.contains("apiKey", ignoreCase = true))
            assertFalse(rawStr.contains("passcodeHash", ignoreCase = true))

            db.ceoDao().clearSteps()
            db.ceoDao().clearPlans()
            db.ceoDao().clearVersions()
            db.ceoDao().clearPerformanceRecords()
            db.knowledgeDao().clearDeliverables()
            db.knowledgeDao().clearDepartmentMemory()
            db.knowledgeDao().clearEmployeeMemory()

            manager.applyRestore(preview, "Owner M3")
            assertEquals(1, db.ceoDao().getAllPlans().size)
            assertEquals("DELIVERABLE_WRITE,RESEARCH_READ", db.taskDao().getById("task-tools-1")?.requiredToolsCsv)
            assertEquals("Launch product research", db.ceoDao().getPlanById("plan-1")?.ownerRequest)
            assertEquals(1, db.ceoDao().getStepsForPlan("plan-1").size)
            assertEquals("VALID", db.knowledgeDao().getDeliverableById("deliv-1")?.validationStatus)
            assertEquals(2, db.knowledgeDao().getDeliverableById("deliv-1")?.currentVersion)
            assertEquals(1, db.ceoDao().getVersionsForDeliverable("deliv-1").size)
            assertEquals(90, db.ceoDao().getAllPerformanceRecords().first().qualityScore)
            assertEquals(1, db.knowledgeDao().getAllDepartmentMemory().size)
            assertEquals(1, db.knowledgeDao().getAllEmployeeMemory().size)
        } finally {
            db.close()
        }
    }

    @Test
    fun encryptedBackupV2_backwardCompatibleRestore() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, SardenaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            CompanySeeder.seedIfNeeded(db, "V2 Compat", "Ops", "Owner")
            val v2Json = JSONObject().apply {
                put("schemaVersion", 2)
                put("exportedAt", 1_750_000_000_000L)
                put("company", JSONObject().apply {
                    put("id", CompanySeeder.DEFAULT_COMPANY_ID)
                    put("name", "V2 Compat")
                    put("tagline", "Tag")
                    put("industry", "Ops")
                    put("headquarters", "Local")
                })
                put("departments", JSONArray())
                put("employees", JSONArray())
                put("projects", JSONArray())
                put("tasks", JSONArray().apply {
                    put(JSONObject().apply {
                        put("id", "v2-t1"); put("companyId", CompanySeeder.DEFAULT_COMPANY_ID)
                        put("departmentId", "dept-ops"); put("title", "V2 Task")
                        put("description", "Desc"); put("creatorId", "owner"); put("assigneeId", "emp-ceo")
                        put("status", "QUEUED")
                    })
                })
                put("messages", JSONArray())
                put("deliverables", JSONArray())
                put("memory", JSONArray())
                put("approvals", JSONArray())
                put("auditLogs", JSONArray())
            }
            val bytes = encryptArchive(v2Json.toString(), "CompatPass!2")
            val manager = BackupManager(db)
            val res = manager.inspectAndDecrypt(bytes, "CompatPass!2")
            assertTrue(res is RestoreResult.Success)
            val preview = (res as RestoreResult.Success).preview
            assertEquals(2, preview.schemaVersion)
            assertEquals(0, preview.ceoPlanCount)
            manager.applyRestore(preview, "Owner")
            assertEquals("V2 Task", db.taskDao().getById("v2-t1")?.title)
        } finally {
            db.close()
        }
    }

    private fun encryptArchive(plainJson: String, password: String): ByteArray {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val spec = PBEKeySpec(password.toCharArray(), salt, 100_000, 256)
        val keyBytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
        val ct = cipher.doFinal(plainJson.toByteArray(Charsets.UTF_8))
        return ByteArrayOutputStream().apply {
            write("SRDN1".toByteArray(Charsets.US_ASCII))
            write(salt); write(iv); write(ct)
        }.toByteArray()
    }
}
