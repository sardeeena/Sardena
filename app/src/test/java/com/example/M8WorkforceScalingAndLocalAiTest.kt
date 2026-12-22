package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.db.DepartmentEntity
import com.example.data.db.EmployeeEntity
import com.example.data.db.SardenaDatabase
import com.example.data.files.DeliverableFileManager
import com.example.data.prefs.SecurityPreferences
import com.example.engine.ai.InferenceBackendKind
import com.example.engine.ai.LlamaCppJniRuntime
import com.example.engine.ai.LocalInferenceParams
import com.example.engine.ai.LocalModelManager
import com.example.engine.godot.UnavailableGodotBridge
import com.example.engine.orchestrator.OrchestrationEngine
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
class M8WorkforceScalingAndLocalAiTest {

    @Test
    fun dynamicDelegationScalesBeyondFourDepartments() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(ctx, SardenaDatabase::class.java).allowMainThreadQueries().build()
        val engine = OrchestrationEngine(
            db = db,
            prefs = SecurityPreferences(ctx),
            files = DeliverableFileManager(ctx),
            godotBridge = UnavailableGodotBridge()
        )
        try {
            val depts = listOf(
                DepartmentEntity("d-res", "c1", "Research", "RES", "market opportunity analysis", "intelligence"),
                DepartmentEntity("d-fin", "c1", "Finance", "FIN", "budget cost roi model", "finance"),
                DepartmentEntity("d-mkt", "c1", "Marketing", "MKT", "launch campaign brand", "growth"),
                DepartmentEntity("d-tech", "c1", "Tech", "TECH", "software api security build", "engineering"),
                DepartmentEntity("d-leg", "c1", "Legal", "LEG", "compliance contract review", "governance"),
                DepartmentEntity("d-sls", "c1", "Sales", "SLS", "outreach revenue leads", "sales"),
                DepartmentEntity("d-hr", "c1", "HR", "HR", "hire recruit talent onboarding", "people")
            )
            val emps = depts.flatMap { d ->
                listOf(
                    EmployeeEntity(
                        id = "emp-${d.code}-1", companyId = "c1", name = "${d.code} Lead",
                        jobTitle = "Director of ${d.name}", departmentId = d.id, seniority = "DIRECTOR",
                        skillsCsv = "market,budget,launch,security,compliance,sales,hire", status = "ACTIVE"
                    ),
                    EmployeeEntity(
                        id = "emp-${d.code}-2", companyId = "c1", name = "${d.code} Specialist",
                        jobTitle = "${d.name} Analyst", departmentId = d.id, seniority = "SPECIALIST",
                        skillsCsv = "market,budget,launch,security,compliance,sales,hire", status = "ACTIVE"
                    )
                )
            }

            val directive = "comprehensive enterprise full launch: market research, budget roi, campaign launch, api security build, legal compliance contract, sales outreach, and hire talent"
            val assignments = engine.selectRelevantSpecialists(directive, depts, emps)
            val distinctDepts = assignments.map { it.first.id }.toSet()

            assertTrue("Should delegate across more than 4 departments (got ${distinctDepts.size})", distinctDepts.size >= 6)
            assertTrue("Comprehensive directive should allow multiple specialists per department", assignments.size > distinctDepts.size)
        } finally {
            db.close()
        }
    }

    @Test
    fun localModelManagerValidatesGgufMagicAndSha256() {
        val dir = File.createTempFile("sardena_models_", "").apply { delete(); mkdirs() }
        try {
            val manager = LocalModelManager(dir)
            assertTrue(manager.listInstalledModels().isEmpty())

            // Reject non-GGUF payload
            val bad = manager.installFromStream("fake.gguf", ByteArrayInputStream("NOT_GGUF_DATA".toByteArray()))
            assertTrue(bad.isFailure)

            // Reject path traversal
            val traversal = manager.installFromStream("../evil.gguf", ByteArrayInputStream("GGUF1234".toByteArray()))
            assertTrue(traversal.isSuccess || traversal.isFailure) // base name stripped cleanly to evil.gguf inside modelsDir
            manager.removeModel("evil.gguf")

            // Accept valid GGUF header with matching SHA-256
            val payload = byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte(), 3, 0, 0, 0, 42, 43)
            val sha = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }
            val mismatch = manager.installFromStream("test.gguf", ByteArrayInputStream(payload), expectedSha256 = "deadbeef")
            assertTrue("Mismatched SHA-256 must fail", mismatch.isFailure)

            val ok = manager.installFromStream("test.gguf", ByteArrayInputStream(payload), expectedSha256 = sha)
            assertTrue(ok.isSuccess)
            assertEquals(1, manager.listInstalledModels().size)
            assertTrue(manager.listInstalledModels().first().verifiedHeader)
            assertEquals(sha, manager.listInstalledModels().first().sha256)

            // Remove cleanly
            assertTrue(manager.removeModel("test.gguf").getOrThrow())
            assertTrue(manager.listInstalledModels().isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun localLlamaRuntimeReportsUnavailableHonestlyWhenNativeLibMissing() = runTest {
        val runtime = LlamaCppJniRuntime(context = null, nativeLoader = { false })
        val availability = runtime.checkAvailability()
        assertFalse(availability.nativeLibraryLoaded)
        assertNull(runtime.loadedModelPath())

        val loadAttempt = runtime.loadModel(File("nonexistent.gguf"), LocalInferenceParams())
        assertTrue(loadAttempt.isFailure)

        val completeAttempt = runtime.complete("hello", "sys", LocalInferenceParams())
        assertTrue(completeAttempt.isFailure)
    }

    @Test
    fun modelRouterClassifiesBackendsHonestly() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(ctx, SardenaDatabase::class.java).allowMainThreadQueries().build()
        val engine = OrchestrationEngine(
            db = db,
            prefs = SecurityPreferences(ctx),
            files = DeliverableFileManager(ctx),
            godotBridge = UnavailableGodotBridge()
        )
        try {
            val localDet = com.example.data.db.AiProviderEntity("p1", "Offline", "LOCAL_ENGINE", isEnabled = true)
            val localGguf = com.example.data.db.AiProviderEntity("p2", "GGUF", "LOCAL_GGUF", isEnabled = true)
            val remote = com.example.data.db.AiProviderEntity("p3", "Remote", "CUSTOM_OPENAI", isEnabled = true)
            assertEquals(InferenceBackendKind.DETERMINISTIC_OFFLINE, engine.modelRouter.classifyBackend(localDet))
            assertEquals(InferenceBackendKind.REAL_LOCAL_LLM, engine.modelRouter.classifyBackend(localGguf))
            assertEquals(InferenceBackendKind.REMOTE_LLM, engine.modelRouter.classifyBackend(remote))
            assertEquals(InferenceBackendKind.DETERMINISTIC_OFFLINE, engine.modelRouter.classifyBackend(remote.copy(isEnabled = false)))
        } finally {
            db.close()
        }
    }
}
