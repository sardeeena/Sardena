package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import com.example.data.db.*
import com.example.ui.SardenaUiState
import com.example.ui.screens.CeoCommandScreen
import com.example.ui.screens.CompanyHqScreen
import com.example.ui.theme.SardenaOpsTheme
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class M3CeoCommandUiTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun ceoCommandScreen_rendersAllSixSeparatedSections() {
        val ceo = EmployeeEntity(
            id = "emp-ceo", companyId = CompanySeeder.DEFAULT_COMPANY_ID,
            name = "Elena Vance", jobTitle = "Chief Executive Officer",
            departmentId = "dept-exec", seniority = "C_LEVEL", avatarInitials = "EV"
        )
        val dept = DepartmentEntity(
            id = "dept-exec", companyId = CompanySeeder.DEFAULT_COMPANY_ID,
            name = "Executive", code = "EXEC", description = "Leadership", objectives = "Steer company"
        )
        val plan = CeoPlanEntity(
            id = "plan-ui-1", companyId = CompanySeeder.DEFAULT_COMPANY_ID,
            conversationId = "conv-owner-ceo", ownerRequest = "Launch market plan",
            status = "PROPOSED", summary = "Execute 1 research workstream",
            reasoningSummary = "Selected Research lead based on skills.",
            executionOrigin = ExecutionOrigin.DETERMINISTIC_OFFLINE.name
        )
        val step = CeoPlanStepEntity(
            id = "step-ui-1", planId = "plan-ui-1", stepOrder = 1,
            title = "RES: Market Brief", objective = "Analyze demand",
            departmentId = "dept-exec", assigneeId = "emp-ceo", expectedFormat = "MD"
        )
        val deliv = DeliverableEntity(
            id = "del-ui-1", companyId = CompanySeeder.DEFAULT_COMPANY_ID,
            title = "Verified Brief", format = "MD", fileName = "brief.md",
            filePath = "/tmp/brief.md", sizeBytes = 256, createdByEmployeeId = "emp-ceo",
            executionOrigin = ExecutionOrigin.DETERMINISTIC_OFFLINE.name,
            validationStatus = "VALID", currentVersion = 1
        )
        val appr = ApprovalEntity(
            id = "ap-ui-1", companyId = CompanySeeder.DEFAULT_COMPANY_ID,
            requestedByEmployeeId = "emp-ceo", actionType = "FINANCIAL_TX",
            title = "Approve Q4 Budget", justification = "Pending Owner review",
            status = "PENDING", actionPayloadJson = "{}", actionPayloadHash = "abc", requestVersion = 1
        )
        val msg = MessageEntity(
            id = "m-ui-1", conversationId = "conv-owner-ceo", senderId = "emp-ceo",
            senderName = "Elena Vance (CEO)", recipientId = CompanySeeder.OWNER_ID,
            messageType = "TEXT", body = "Plan ready for your review.", senderRole = "C_LEVEL", threadType = "REVIEW"
        )
        val state = SardenaUiState(
            company = CompanyEntity(CompanySeeder.DEFAULT_COMPANY_ID, "Sardena Co", "Private HQ", "Tech", "Local"),
            departments = listOf(dept),
            employees = listOf(ceo),
            ceoPlans = listOf(plan),
            ceoPlanSteps = listOf(step),
            deliverables = listOf(deliv),
            approvals = listOf(appr),
            conversations = listOf(
                ConversationEntity("conv-owner-ceo", CompanySeeder.DEFAULT_COMPANY_ID, "Owner <> CEO", "OWNER_CEO", participantIdsCsv = "owner,emp-ceo")
            )
        )

        composeTestRule.setContent {
            SardenaOpsTheme(darkTheme = true) {
                CeoCommandScreen(
                    state = state,
                    observeMessages = { flowOf(listOf(msg)) },
                    onSendMessage = { _, _, done -> done() },
                    onNewConversation = {},
                    onExecutePlan = {},
                    onCancelPlan = {},
                    onRequestBriefing = {},
                    onDecideApproval = { _, _, _ -> },
                    onExecuteApproved = {},
                    onCancelTask = {},
                    onReviseTask = { _, _ -> }
                )
            }
        }

        composeTestRule.onNodeWithTag("ceo_command_screen").assertIsDisplayed()
        composeTestRule.onNodeWithTag("ceo_pending_decisions_section").assertIsDisplayed()
        composeTestRule.onNodeWithText("Pending Owner Decisions (1)").assertIsDisplayed()
        composeTestRule.onNodeWithTag("ceo_command_list")
            .performScrollToNode(hasTestTag("ceo_plan_card"))
        composeTestRule.onNodeWithTag("ceo_plan_card").assertIsDisplayed()
        composeTestRule.onNodeWithText("Proposed Plan").assertIsDisplayed()
        composeTestRule.onNodeWithTag("ceo_command_list")
            .performScrollToNode(hasTestTag("ceo_execute_plan_btn"))
        composeTestRule.onNodeWithTag("ceo_execute_plan_btn").assertIsDisplayed()
        composeTestRule.onNodeWithTag("ceo_command_list")
            .performScrollToNode(hasTestTag("ceo_deliverables_section"))
        composeTestRule.onNodeWithTag("ceo_deliverables_section").assertIsDisplayed()
    }

    @Test
    fun companyHqScreen_rendersM3CeoStatusAndConcurrencyPool() {
        val ceo = EmployeeEntity(
            id = "emp-ceo", companyId = CompanySeeder.DEFAULT_COMPANY_ID,
            name = "Elena Vance", jobTitle = "CEO",
            departmentId = "dept-exec", seniority = "C_LEVEL", avatarInitials = "EV",
            currentActivity = "Reviewing deliverables"
        )
        val state = SardenaUiState(
            company = CompanyEntity(CompanySeeder.DEFAULT_COMPANY_ID, "Sardena Co", "Private HQ", "Tech", "Local", maxConcurrency = 4),
            employees = listOf(ceo),
            activeJobCount = 1,
            effectiveConcurrencyLimit = 3
        )

        composeTestRule.setContent {
            SardenaOpsTheme(darkTheme = true) {
                CompanyHqScreen(
                    state = state,
                    onNavigate = {},
                    onEmergencyStop = {},
                    onResumeOps = {}
                )
            }
        }

        composeTestRule.onNodeWithText("CEO Command").assertIsDisplayed()
        composeTestRule.onNodeWithTag("hq_screen_list")
            .performScrollToNode(hasTestTag("hq_ceo_status_card"))
        composeTestRule.onNodeWithTag("hq_ceo_status_card").assertIsDisplayed()
        composeTestRule.onNodeWithText("POOL 1/3").assertIsDisplayed()
        composeTestRule.onNodeWithText("OFFLINE ENGINE").assertIsDisplayed()
    }
}
