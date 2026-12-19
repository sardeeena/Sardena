package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.backup.BackupManager
import com.example.data.backup.RestoreResult
import com.example.data.db.CompanySeeder
import com.example.data.db.DepartmentEntity
import com.example.data.db.EmployeeEntity
import com.example.data.db.ExecutionOrigin
import com.example.data.db.SardenaDatabase
import com.example.data.files.DeliverableFileManager
import com.example.engine.ai.AiRequest
import com.example.engine.ai.AiResponse
import com.example.engine.ai.StructuredLocalEngine
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SardenaOpsTest {

    private lateinit var context: Context
    private lateinit var db: SardenaDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, SardenaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun seeder_createsDepartmentsAndHierarchy_withoutArbitraryLimit() = runTest {
        CompanySeeder.seedIfNeeded(db, "Sardena Test Co", "Hospitality", "Test Owner")
        val depts = db.departmentDao().getAll()
        assertTrue("Expected >= 9 initial departments", depts.size >= 9)

        // Add custom department dynamically
        db.departmentDao().upsert(
            DepartmentEntity("dept-travel", CompanySeeder.DEFAULT_COMPANY_ID, "Travel & Tourism", "TRVL", "Tourism ops", "Expand Red Sea tours")
        )
        // Add 25 new employees to prove zero arbitrary 3/5/12 agent cap
        val extra = (1..25).map { idx ->
            EmployeeEntity(
                id = "emp-extra-$idx",
                companyId = CompanySeeder.DEFAULT_COMPANY_ID,
                name = "Specialist $idx",
                jobTitle = "Operations Specialist",
                departmentId = "dept-travel",
                seniority = "SPECIALIST",
                managerId = "emp-coo"
            )
        }
        db.employeeDao().upsertAll(extra)

        val allEmps = db.employeeDao().getAll()
        assertTrue("Expected > 40 employees stored locally", allEmps.size >= 40)
        assertEquals(25, db.employeeDao().countByDepartment("dept-travel"))
    }

    @Test
    fun encryptedBackup_roundTrip_andWrongPasswordRejected() = runTest {
        CompanySeeder.seedIfNeeded(db, "Sardena Vault Co", "Technology", "Owner A")
        val manager = BackupManager(db)

        val (archive, meta) = manager.createEncryptedBackupBytes("StrongPass!2026")
        assertTrue(archive.isNotEmpty())
        assertTrue(meta.employeeCount > 10)

        // Wrong password must fail cleanly
        val bad = manager.inspectAndDecrypt(archive, "WrongPassword99")
        assertTrue(bad is RestoreResult.Error)

        // Corrupted bytes must fail cleanly
        val corrupt = manager.inspectAndDecrypt(archive.copyOfRange(0, 12), "StrongPass!2026")
        assertTrue(corrupt is RestoreResult.Error)

        // Valid password returns accurate preview
        val ok = manager.inspectAndDecrypt(archive, "StrongPass!2026")
        assertTrue(ok is RestoreResult.Success)
        val preview = (ok as RestoreResult.Success).preview
        assertEquals("Sardena Vault Co", preview.companyName)
        assertEquals(meta.departmentCount, preview.departmentCount)
        assertEquals(meta.employeeCount, preview.employeeCount)

        // Wipe and restore
        db.employeeDao().clearAll()
        assertEquals(0, db.employeeDao().getAll().size)
        manager.applyRestore(preview, "Owner A")
        assertEquals(meta.employeeCount, db.employeeDao().getAll().size)
    }

    @Test
    fun deliverableFileManager_createsValidXlsxAndMarkdown() {
        val fm = DeliverableFileManager(context)
        val md = fm.writeTextDeliverable("Test Brief", "MD", "# Hello Sardena", "emp-ceo", "dept-exec", null, null, "Summary")
        assertTrue(File(md.filePath).exists())
        assertTrue(md.sizeBytes > 0)

        val xlsx = fm.writeXlsxDeliverable(
            "Budget Sheet",
            "Plan",
            listOf("Item", "Amount"),
            listOf(listOf("Discovery", "15000"), listOf("Total", "=SUM(B2:B2)")),
            "emp-cfo",
            "dept-fin",
            null,
            null,
            "Test workbook"
        )
        assertTrue(File(xlsx.filePath).exists())
        assertTrue(xlsx.sha256.length == 64)
        assertEquals("XLSX", xlsx.format)
    }

    @Test
    fun localDeterministicEngine_honestlyLabelsOutput() = runTest {
        CompanySeeder.seedIfNeeded(db, "Sardena AI", "Consulting", "Owner")
        val model = db.aiRegistryDao().getModel("local-deterministic-v1")!!
        val engine = StructuredLocalEngine()
        val resp = engine.generate(
            AiRequest("System", "Prepare investment budget for Hurghada.", "CFO", "Finance", "Karim Farouk"),
            model
        )
        assertTrue(resp is AiResponse.Success)
        val ok = resp as AiResponse.Success
        assertTrue(ok.isDeterministicFallback)
        assertTrue(ok.content.contains("Owner approval", ignoreCase = true))
    }
}
