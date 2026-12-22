package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.db.*
import com.example.data.files.DeliverableFileManager
import com.example.engine.godot.GodotInboundAction
import com.example.engine.godot.OfficeEventType
import com.example.engine.memory.OrganizationalKnowledgeService
import com.example.engine.operations.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class M10TemplatesQaLearningMetricsTest {

    @Test
    fun templates_seedAndInstantiateThreeBuiltInFlowsWithoutFakeData() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, SardenaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            db.companyDao().upsertCompany(CompanyEntity("comp-1", "Sardena", "Ops", "AI", "Remote"))
            db.departmentDao().upsert(DepartmentEntity("dept-ops", "comp-1", "Operations", "OPS", "Ops", "Run"))
            db.departmentDao().upsert(DepartmentEntity("dept-mkt", "comp-1", "Marketing", "MARKETING", "Mkt", "Grow"))
            db.departmentDao().upsert(DepartmentEntity("dept-fin", "comp-1", "Finance", "FINANCE", "Fin", "Track"))
            db.departmentDao().upsert(DepartmentEntity("dept-sales", "comp-1", "Sales", "SALES", "Sales", "Close"))

            val templates = WorkflowTemplates(db)
            templates.ensureDefaultTemplates("comp-1")
            val all = db.m10Dao().getAllTemplates()
            assertEquals(3, all.size)

            val (mktWf, mktSteps) = templates.instantiateWorkflow("comp-1", WorkflowTemplates.ID_MARKETING_CAMPAIGN, "Q1 Launch", "Plan launch")
            assertEquals(7, mktSteps.size)
            assertTrue(mktSteps.any { it.requiresApproval })
            assertEquals(WorkflowStatus.READY.name, mktWf.status)

            val (_, onboardSteps) = templates.instantiateWorkflow("comp-1", WorkflowTemplates.ID_CUSTOMER_ONBOARDING, "New Client", "Onboard")
            assertEquals(5, onboardSteps.size)

            val (_, finSteps) = templates.instantiateWorkflow("comp-1", WorkflowTemplates.ID_FINANCIAL_REPORTING, "Monthly Close", "Close books")
            assertEquals(5, finSteps.size)
        } finally {
            db.close()
        }
    }

    @Test
    fun qaReview_blocksSelfApprovalPreservesMinorityOpinionsAndGatesLearning() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, SardenaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            db.companyDao().upsertCompany(CompanyEntity("comp-1", "Sardena", "Ops", "AI", "Remote"))
            db.departmentDao().upsert(DepartmentEntity("dept-ops", "comp-1", "Operations", "OPS", "Ops", "Run"))
            val author = EmployeeEntity("emp-author", "comp-1", "Kai", "Writer", "dept-ops", "SPECIALIST")
            val reviewer = EmployeeEntity("emp-reviewer", "comp-1", "Nora", "Manager", "dept-ops", "MANAGER")
            db.employeeDao().upsert(author)
            db.employeeDao().upsert(reviewer)

            val files = DeliverableFileManager(context)
            val deliv = files.writeTextDeliverable("Report", "MD", "# Report\n\nContent pending review.", author.id, "dept-ops", null, null, "Draft")
                .copy(companyId = "comp-1")
            db.knowledgeDao().upsertDeliverable(deliv)
            db.m10Dao().upsertWorkflow(WorkflowEntity("wf-qa", "comp-1", title = "QA Flow", objective = "Review", status = WorkflowStatus.REVIEW.name))
            db.m10Dao().upsertStep(WorkflowStepEntity("wfs-qa", "wf-qa", "doc", 1, "Doc", "Write", "dept-ops", deliverableId = deliv.id, status = WorkflowStatus.COMPLETED.name))

            val knowledge = OrganizationalKnowledgeService(db)
            val service = QualityAndLearningService(db, knowledge)

            // Self-approval blocked
            val selfRes = service.submitDeliverableReview(
                deliverableId = deliv.id,
                reviewerId = author.id,
                verdict = ReviewVerdict.APPROVED,
                checks = QualityCheckBundle(),
                feedback = "Self approved",
                requireIndependentReview = true
            )
            assertTrue(selfRes.isFailure)

            // Independent reviewer requests revision with minority opinion -> step returned to READY
            val revRes = service.submitDeliverableReview(
                deliverableId = deliv.id,
                reviewerId = reviewer.id,
                verdict = ReviewVerdict.APPROVED,
                checks = QualityCheckBundle(sources = false), // forces REVISION_REQUIRED
                feedback = "Add verified sources.",
                workflowId = "wf-qa",
                stepId = "wfs-qa",
                minorityOpinions = listOf("Formatting already meets draft standards.")
            ).getOrThrow()
            assertEquals(ReviewVerdict.REVISION_REQUIRED.name, revRes.verdict)
            assertTrue(revRes.minorityOpinionsJson.contains("Formatting already meets"))
            assertEquals(WorkflowStatus.READY.name, db.m10Dao().getStepById("wfs-qa")?.status)

            // Learning candidate stays PENDING_REVIEW and non-executive cannot promote it
            val candidate = service.recordLearningCandidate("comp-1", "Source Rule", "PROCEDURE", "Always cite sources.", author.id, workflowId = "wf-qa")
            assertEquals("PENDING_REVIEW", candidate.reviewStatus)
            assertTrue(service.approveAndPromoteLearning(candidate.id, author.id, approve = true).isFailure)

            // Owner approves -> promoted into organizational memory
            val promoted = service.approveAndPromoteLearning(candidate.id, CompanySeeder.OWNER_ID, approve = true).getOrThrow()
            assertEquals("APPROVED", promoted.reviewStatus)
            assertNotNull(promoted.promotedMemoryId)
            assertTrue(db.knowledgeDao().getAllCompanyMemory().any { it.id == promoted.promotedMemoryId })

            // Real metrics reflect persisted counts accurately
            val metrics = OperationsMetricsService(db).computeSnapshot("comp-1")
            assertEquals(1, metrics.totalWorkflows)
            assertEquals(1, metrics.totalDeliverableReviews)
            assertEquals(100f, metrics.reviewRejectionRatePct, 0.01f)
            assertEquals(0, metrics.pendingLearningRecords)

            // Godot M10 inbound SELECT_WORKFLOW parsing & event enum check
            val parsed = GodotInboundAction.parseSecurely("""{"action":"SELECT_WORKFLOW","workflowId":"wf-qa"}""")
            assertTrue(parsed is GodotInboundAction.SelectWorkflow && parsed.workflowId == "wf-qa")
            assertEquals(OfficeEventType.WORKFLOW_COMPLETED, OfficeEventType.fromWireName("WORKFLOW_COMPLETED"))
        } finally {
            db.close()
        }
    }
}
