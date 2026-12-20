package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.example.data.db.*
import com.example.ui.SardenaUiState
import com.example.ui.screens.OwnerOfficeScreen
import com.example.ui.screens.ProjectsTasksScreen
import com.example.ui.theme.SardenaOpsTheme
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class M2OwnerApprovalUiTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun ownerOffice_approvalCard_invokesApproveAndExecuteCallbacksSeparately() {
        var decidedDecision: String? = null
        var executedApprovalId: String? = null

        val pending = ApprovalEntity(
            id = "appr-pending",
            companyId = "c1",
            requestedByEmployeeId = "emp-ceo",
            actionType = "EXTERNAL_EMAIL",
            title = "Approve Partner Outreach",
            justification = "Draft email ready",
            status = "PENDING",
            actionPayloadJson = "{}",
            actionPayloadHash = "a1b2c3d4e5f6"
        )
        val approved = ApprovalEntity(
            id = "appr-exec",
            companyId = "c1",
            requestedByEmployeeId = "emp-cfo",
            actionType = "FINANCIAL_TX",
            title = "Wire Deposit Draft",
            justification = "Awaiting execution handler",
            status = "APPROVED",
            executionStatus = "APPROVED_PENDING_EXECUTION",
            actionPayloadJson = "{}",
            actionPayloadHash = "f6e5d4c3b2a1"
        )

        val state = SardenaUiState(
            company = CompanyEntity("c1", "Sardena OPS", "Local AI", "Ops", "Local"),
            approvals = listOf(pending, approved),
            tasks = listOf(
                TaskEntity("t1", "c1", null, "dept-exec", "T1", "D1", "owner", "emp-ceo", status = TaskStatus.WAITING_FOR_APPROVAL.name),
                TaskEntity("t2", "c1", null, "dept-fin", "T2", "D2", "owner", "emp-cfo", status = TaskStatus.APPROVED_PENDING_EXECUTION.name)
            )
        )

        composeTestRule.setContent {
            SardenaOpsTheme(darkTheme = true) {
                OwnerOfficeScreen(
                    state = state,
                    onSubmitDirective = {},
                    onDecideApproval = { _, decision, _ -> decidedDecision = decision },
                    onExecuteApproved = { executedApprovalId = it.id },
                    onEmergencyStop = {},
                    onResumeOps = {},
                    onEndMeeting = { _, _ -> },
                    onLockSession = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("owner_office_list").performScrollToNode(hasText("Approve Partner Outreach"))
        composeTestRule.onNodeWithText("Approve Partner Outreach").assertIsDisplayed()
        composeTestRule.onNodeWithTag("owner_office_list").performScrollToNode(hasText("Approve"))
        composeTestRule.onNodeWithText("Approve").performClick()
        assertEquals("APPROVED", decidedDecision)

        composeTestRule.onNodeWithTag("owner_office_list").performScrollToNode(hasText("Run Authorized Handler"))
        composeTestRule.onNodeWithText("Run Authorized Handler").performClick()
        assertEquals("appr-exec", executedApprovalId)
    }

    @Test
    fun projectsTasks_opensTaskDetailInspectionDialogWithProvenance() {
        val dept = DepartmentEntity("dept-tech", "c1", "Technology", "TECH", "Eng", "Ship")
        val emp = EmployeeEntity("emp-cto", "c1", "Nadia", "CTO", "dept-tech", "C_LEVEL")
        val task = TaskEntity(
            id = "task-inspect",
            companyId = "c1",
            departmentId = dept.id,
            title = "Security Hardening Review",
            description = "Audit TLS pinning",
            creatorId = "emp-ceo",
            assigneeId = emp.id,
            status = TaskStatus.COMPLETED.name,
            executionOrigin = ExecutionOrigin.DETERMINISTIC_OFFLINE.name,
            fallbackUsed = true,
            fallbackReason = "Local Ollama offline",
            idempotencyKey = "idem-sec-42"
        )
        val exec = TaskExecutionEntity(
            id = "exec-1",
            taskId = task.id,
            employeeId = emp.id,
            modelId = "local-deterministic-v1",
            status = "SUCCEEDED",
            inputPrompt = "Audit",
            outputText = "Done",
            attemptNumber = 1,
            executionOrigin = ExecutionOrigin.DETERMINISTIC_OFFLINE.name,
            fallbackUsed = true,
            fallbackReason = "Local Ollama offline"
        )

        composeTestRule.setContent {
            SardenaOpsTheme(darkTheme = true) {
                ProjectsTasksScreen(
                    projects = emptyList(),
                    tasks = listOf(task),
                    dependencies = emptyList(),
                    approvals = emptyList(),
                    departments = listOf(dept),
                    employees = listOf(emp),
                    initialShowTasks = true,
                    observeExecutions = { flowOf(listOf(exec)) },
                    onCreateProject = { _, _, _, _, _ -> },
                    onCreateTask = { _, _, _, _, _, _, _ -> },
                    onRunTaskNow = {},
                    onRetryTask = {},
                    onCancelTask = {},
                    onMoveTaskStatus = { _, _ -> }
                )
            }
        }

        composeTestRule.onNodeWithText("Security Hardening Review").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Idempotency Key: idem-sec-42").assertIsDisplayed()
        composeTestRule.onNodeWithText("Fallback recorded: Local Ollama offline").assertIsDisplayed()
    }
}
