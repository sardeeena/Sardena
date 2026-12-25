package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.db.*
import com.example.data.files.DeliverableFileManager
import com.example.engine.collaboration.AgentCommunicationEngine
import com.example.engine.memory.OrganizationalKnowledgeService
import com.example.engine.operations.*
import com.example.engine.orchestrator.ApprovalVerificationResult
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class M10ToolsAndGovernanceTest {

    @Test
    fun tools_enforcePermissionsOversizedPayloadRedactionAndHonestExternalConnectors() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, SardenaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            db.companyDao().upsertCompany(CompanyEntity("comp-1", "Sardena Gov", "Ops", "AI", "Remote"))
            db.departmentDao().upsert(DepartmentEntity("dept-ops", "comp-1", "Ops", "OPS", "Ops", "Run"))
            val agentNoExternal = EmployeeEntity("emp-basic", "comp-1", "Sam", "Analyst", "dept-ops", "SPECIALIST", toolsCsv = "READ")
            val agentWithPublish = EmployeeEntity("emp-pub", "comp-1", "Lina", "Manager", "dept-ops", "MANAGER", toolsCsv = "PUBLISH_CONTENT")
            db.employeeDao().upsert(agentNoExternal)
            db.employeeDao().upsert(agentWithPublish)

            val policies = ApprovalPolicyEngine(db)
            val files = DeliverableFileManager(context)
            val knowledge = OrganizationalKnowledgeService(db)
            val comm = AgentCommunicationEngine(db)
            val registry = ToolRegistryAndExecutor(db, policies, files, knowledge, comm)

            // 1. Permission denial for external.publish without grant
            val denied = registry.execute(
                "external.publish",
                """{"channel":"blog","title":"Hello"}""",
                ToolExecutionContext("comp-1", agentNoExternal)
            )
            assertEquals(ToolExecutionStatus.DENIED, denied.status)

            // 2. Oversized payload rejected cleanly
            val oversized = "x".repeat(70_000)
            val tooBig = registry.execute(
                "document.create",
                """{"title":"Huge","content":"$oversized"}""",
                ToolExecutionContext("comp-1", agentNoExternal)
            )
            assertEquals(ToolExecutionStatus.DENIED, tooBig.status)

            // 3. Secret redaction in audit record
            val secretCall = registry.execute(
                "knowledge.search",
                """{"query":"sk-supersecretkey123456"}""",
                ToolExecutionContext("comp-1", agentNoExternal)
            )
            assertEquals(ToolExecutionStatus.SUCCESS, secretCall.status)
            val rec = db.m10Dao().getAllToolExecutions().first { it.id == secretCall.executionRecordId }
            assertFalse(rec.inputPreview.contains("sk-supersecretkey123456"))

            // 4. Spreadsheet creation neutralizes formula injection
            val sheetRes = registry.execute(
                "spreadsheet.create",
                """{"title":"Budget","headers":["Name","Formula"],"rows":[["Test","=CMD|' /C calc'!A0"]]}""",
                ToolExecutionContext("comp-1", agentNoExternal)
            )
            assertEquals(ToolExecutionStatus.SUCCESS, sheetRes.status)
            assertNotNull(sheetRes.deliverable)
            val parsed = files.readXlsxWorkbook(java.io.File(sheetRes.deliverable!!.filePath).readBytes()).getOrThrow()
            assertTrue(parsed.first().rows[1][1].startsWith("'="))

            // 5. External connector requires approval first, then honestly reports unavailable
            val needsAppr = registry.execute(
                "external.publish",
                """{"channel":"web","title":"Release"}""",
                ToolExecutionContext("comp-1", agentWithPublish)
            )
            assertEquals(ToolExecutionStatus.NEEDS_APPROVAL, needsAppr.status)
            assertNotNull(needsAppr.approvalRequestId)

            val appr = db.governanceDao().getApprovalById(needsAppr.approvalRequestId!!)!!
            db.governanceDao().upsertApproval(appr.copy(status = "APPROVED", executionStatus = "APPROVED_PENDING_EXECUTION", decidedAt = System.currentTimeMillis()))

            // Tampered payload rejected
            val tampered = registry.execute(
                "external.publish",
                """{"channel":"web","title":"TAMPERED"}""",
                ToolExecutionContext("comp-1", agentWithPublish, approvalId = appr.id)
            )
            assertEquals(ToolExecutionStatus.DENIED, tampered.status)

            // Valid approved payload executes honestly -> FAILED EXTERNAL_CONNECTOR_UNAVAILABLE
            val unavail = registry.execute(
                "external.publish",
                """{"channel":"web","title":"Release"}""",
                ToolExecutionContext("comp-1", agentWithPublish, approvalId = appr.id)
            )
            assertEquals(ToolExecutionStatus.FAILED, unavail.status)
            assertEquals("EXTERNAL_CONNECTOR_UNAVAILABLE", unavail.errorMessage)
            assertEquals(
                "APPROVED_PENDING_EXECUTION",
                db.governanceDao().getApprovalById(appr.id)?.executionStatus
            )

            // Publication is explicitly draft-only in this build, so the unavailable
            // connector is never claimed as an external execution.
            val replay = registry.execute(
                "external.publish",
                """{"channel":"web","title":"Release"}""",
                ToolExecutionContext("comp-1", agentWithPublish, approvalId = appr.id)
            )
            assertEquals(ToolExecutionStatus.FAILED, replay.status)
            assertEquals(
                "APPROVED_PENDING_EXECUTION",
                db.governanceDao().getApprovalById(appr.id)?.executionStatus
            )
        } finally {
            db.close()
        }
    }

    @Test
    fun approvalPolicy_rejectsExpiredAndReplayedApprovals() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, SardenaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            db.companyDao().upsertCompany(CompanyEntity("comp-1", "Sardena", "Ops", "AI", "Remote"))
            db.employeeDao().upsert(
                EmployeeEntity("emp-1", "comp-1", "Alex", "Analyst", "dept-ops", "SPECIALIST")
            )
            db.companyDao().upsertCompany(CompanyEntity("comp-2", "Other Co", "Ops", "AI", "Remote"))
            db.employeeDao().upsert(
                EmployeeEntity("emp-2", "comp-2", "Blair", "Analyst", "dept-other", "SPECIALIST")
            )
            val policies = ApprovalPolicyEngine(db)
            val now = 1_000_000L
            val crossCompany = runCatching {
                policies.createBoundApprovalRequest(
                    companyId = "comp-2",
                    requestedByEmployeeId = "emp-2",
                    actionType = "FINANCIAL_TX",
                    actionCategory = ApprovalPolicyEngine.CAT_FINANCIAL_TX,
                    title = "Foreign spend",
                    justification = "Must be rejected",
                    payloadJson = """{"amount":1}""",
                    now = now
                )
            }
            assertTrue("Approval request for a non-active company must be rejected", crossCompany.isFailure)
            val forgedRequester = runCatching {
                policies.createBoundApprovalRequest(
                    companyId = "comp-1",
                    requestedByEmployeeId = "emp-2",
                    actionType = "FINANCIAL_TX",
                    actionCategory = ApprovalPolicyEngine.CAT_FINANCIAL_TX,
                    title = "Forged requester",
                    justification = "Must be rejected",
                    payloadJson = """{"amount":1}""",
                    now = now
                )
            }
            assertTrue("Requester from another company must be rejected", forgedRequester.isFailure)
            val req = policies.createBoundApprovalRequest(
                companyId = "comp-1",
                requestedByEmployeeId = "emp-1",
                actionType = "FINANCIAL_TX",
                actionCategory = ApprovalPolicyEngine.CAT_FINANCIAL_TX,
                title = "Spend",
                justification = "Needed",
                payloadJson = """{"amount":500}""",
                now = now
            )
            db.governanceDao().upsertApproval(req.copy(status = "APPROVED", executionStatus = "APPROVED_PENDING_EXECUTION", decidedAt = now))

            // Valid before expiry
            assertTrue(
                policies.verifyExecutionBinding(req.id, "FINANCIAL_TX", """{"amount":500}""", 1, "", "comp-1", now + 1000)
                    is ApprovalVerificationResult.Valid
            )
            // Expired rejected
            assertTrue(
                policies.verifyExecutionBinding(req.id, "FINANCIAL_TX", """{"amount":500}""", 1, "", "comp-1", req.expiresAt!! + 1)
                    is ApprovalVerificationResult.Invalid
            )
            // Only one worker can claim the approval, and completion requires that claim.
            assertEquals(1, db.governanceDao().claimApprovalForExecution(req.id, 1, now + 1500))
            assertEquals(0, db.governanceDao().claimApprovalForExecution(req.id, 1, now + 1600))
            assertTrue(policies.markApprovalExecuted(req.id, now + 2000))
            assertFalse("An already completed approval cannot be finalized twice", policies.markApprovalExecuted(req.id, now + 2100))
            assertTrue(
                policies.verifyExecutionBinding(req.id, "FINANCIAL_TX", """{"amount":500}""", 1, "", "comp-1", now + 3000)
                    is ApprovalVerificationResult.Invalid
            )
        } finally {
            db.close()
        }
    }
}
