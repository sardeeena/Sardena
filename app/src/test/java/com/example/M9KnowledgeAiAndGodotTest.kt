package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.db.*
import com.example.data.prefs.SecurityPreferences
import com.example.engine.ai.InferenceBackendKind
import com.example.engine.ai.ModelRouter
import com.example.engine.collaboration.ManagementIntelligenceEngine
import com.example.engine.collaboration.WorkforceManager
import com.example.engine.godot.GodotBridgeAvailability
import com.example.engine.godot.GodotBridgeContract
import com.example.engine.godot.GodotBridgeSyncManager
import com.example.engine.godot.OfficeEvent
import com.example.engine.godot.OfficeEventType
import com.example.engine.godot.OfficeStateMapper
import com.example.engine.godot.AvatarAnimationState
import com.example.engine.memory.OrganizationalKnowledgeService
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class M9KnowledgeAiAndGodotTest {

    private lateinit var ctx: Context
    private lateinit var db: SardenaDatabase
    private lateinit var recordedEvents: MutableList<OfficeEvent>
    private lateinit var syncManager: GodotBridgeSyncManager
    private lateinit var knowledgeService: OrganizationalKnowledgeService
    private lateinit var modelRouter: ModelRouter
    private lateinit var mgmtEngine: ManagementIntelligenceEngine

    private lateinit var ceo: EmployeeEntity
    private lateinit var analyst: EmployeeEntity

    @Before
    fun setup() = runTest {
        ctx = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(ctx, SardenaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        recordedEvents = mutableListOf()
        val bridge = object : GodotBridgeContract {
            override val availability = GodotBridgeAvailability.ACTIVE
            override fun dispatchEvent(event: OfficeEvent) { recordedEvents.add(event) }
            override fun setRenderMode(mode: String) = Unit
            override fun focusZone(zoneId: String) = Unit
            override fun followEmployee(employeeId: String?) = Unit
        }
        syncManager = GodotBridgeSyncManager(bridge)
        knowledgeService = OrganizationalKnowledgeService(db, syncManager)
        modelRouter = ModelRouter(db, SecurityPreferences(ctx))
        mgmtEngine = ManagementIntelligenceEngine(db, WorkforceManager(db), knowledgeService, syncManager)

        db.companyDao().upsertCompany(CompanyEntity(id = "comp-1", name = "Sardena AI", tagline = "Test", industry = "AI", headquarters = "Remote"))
        db.departmentDao().upsertAll(
            listOf(
                DepartmentEntity("dept-res", "comp-1", "Research", "RES", "Research", "Deliver insights", directorEmployeeId = "emp-ceo"),
                DepartmentEntity("dept-tech", "comp-1", "Engineering", "TECH", "Tech", "Ship reliable code")
            )
        )
        ceo = EmployeeEntity("emp-ceo", "comp-1", "Elena CEO", "CEO", "dept-res", "C_LEVEL", status = "ACTIVE", modelId = "mod-remote")
        analyst = EmployeeEntity("emp-ana", "comp-1", "Noah Analyst", "Analyst", "dept-tech", "SPECIALIST", status = "ACTIVE", modelId = "mod-remote")
        db.employeeDao().upsertAll(listOf(ceo, analyst))

        db.aiRegistryDao().upsertProviders(
            listOf(
                AiProviderEntity("prov-local-engine", "Local Deterministic", "LOCAL_ENGINE", isEnabled = true),
                AiProviderEntity("prov-gguf", "Local GGUF", "LOCAL_GGUF", isEnabled = true),
                AiProviderEntity("prov-remote", "Remote OpenAI", "CUSTOM_OPENAI", isEnabled = true)
            )
        )
        db.aiRegistryDao().upsertModels(
            listOf(
                AiModelEntity("local-deterministic-v1", "prov-local-engine", "Deterministic v1", "det-v1", profile = "GENERAL", licenseName = "Built-in"),
                AiModelEntity("mod-gguf", "prov-gguf", "Local 7B GGUF", "local-7b.gguf", profile = "GENERAL", licenseName = "Apache-2.0"),
                AiModelEntity("mod-remote", "prov-remote", "Remote GPT", "gpt-test", profile = "GENERAL", licenseName = "Commercial")
            )
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun knowledgeService_enforcesAccessBoundariesVersioningConflictsAndExpiration() = runTest {
        val now = 1_000_000L
        val ownerSecret = knowledgeService.recordKnowledge(
            companyId = "comp-1", title = "Owner Private Strategy", category = "POLICY",
            content = "Private acquisition target strategy", accessLevel = "OWNER_ONLY", topicKey = "ma-plan", now = now
        )
        val execNote = knowledgeService.recordKnowledge(
            companyId = "comp-1", title = "Executive Pricing Guidance", category = "DECISION",
            content = "Keep enterprise margin above forty percent", accessLevel = "EXECUTIVE", topicKey = "pricing", now = now
        )
        val companyV1 = knowledgeService.recordKnowledge(
            companyId = "comp-1", title = "Release Policy", category = "POLICY",
            content = "Always run regression tests before launch", accessLevel = "COMPANY", topicKey = "release-policy", now = now
        )
        val companyV2 = knowledgeService.recordKnowledge(
            companyId = "comp-1", title = "Release Policy", category = "POLICY",
            content = "Always run regression tests and security audit before launch", accessLevel = "COMPANY",
            topicKey = "release-policy", existingId = companyV1.id, changeNote = "Added security audit", now = now + 100
        )
        // Conflicting guidance on same topicKey (opposite polarity)
        knowledgeService.recordKnowledge(
            companyId = "comp-1", title = "Release Shortcut Memo", category = "NOTE",
            content = "Never run regression tests during hotfix", accessLevel = "COMPANY", topicKey = "release-policy", now = now + 200
        )
        // Expired entry
        knowledgeService.recordKnowledge(
            companyId = "comp-1", title = "Old Release Checklist", category = "NOTE",
            content = "Deprecated launch checklist", accessLevel = "COMPANY", topicKey = "old-release",
            expiresAt = now - 50L, now = now - 500L
        )

        // Analyst sees company policy, NOT ownerSecret or execNote, and NOT expired by default
        val analystHits = knowledgeService.searchForEmployee(analyst, "release pricing strategy", includeExpired = false, now = now)
        assertTrue(analystHits.any { it.memory.id == companyV2.id })
        assertFalse(analystHits.any { it.memory.id == ownerSecret.id })
        assertFalse(analystHits.any { it.memory.id == execNote.id })
        assertFalse(analystHits.any { it.memory.title.contains("Old Release") })

        // CEO sees EXECUTIVE note, still NOT OWNER_ONLY
        val ceoHits = knowledgeService.searchForEmployee(ceo, "pricing strategy", now = now)
        assertTrue(ceoHits.any { it.memory.id == execNote.id })
        assertFalse(ceoHits.any { it.memory.id == ownerSecret.id })

        // Immutable version history preserved
        val versions = knowledgeService.getVersionHistory(companyV1.id)
        assertEquals(2, versions.size)
        assertEquals(2, versions.first().versionNumber)
        assertEquals(1, versions.last().versionNumber)

        // Conflict detected on opposing polarity
        val conflicts = knowledgeService.detectConflicts("comp-1")
        assertTrue(conflicts.any { it.topicKey == "release-policy" })
        assertTrue(recordedEvents.any { it.type == OfficeEventType.KNOWLEDGE_SHARED })
    }

    @Test
    fun modelRouter_honorsDepartmentRemotePolicyAndHonestLocalGgufFallback() = runTest {
        // Without runtime/model manager attached, LOCAL_GGUF resolves honestly to DETERMINISTIC_OFFLINE
        val ggufResolution = modelRouter.resolveForEmployee(analyst, overrideModelId = "mod-gguf")
        assertEquals(InferenceBackendKind.DETERMINISTIC_OFFLINE, ggufResolution.backendKind)

        // Remote allowed initially
        val remoteBefore = modelRouter.resolveForEmployee(analyst)
        assertEquals(InferenceBackendKind.REMOTE_LLM, remoteBefore.backendKind)

        // Department policy disables remote LLM -> downgrades cleanly to DETERMINISTIC_OFFLINE
        db.m9Dao().upsertDepartmentModelPolicy(
            DepartmentModelPolicyEntity(
                departmentId = "dept-tech",
                companyId = "comp-1",
                allowRemoteLlm = false
            )
        )
        val remoteAfter = modelRouter.resolveForEmployee(analyst)
        assertEquals(InferenceBackendKind.DETERMINISTIC_OFFLINE, remoteAfter.backendKind)
    }

    @Test
    fun godotOfficeStateMapper_mapsM9BlockedReviewRevisionAndSupervisingStates() {
        val dept = DepartmentEntity("dept-res", "comp-1", "Research", "RES", "Research", "Deliver insights", directorEmployeeId = "emp-ceo")
        val tasks = listOf(
            TaskEntity(id = "t-blk", companyId = "comp-1", title = "Blocked task", description = "Wait", departmentId = "dept-res", assigneeId = "emp-ana", creatorId = "emp-ceo", status = TaskStatus.BLOCKED.name)
        )
        val snapshot = OfficeStateMapper.buildSnapshot(
            company = CompanyEntity("comp-1", "Sardena", tagline = "Test", industry = "AI", headquarters = "Remote"),
            departments = listOf(dept),
            employees = listOf(ceo, analyst),
            tasks = tasks,
            meetings = emptyList(),
            sequenceNumber = 10L
        )
        val ceoAvatar = snapshot.avatars.first { it.employeeId == "emp-ceo" }
        val anaAvatar = snapshot.avatars.first { it.employeeId == "emp-ana" }
        assertTrue(ceoAvatar.isManagerSupervising)
        assertTrue(anaAvatar.isBlocked)
        assertEquals(AvatarAnimationState.WAITING, anaAvatar.animationState)
        assertTrue(anaAvatar.activityLabel.contains("Blocked", ignoreCase = true))
        assertEquals(1, anaAvatar.workloadCount)

        val json = snapshot.toSnapshotJson()
        assertTrue(json.contains("\"isBlocked\":true"))
        assertTrue(json.contains("\"isManagerSupervising\":true"))
        assertTrue(json.contains("\"workloadCount\":1"))
    }

    @Test
    fun managementIntelligence_buildsAccurateCompanySummary() = runTest {
        db.taskDao().upsert(
            TaskEntity(id = "t-1", companyId = "comp-1", title = "Build Feature", description = "Dev", departmentId = "dept-tech", assigneeId = "emp-ana", creatorId = "emp-ceo", status = TaskStatus.BLOCKED.name)
        )
        db.taskDao().upsert(
            TaskEntity(id = "t-2", companyId = "comp-1", title = "Cross Dept Task", description = "Ops", departmentId = "dept-res", assigneeId = "emp-ana", creatorId = "emp-ceo", status = TaskStatus.IN_PROGRESS.name)
        )
        val summary = mgmtEngine.buildCompanyOperationalSummary()
        assertEquals(2, summary.activeEmployees)
        assertEquals(1, summary.tasksBlocked)
        assertEquals(1, summary.tasksInProgress)
        assertTrue(summary.resourceConflicts.any { it.contains("Noah Analyst") })
        assertEquals(2, summary.departmentReports.size)
    }
}
