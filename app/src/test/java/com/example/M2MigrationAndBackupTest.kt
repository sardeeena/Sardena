package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.backup.BackupManager
import com.example.data.backup.RestoreResult
import com.example.data.db.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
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
class M2MigrationAndBackupTest {

    @Test
    fun startupOrphanCleanup_removesOnlyOldUnreferencedPrivateFiles() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, SardenaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val directory = java.io.File(context.filesDir, "deliverables").apply { mkdirs() }
        val now = System.currentTimeMillis()
        val stale = java.io.File(directory, "orphan-stale.bin").apply {
            writeBytes(byteArrayOf(1, 2, 3))
            setLastModified(now - 48L * 60L * 60L * 1000L)
        }
        val recent = java.io.File(directory, "orphan-recent.bin").apply {
            writeBytes(byteArrayOf(4, 5, 6))
            setLastModified(now - 60L * 60L * 1000L)
        }
        val referenced = java.io.File(directory, "referenced.bin").apply {
            writeBytes(byteArrayOf(7, 8, 9))
            setLastModified(now - 48L * 60L * 60L * 1000L)
        }
        try {
            CompanySeeder.seedIfNeeded(db, "Cleanup Co", "Ops", "Owner")
            db.knowledgeDao().upsertDeliverable(
                DeliverableEntity(
                    id = "persisted-attachment",
                    companyId = CompanySeeder.DEFAULT_COMPANY_ID,
                    title = "Persisted",
                    format = "ATTACHMENT",
                    fileName = referenced.name,
                    filePath = referenced.absolutePath,
                    sizeBytes = 3L,
                    createdByEmployeeId = CompanySeeder.OWNER_ID
                )
            )
            val manager = com.example.data.files.DeliverableFileManager(context, db)
            assertEquals(1, manager.cleanupOrphanedFiles(now = now))
            assertFalse("Stale unreferenced file should be removed", stale.exists())
            assertTrue("Recent file may still belong to an in-flight write", recent.exists())
            assertTrue("Persisted deliverable files must never be removed", referenced.exists())
        } finally {
            stale.delete()
            recent.delete()
            referenced.delete()
            directory.delete()
            db.close()
        }
    }

    // 19. Backup & restore of new v2 execution, approval, and dependency records (and no secrets leaked!)
    @Test
    fun encryptedBackupV2_roundTripsDependenciesExecutionsApprovals_withoutSecrets() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, SardenaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            CompanySeeder.seedIfNeeded(db, "Sardena V2 Corp", "Finance", "Owner V2")
            val t1 = TaskEntity("t1", CompanySeeder.DEFAULT_COMPANY_ID, null, "dept-exec", "Parent", "Desc", CompanySeeder.OWNER_ID, "emp-ceo", status = TaskStatus.COMPLETED.name, executionOrigin = ExecutionOrigin.LLM_GENERATED.name, idempotencyKey = "k-1")
            val t2 = TaskEntity("t2", CompanySeeder.DEFAULT_COMPANY_ID, null, "dept-fin", "Child", "Desc", CompanySeeder.OWNER_ID, "emp-cfo", status = TaskStatus.WAITING_FOR_APPROVAL.name, requiresApproval = true, approvalActionType = "FINANCIAL_TX", idempotencyKey = "k-2")
            db.taskDao().upsertAll(listOf(t1, t2))
            db.taskDao().upsertDependency(TaskDependencyEntity("t2", "t1"))
            db.taskDao().upsertExecution(TaskExecutionEntity("ex-1", "t1", "emp-ceo", "model-x", "SUCCEEDED", "in", "out", attemptNumber = 2, executionOrigin = ExecutionOrigin.LLM_GENERATED.name, providerId = "prov-x", fallbackUsed = false, idempotencyKey = "k-1"))
            db.governanceDao().upsertApproval(ApprovalEntity("ap-1", CompanySeeder.DEFAULT_COMPANY_ID, "emp-cfo", "FINANCIAL_TX", "Transfer", "Need approval", relatedTaskId = "t2", status = "PENDING", actionPayloadJson = """{"amt":100}""", actionPayloadHash = "abc123", requestVersion = 1, executionStatus = "NONE"))

            val manager = BackupManager(db)
            val (bytes, _) = manager.createEncryptedBackupBytes("VaultPass!2026")
            val inspect = manager.inspectAndDecrypt(bytes, "VaultPass!2026")
            assertTrue(inspect is RestoreResult.Success)
            val preview = (inspect as RestoreResult.Success).preview
            assertEquals(8, preview.schemaVersion)
            assertEquals(1, preview.executionCount)
            assertEquals(1, preview.approvalCount)

            val rawString = preview.rawJson.toString()
            assertFalse("Backup must never export apiKey fields", rawString.contains("apiKey", ignoreCase = true))
            assertFalse("Backup must never export passcodeHash", rawString.contains("passcodeHash", ignoreCase = true))

            db.taskDao().clearExecutions()
            db.taskDao().clearAll()
            db.governanceDao().clearApprovals()
            manager.applyRestore(preview, "Owner V2")

            assertEquals(2, db.taskDao().getAll().size)
            assertEquals(1, db.taskDao().getAllDependencies().size)
            assertEquals(1, db.taskDao().getAllExecutions().size)
            assertEquals(ExecutionOrigin.LLM_GENERATED.name, db.taskDao().getAllExecutions().first().executionOrigin)
            assertEquals("abc123", db.governanceDao().getApprovalById("ap-1")?.actionPayloadHash)
        } finally {
            db.close()
        }
    }

    // 20. Existing v1 backup backward compatibility
    @Test
    fun encryptedBackupV1_backwardCompatibleRestore_mapsLegacyStatuses() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, SardenaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            CompanySeeder.seedIfNeeded(db, "Legacy Co", "Ops", "Owner")
            val v1Json = JSONObject().apply {
                put("schemaVersion", 1)
                put("exportedAt", 1_700_000_000_000L)
                put("company", JSONObject().apply {
                    put("id", CompanySeeder.DEFAULT_COMPANY_ID)
                    put("name", "Legacy Co")
                    put("tagline", "Legacy tagline")
                    put("industry", "Ops")
                    put("headquarters", "Local")
                })
                put("departments", JSONArray())
                put("employees", JSONArray())
                put("relationships", JSONArray())
                put("projects", JSONArray())
                put("tasks", JSONArray().apply {
                    put(JSONObject().apply {
                        put("id", "old-t1"); put("companyId", CompanySeeder.DEFAULT_COMPANY_ID)
                        put("departmentId", "dept-ops"); put("title", "Legacy Done")
                        put("description", "Old"); put("creatorId", "owner"); put("assigneeId", "emp-ceo")
                        put("priority", "HIGH"); put("status", "DONE"); put("requiresApproval", false)
                    })
                    put(JSONObject().apply {
                        put("id", "old-t2"); put("companyId", CompanySeeder.DEFAULT_COMPANY_ID)
                        put("departmentId", "dept-ops"); put("title", "Legacy Todo")
                        put("description", "Old"); put("creatorId", "owner"); put("assigneeId", "emp-ceo")
                        put("priority", "MEDIUM"); put("status", "TODO"); put("requiresApproval", false)
                    })
                    put(JSONObject().apply {
                        put("id", "old-t3"); put("companyId", CompanySeeder.DEFAULT_COMPANY_ID)
                        put("departmentId", "dept-ops"); put("title", "Legacy Approval")
                        put("description", "Old"); put("creatorId", "owner"); put("assigneeId", "emp-ceo")
                        put("priority", "HIGH"); put("status", "NEEDS_APPROVAL"); put("requiresApproval", true)
                    })
                })
                put("conversations", JSONArray())
                put("messages", JSONArray())
                put("deliverables", JSONArray())
                put("companyMemory", JSONArray())
                put("approvals", JSONArray())
                put("auditLogs", JSONArray())
            }

            val v1Bytes = encryptLegacyArchive(v1Json.toString(), "LegacyPass!1")
            val manager = BackupManager(db)
            val res = manager.inspectAndDecrypt(v1Bytes, "LegacyPass!1")
            assertTrue(res is RestoreResult.Success)
            val preview = (res as RestoreResult.Success).preview
            assertEquals(1, preview.schemaVersion)
            assertEquals(3, preview.taskCount)

            manager.applyRestore(preview, "Owner")
            assertEquals(TaskStatus.COMPLETED.name, db.taskDao().getById("old-t1")?.status)
            assertEquals(TaskStatus.QUEUED.name, db.taskDao().getById("old-t2")?.status)
            assertEquals(TaskStatus.WAITING_FOR_APPROVAL.name, db.taskDao().getById("old-t3")?.status)
        } finally {
            db.close()
        }
    }

    // Real SQLite v1 -> v2 MIGRATION_1_2 test
    @Test
    fun migration1To2_preservesDataAndNormalizesLegacyStatuses() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "sardena_migration_test.db"
        context.deleteDatabase(dbName)

        // Create raw v1 schema matching M1 entities
        val v1Helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE IF NOT EXISTS ai_providers (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, providerType TEXT NOT NULL, baseUrl TEXT NOT NULL, requiresApiKey INTEGER NOT NULL, secretKeyAlias TEXT NOT NULL, isEnabled INTEGER NOT NULL, isDefault INTEGER NOT NULL, notes TEXT NOT NULL)")
                        db.execSQL("CREATE TABLE IF NOT EXISTS tasks (id TEXT NOT NULL PRIMARY KEY, companyId TEXT NOT NULL, projectId TEXT, departmentId TEXT NOT NULL, title TEXT NOT NULL, description TEXT NOT NULL, creatorId TEXT NOT NULL, assigneeId TEXT NOT NULL, priority TEXT NOT NULL, status TEXT NOT NULL, requiresApproval INTEGER NOT NULL, approvalActionType TEXT, resultSummary TEXT NOT NULL, retryCount INTEGER NOT NULL, maxRetries INTEGER NOT NULL, dueAt INTEGER, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, completedAt INTEGER)")
                        db.execSQL("CREATE TABLE IF NOT EXISTS task_executions (id TEXT NOT NULL PRIMARY KEY, taskId TEXT NOT NULL, employeeId TEXT NOT NULL, modelId TEXT NOT NULL, status TEXT NOT NULL, inputPrompt TEXT NOT NULL, outputText TEXT NOT NULL, errorText TEXT NOT NULL, durationMs INTEGER NOT NULL, tokenEstimate INTEGER NOT NULL, startedAt INTEGER NOT NULL, finishedAt INTEGER)")
                        db.execSQL("CREATE TABLE IF NOT EXISTS approvals (id TEXT NOT NULL PRIMARY KEY, companyId TEXT NOT NULL, requestedByEmployeeId TEXT NOT NULL, actionType TEXT NOT NULL, title TEXT NOT NULL, justification TEXT NOT NULL, riskLevel TEXT NOT NULL, relatedTaskId TEXT, status TEXT NOT NULL, ownerDecisionNote TEXT NOT NULL, requestedAt INTEGER NOT NULL, decidedAt INTEGER)")

                        db.execSQL("INSERT INTO ai_providers VALUES ('prov-1','Local','LOCAL_ENGINE','',0,'',1,1,'')")
                        db.execSQL("INSERT INTO tasks VALUES ('t-done','c1',NULL,'d1','Done Task','Desc','o','e','HIGH','DONE',0,NULL,'ok',0,2,NULL,1,1,2)")
                        db.execSQL("INSERT INTO tasks VALUES ('t-todo','c1',NULL,'d1','Todo Task','Desc','o','e','MEDIUM','TODO',0,NULL,'',0,2,NULL,1,1,NULL)")
                        db.execSQL("INSERT INTO tasks VALUES ('t-wait','c1',NULL,'d1','Wait Task','Desc','o','e','LOW','WAITING',0,NULL,'',0,2,NULL,1,1,NULL)")
                        db.execSQL("INSERT INTO tasks VALUES ('t-appr','c1',NULL,'d1','Appr Task','Desc','o','e','HIGH','NEEDS_APPROVAL',1,'FINANCIAL_TX','',0,2,NULL,1,1,NULL)")
                        db.execSQL("INSERT INTO task_executions VALUES ('ex1','t-done','e','m','SUCCEEDED','in','out','',10,5,1,2)")
                        db.execSQL("INSERT INTO approvals VALUES ('ap1','c1','e','FINANCIAL_TX','Pay','Why','HIGH','t-appr','PENDING','',1,NULL)")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                }).build()
        )
        val rawDb = v1Helper.writableDatabase
        SardenaDatabase.MIGRATION_1_2.migrate(rawDb)

        // Verify legacy rows survived & statuses normalized
        rawDb.query("SELECT id, status, executionOrigin FROM tasks ORDER BY id").use { c ->
            val map = mutableMapOf<String, Pair<String, String>>()
            while (c.moveToNext()) map[c.getString(0)] = c.getString(1) to c.getString(2)
            assertEquals("WAITING_FOR_APPROVAL", map["t-appr"]?.first)
            assertEquals("COMPLETED", map["t-done"]?.first)
            assertEquals("QUEUED", map["t-todo"]?.first)
            assertEquals("PAUSED", map["t-wait"]?.first)
            assertEquals("NONE", map["t-done"]?.second)
        }
        rawDb.query("SELECT healthStatus FROM ai_providers WHERE id='prov-1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("UNKNOWN", c.getString(0))
        }
        rawDb.query("SELECT attemptNumber, fallbackUsed FROM task_executions WHERE id='ex1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(1, c.getInt(0))
            assertEquals(0, c.getInt(1))
        }
        rawDb.query("SELECT requestVersion, executionStatus FROM approvals WHERE id='ap1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(1, c.getInt(0))
            assertEquals("NONE", c.getString(1))
        }
        v1Helper.close()
        context.deleteDatabase(dbName)
    }

    private fun encryptLegacyArchive(plainJson: String, password: String): ByteArray {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val spec = PBEKeySpec(password.toCharArray(), salt, 100_000, 256)
        val keyBytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
        val ct = cipher.doFinal(plainJson.toByteArray(Charsets.UTF_8))
        return ByteArrayOutputStream().apply {
            write("SRDN1".toByteArray(Charsets.US_ASCII))
            write(salt)
            write(iv)
            write(ct)
        }.toByteArray()
    }
}
