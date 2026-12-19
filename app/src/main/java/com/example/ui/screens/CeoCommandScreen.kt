package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.db.*
import com.example.engine.orchestrator.CeoExecutiveAgent
import com.example.ui.SardenaUiState
import com.example.ui.components.AvatarBadge
import com.example.ui.components.StatusBadge
import com.example.ui.components.StatusBadgeForState
import com.example.ui.components.formatTimeShort
import com.example.ui.theme.SardenaTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.json.JSONArray

/**
 * M3 CEO Conversation & Command Center.
 *
 * Clearly separates:
 * 1) CEO Response & Conversation (multi-session chat, honest ExecutionOrigin)
 * 2) Proposed Plan (summary, reasoning summary, extracted objective/constraints/deadline)
 * 3) Delegated Assignments (step assignees, dependencies, approval gates)
 * 4) Actual Execution (linked task status, retry/failure visibility, cancel/revise actions)
 * 5) Verified Deliverables (validationStatus, version, origin)
 * 6) Pending Owner Decisions (approvals bound to Owner-only gate)
 *
 * Zero fake typing indicators or fabricated AI activity.
 */
@Composable
fun CeoCommandScreen(
    state: SardenaUiState,
    observeMessages: (String) -> Flow<List<MessageEntity>>,
    onSendMessage: (text: String, conversationId: String, onDone: () -> Unit) -> Unit,
    onNewConversation: (onCreated: (String) -> Unit) -> Unit,
    onExecutePlan: (String) -> Unit,
    onCancelPlan: (String) -> Unit,
    onRequestBriefing: (String) -> Unit,
    onDecideApproval: (ApprovalEntity, String, String) -> Unit,
    onExecuteApproved: (ApprovalEntity) -> Unit,
    onCancelTask: (String) -> Unit,
    onReviseTask: (String, String) -> Unit,
    modifier: Modifier = Modifier
) {
    val ext = SardenaTheme.extended
    val ceo = remember(state.employees) {
        state.employees.firstOrNull { it.id == "emp-ceo" }
            ?: state.employees.firstOrNull { it.seniority == "C_LEVEL" }
    }
    val ceoConversations = remember(state.conversations) {
        state.conversations.filter { it.conversationType == "OWNER_CEO" }
            .sortedByDescending { it.lastMessageAt }
    }

    var activeConvId by remember {
        mutableStateOf(ceoConversations.firstOrNull()?.id ?: CeoExecutiveAgent.DEFAULT_CEO_CONVERSATION_ID)
    }
    LaunchedEffect(ceoConversations.map { it.id }) {
        if (ceoConversations.isNotEmpty() && ceoConversations.none { it.id == activeConvId }) {
            activeConvId = ceoConversations.first().id
        }
    }

    val messagesFlow = remember(activeConvId) { observeMessages(activeConvId) }
    val messages by messagesFlow.collectAsState(initial = emptyList())

    var draft by remember { mutableStateOf("") }
    var isSending by remember { mutableStateOf(false) }

    val activePlans = remember(state.ceoPlans, activeConvId) {
        state.ceoPlans.filter { it.conversationId == activeConvId }
            .sortedByDescending { it.updatedAt }
    }
    val latestPlan = activePlans.firstOrNull()
    val latestPlanSteps = remember(state.ceoPlanSteps, latestPlan?.id) {
        if (latestPlan == null) emptyList()
        else state.ceoPlanSteps.filter { it.planId == latestPlan.id }.sortedBy { it.stepOrder }
    }
    val pendingApprovals = remember(state.approvals) {
        state.approvals.filter { it.status == "PENDING" }
    }
    val verifiedDeliverables = remember(state.deliverables, latestPlan?.projectId) {
        if (latestPlan?.projectId != null) {
            state.deliverables.filter { it.projectId == latestPlan.projectId }
        } else {
            state.deliverables.take(4)
        }
    }
    val empById = remember(state.employees) { state.employees.associateBy { it.id } }
    val deptById = remember(state.departments) { state.departments.associateBy { it.id } }
    val taskById = remember(state.tasks) { state.tasks.associateBy { it.id } }

    val ceoModel = remember(ceo?.modelId, state.models) {
        state.models.firstOrNull { it.id == ceo?.modelId }
    }
    val ceoProvider = remember(ceoModel?.providerId, state.providers) {
        state.providers.firstOrNull { it.id == ceoModel?.providerId }
    }

    Column(modifier = modifier.fillMaxSize().testTag("ceo_command_screen")) {
        // Header & Provider Status Strip
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 1.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AvatarBadge(ceo?.avatarInitials ?: "CE", ceo?.avatarColorHex ?: "#C9A24B", size = 40.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${ceo?.name ?: "Executive CEO"} • Command Center",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (ceoProvider != null && ceoProvider.providerType != "LOCAL_ENGINE" && ceoProvider.isEnabled) {
                                "Provider: ${ceoProvider.name} (${ceoProvider.healthStatus})"
                            } else {
                                "Built-in Deterministic Offline Planner (No LLM active)"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = { onRequestBriefing(activeConvId) },
                        modifier = Modifier.testTag("ceo_briefing_btn")
                    ) {
                        Icon(Icons.Filled.Assessment, contentDescription = "Request consolidated executive briefing", tint = ext.gold)
                    }
                    IconButton(
                        onClick = { onNewConversation { id -> activeConvId = id } },
                        modifier = Modifier.testTag("ceo_new_chat_btn")
                    ) {
                        Icon(Icons.Filled.AddComment, contentDescription = "Start new CEO conversation", tint = MaterialTheme.colorScheme.primary)
                    }
                }

                // Conversation selector chips
                if (ceoConversations.size > 1) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ceoConversations.forEach { conv ->
                            FilterChip(
                                selected = conv.id == activeConvId,
                                onClick = { activeConvId = conv.id },
                                label = { Text(conv.title.take(24), maxLines = 1) }
                            )
                        }
                    }
                }
            }
        }

        // Main Scrollable Feed with explicit 6-section visual separation
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth().testTag("ceo_command_list"),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Section 6 (Surfaced First if Action Needed): Pending Owner Decisions
            if (pendingApprovals.isNotEmpty()) {
                item(key = "sec_decisions") {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = ext.amberContainer,
                        border = BorderStroke(1.dp, ext.amber.copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth().testTag("ceo_pending_decisions_section")
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Pending Owner Decisions (${pendingApprovals.size})", style = MaterialTheme.typography.titleSmall, color = ext.amber, fontWeight = FontWeight.Bold)
                            pendingApprovals.take(3).forEach { appr ->
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("${appr.title} • ${appr.actionType}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                                    Text(appr.justification, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(
                                            onClick = { onDecideApproval(appr, "APPROVED", "Approved from CEO Command Center") },
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        ) { Text("Approve") }
                                        OutlinedButton(
                                            onClick = { onDecideApproval(appr, "REJECTED", "Rejected from CEO Command Center") },
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        ) { Text("Reject") }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Section 2 & 3: Proposed Plan & Delegated Assignments
            if (latestPlan != null) {
                item(key = "sec_plan_${latestPlan.id}") {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth().testTag("ceo_plan_card")
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Proposed Plan", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    StatusBadge(latestPlan.executionOrigin, if (latestPlan.executionOrigin == ExecutionOrigin.LLM_GENERATED.name) ext.emerald else ext.info)
                                    StatusBadgeForState(latestPlan.status)
                                }
                            }
                            Text(latestPlan.summary, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = "Reasoning: ${latestPlan.reasoningSummary}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (latestPlan.extractedDeadline.isNotBlank() || latestPlan.extractedConstraints.isNotBlank()) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (latestPlan.extractedDeadline.isNotBlank()) {
                                        StatusBadge("Due: ${latestPlan.extractedDeadline}", ext.gold)
                                    }
                                    if (latestPlan.extractedConstraints.isNotBlank()) {
                                        StatusBadge(latestPlan.extractedConstraints.take(36), ext.amber)
                                    }
                                }
                            }

                            if (latestPlan.status == "NEEDS_CLARIFICATION") {
                                val questions = remember(latestPlan.clarificationQuestionsJson) {
                                    runCatching {
                                        val arr = JSONArray(latestPlan.clarificationQuestionsJson)
                                        (0 until arr.length()).map { arr.optString(it) }
                                    }.getOrDefault(emptyList())
                                }
                                questions.forEachIndexed { idx, q ->
                                    Text("${idx + 1}. $q", style = MaterialTheme.typography.bodySmall, color = ext.gold)
                                }
                            }

                            if (latestPlanSteps.isNotEmpty()) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                Text("Delegated Assignments & Execution", style = MaterialTheme.typography.labelLarge, color = ext.gold)
                                latestPlanSteps.forEach { step ->
                                    val dept = deptById[step.departmentId]
                                    val emp = empById[step.assigneeId]
                                    val task = step.taskId?.let { taskById[it] }
                                    Surface(
                                        shape = MaterialTheme.shapes.small,
                                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                                        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text("${step.stepOrder}. ${step.title}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                                StatusBadgeForState(task?.status ?: step.status)
                                            }
                                            Text(
                                                text = "${dept?.code ?: step.departmentId} • ${emp?.name ?: step.assigneeId} • Output: ${step.expectedFormat}" +
                                                    if (step.requiresApproval) " • Gate: ${step.approvalActionType}" else "",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            if (task != null && task.resultSummary.isNotBlank()) {
                                                Text(task.resultSummary, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                            }
                                            if (task != null && task.status !in listOf("COMPLETED", "CANCELLED")) {
                                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    if (task.status == "APPROVED_PENDING_EXECUTION" && task.approvalId != null) {
                                                        val ap = state.approvals.firstOrNull { it.id == task.approvalId }
                                                        if (ap != null) {
                                                            TextButton(onClick = { onExecuteApproved(ap) }, modifier = Modifier.heightIn(min = 48.dp)) {
                                                                Text("Run Approved Handler")
                                                            }
                                                        }
                                                    }
                                                    if (task.status == "FAILED") {
                                                        TextButton(onClick = { onReviseTask(task.id, "Retry requested from CEO Command Center") }, modifier = Modifier.heightIn(min = 48.dp)) {
                                                            Text("Request Revision")
                                                        }
                                                    }
                                                    TextButton(onClick = { onCancelTask(task.id) }, modifier = Modifier.heightIn(min = 48.dp)) {
                                                        Text("Cancel Task", color = ext.crimson)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            // Plan Controls
                            if (latestPlan.status in listOf("PROPOSED", "APPROVED")) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = { onExecutePlan(latestPlan.id) },
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("ceo_execute_plan_btn")
                                    ) {
                                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Execute Plan")
                                    }
                                    OutlinedButton(
                                        onClick = { onCancelPlan(latestPlan.id) },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("ceo_cancel_plan_btn")
                                    ) {
                                        Text("Cancel")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Section 5: Verified Deliverables
            if (verifiedDeliverables.isNotEmpty()) {
                item(key = "sec_deliverables") {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth().testTag("ceo_deliverables_section")
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Verified Deliverables", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            verifiedDeliverables.take(4).forEach { dl ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("${dl.title} (v${dl.currentVersion})", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${dl.format} • ${dl.executionOrigin} • ${dl.sizeBytes} bytes", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    StatusBadge(
                                        label = dl.validationStatus,
                                        color = if (dl.validationStatus == "VALID") ext.emerald else if (dl.validationStatus == "INVALID") ext.crimson else ext.amber
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Section 1: CEO Conversation Messages
            item(key = "sec_conv_header") {
                Text(
                    "Conversation History",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            if (messages.isEmpty()) {
                item(key = "empty_msgs") {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Start an executive directive", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Ask your CEO to plan a market launch, audit budgets, create structured deliverables, or request a live status briefing. Ambiguous prompts will trigger clarifying questions before delegating work.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(messages, key = { it.id }) { msg ->
                    val isOwner = msg.senderId == CompanySeeder.OWNER_ID || msg.senderRole == "OWNER"
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = if (isOwner) Arrangement.End else Arrangement.Start
                    ) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (isOwner) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.widthIn(max = 320.dp)
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(msg.senderName, style = MaterialTheme.typography.labelSmall, color = if (isOwner) ext.gold else MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                                    if (msg.threadType != "CHAT") {
                                        StatusBadge(msg.threadType, ext.info)
                                    }
                                }
                                Text(msg.body, style = MaterialTheme.typography.bodySmall)
                                Text(formatTimeShort(msg.timestamp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }

        // Composer
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth().navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = { Text("Instruct your CEO or reply...") },
                    maxLines = 3,
                    modifier = Modifier.weight(1f).testTag("ceo_input_field")
                )
                FilledIconButton(
                    onClick = {
                        val text = draft.trim()
                        if (text.isNotEmpty() && !isSending) {
                            isSending = true
                            draft = ""
                            onSendMessage(text, activeConvId) { isSending = false }
                        }
                    },
                    enabled = draft.isNotBlank() && !isSending,
                    modifier = Modifier.size(48.dp).testTag("ceo_send_btn")
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send message to CEO")
                }
            }
        }
    }
}
