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
class M10MigrationAndBackupTest {

    @Test
    fun migration6To7_preservesLegacyDataAndCreatesAllM10Tables() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "sardena_migration_6_7_test.db"
        context.deleteDatabase(dbName)

        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(6) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE companies (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL)")
                        db.execSQL("INSERT INTO companies VALUES ('comp-legacy', 'Legacy Co')")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )

        val raw = helper.writableDatabase
        SardenaDatabase.MIGRATION_6_7.migrate(raw)

        raw.query("SELECT name FROM companies WHERE id = 'comp-legacy'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Legacy Co", c.getString(0))
        }

        val expectedTables = listOf(
            "workflows",
            "workflow_steps",
            "tool_executions",
            "approval_policies",
            "workflow_templates",
            "deliverable_reviews",
            "learning_records"
        )
        expectedTables.forEach { table ->
            raw.query("SELECT name FROM sqlite_master WHERE type='table' AND name=?", arrayOf(table)).use { c ->
                assertTrue("Expected table $table after MIGRATION_6_7", c.moveToFirst())
            }
        }
        helper.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun encryptedBackupV8_roundTripsAllM10TablesAndRejectsCorruptedArchive() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, SardenaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val targetDb = Room.inMemoryDatabaseBuilder(context, SardenaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val comp = CompanyEntity("comp-1", "Sardena M10", "Ops", "AI", "Remote")
            db.companyDao().upsertCompany(comp)
            db.departmentDao().upsert(DepartmentEntity("dept-ops", "comp-1", "Operations", "OPS", "Ops", "Deliver"))
            db.employeeDao().upsert(EmployeeEntity("emp-1", "comp-1", "Ada", "COO", "dept-ops", "C_LEVEL"))

            db.m10Dao().upsertWorkflow(
                WorkflowEntity(id = "wf-1", companyId = "comp-1", title = "Launch Plan", objective = "Run end-to-end", status = WorkflowStatus.RUNNING.name)
            )
            db.m10Dao().upsertStep(
                WorkflowStepEntity(id = "wfs-1", workflowId = "wf-1", stepKey = "s1", stepOrder = 1, title = "Draft", objective = "Write draft", departmentId = "dept-ops", status = WorkflowStatus.COMPLETED.name)
            )
            db.m10Dao().insertToolExecution(
                ToolExecutionEntity(id = "texec-1", companyId = "comp-1", workflowId = "wf-1", stepId = "wfs-1", toolId = "document.create", agentId = "emp-1", status = ToolExecutionStatus.SUCCESS.name, outputSummary = "Created")
            )
            db.m10Dao().upsertApprovalPolicy(
                ApprovalPolicyEntity(id = "pol-1", companyId = "comp-1", actionCategory = "EXTERNAL_COMM", riskLevel = RiskLevel.HIGH.name, requiresOwnerApproval = true, allowedRolesCsv = "OWNER")
            )
            db.m10Dao().upsertTemplate(
                WorkflowTemplateEntity(id = "tpl-1", companyId = "comp-1", name = "Custom Flow", category = "CUSTOM", description = "Desc", stepsSpecJson = "[]")
            )
            db.m10Dao().insertDeliverableReview(
                DeliverableReviewEntity(id = "rev-1", companyId = "comp-1", deliverableId = "del-1", authorId = "emp-1", reviewerId = CompanySeeder.OWNER_ID, verdict = ReviewVerdict.APPROVED.name, feedback = "Looks good")
            )
            db.m10Dao().upsertLearningRecord(
                LearningRecordEntity(id = "lrn-1", companyId = "comp-1", title = "Checklist tip", category = "LESSON_LEARNED", content = "Verify sources", ownerEmployeeId = "emp-1", reviewStatus = "PENDING_REVIEW")
            )

            val backup = BackupManager(db)
            val (archive, meta) = backup.createEncryptedBackupBytes("M10Vault!2026")
            assertTrue(meta.sizeBytes > 0)

            // Reject tampered bytes honestly
            val tampered = archive.copyOf()
            tampered[tampered.size - 1] = (tampered.last().toInt() xor 0xFF).toByte()
            assertTrue(backup.inspectAndDecrypt(tampered, "M10Vault!2026") is RestoreResult.Error)

            // Decrypt and restore transactionally into clean target DB
            val inspected = backup.inspectAndDecrypt(archive, "M10Vault!2026")
            assertTrue(inspected is RestoreResult.Success)
            val preview = (inspected as RestoreResult.Success).preview
            assertEquals(8, preview.schemaVersion)

            val targetBackup = BackupManager(targetDb)
            targetBackup.applyRestore(preview, "Owner")

            assertEquals(1, targetDb.m10Dao().getAllWorkflows().size)
            assertEquals(1, targetDb.m10Dao().getAllSteps().size)
            assertEquals(1, targetDb.m10Dao().getAllToolExecutions().size)
            assertEquals(1, targetDb.m10Dao().getApprovalPolicies().size)
            assertEquals(1, targetDb.m10Dao().getAllTemplates().size)
            assertEquals(1, targetDb.m10Dao().getAllDeliverableReviews().size)
            assertEquals(1, targetDb.m10Dao().getAllLearningRecords().size)
            assertEquals("Checklist tip", targetDb.m10Dao().getLearningRecordById("lrn-1")?.title)
        } finally {
            db.close()
            targetDb.close()
        }
    }
}
