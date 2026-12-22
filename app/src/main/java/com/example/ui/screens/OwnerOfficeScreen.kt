package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.db.ApprovalEntity
import com.example.data.db.DepartmentEntity
import com.example.data.db.MeetingEntity
import com.example.ui.SardenaUiState
import com.example.ui.components.*
import com.example.ui.theme.SardenaTheme

@Composable
fun OwnerOfficeScreen(
    state: SardenaUiState,
    onSubmitDirective: (String) -> Unit,
    onDecideApproval: (ApprovalEntity, String, String) -> Unit,
    onExecuteApproved: (ApprovalEntity) -> Unit,
    onEmergencyStop: () -> Unit,
    onResumeOps: () -> Unit,
    onEndMeeting: (MeetingEntity, String) -> Unit,
    onLockSession: () -> Unit,
    onRefreshSummary: () -> Unit = {},
    onAdvanceDiscussion: (String) -> Unit = {},
    onDissolveTeam: (String) -> Unit = {},
    onUpdateCollaborationLimits: (Int, Int, Float) -> Unit = { _, _, _ -> },
    onToggleDepartmentPause: (DepartmentEntity) -> Unit = {},
    onOpenMessages: () -> Unit = {},
    onCreateWorkflowFromTemplate: (String, String) -> Unit = { _, _ -> },
    onRunWorkflow: (String) -> Unit = {},
    onPauseWorkflow: (String) -> Unit = {},
    onResumeWorkflow: (String) -> Unit = {},
    onCancelWorkflow: (String) -> Unit = {},
    onRetryWorkflow: (String) -> Unit = {},
    onApproveLearning: (String, Boolean) -> Unit = { _, _ -> },
    onRefreshOperationsMetrics: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val ext = SardenaTheme.extended
    var directive by remember { mutableStateOf("") }
    val pendingApprovals = state.approvals.filter { it.status == "PENDING" }
    val approvedAwaitingExec = state.approvals.filter { it.status == "APPROVED" && it.executionStatus in listOf("APPROVED_PENDING_EXECUTION", "DRAFT_ONLY") }
    val activeMeetings = state.meetings.filter { it.status == "ACTIVE" }
    val isPaused = state.company?.isPaused == true
    val queuedCount = state.tasks.count { it.status in listOf("QUEUED", "WAITING_FOR_DEPENDENCY") }
    val inProgressCount = state.tasks.count { it.status == "IN_PROGRESS" }
    val completedCount = state.tasks.count { it.status == "COMPLETED" }
    val failedCount = state.tasks.count { it.status == "FAILED" }
    val ceo = state.employees.firstOrNull { it.id == "emp-ceo" }

    LazyColumn(
        modifier = modifier.fillMaxSize().testTag("owner_office_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Owner Suite Hero
        item {
            Box(modifier = Modifier.fillMaxWidth().height(152.dp).clip(MaterialTheme.shapes.large)) {
                Image(
                    painter = painterResource(R.drawable.img_owner_suite),
                    contentDescription = "Owner Command Suite",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
                Box(
                    modifier = Modifier.fillMaxSize().background(
                        Brush.verticalGradient(listOf(Color(0x2209080E), Color(0xDD09080E)))
                    )
                )
                Column(modifier = Modifier.align(Alignment.BottomStart).padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatusBadge(if (isPaused) "EMERGENCY STOP" else "ULTIMATE AUTHORITY", if (isPaused) ext.crimson else ext.gold)
                        StatusBadge("CONCURRENCY ${state.activeJobCount}/${state.company?.maxConcurrency ?: 2}", ext.emerald)
                    }
                    Text("Owner Command Center", style = MaterialTheme.typography.headlineMedium, color = Color.White)
                    Text("CEO: ${ceo?.name ?: "Unassigned"} • ${ceo?.currentActivity ?: "Ready"}", style = MaterialTheme.typography.bodySmall, color = Color(0xFFD9D3EB), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        // Execution Pipeline Telemetry Grid
        item {
            val blockedCount = state.tasks.count { it.status == "BLOCKED" }
            val reviewCount = state.tasks.count { it.status == "REVIEW" }
            val activeDiscCount = state.discussions.count { it.status in listOf("OPEN", "IN_PROGRESS") }
            val activeTeamCount = state.teams.count { it.status == "ACTIVE" }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricCard("Running", inProgressCount.toString(), "$queuedCount queued", Icons.Filled.Bolt, MaterialTheme.colorScheme.primary, Modifier.weight(1f))
                    MetricCard("Completed", completedCount.toString(), "$failedCount failed", Icons.Filled.TaskAlt, if (failedCount > 0) ext.crimson else ext.emerald, Modifier.weight(1f))
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricCard("Blocked", blockedCount.toString(), "$reviewCount in review", Icons.Filled.WarningAmber, if (blockedCount > 0) ext.amber else ext.emerald, Modifier.weight(1f))
                    MetricCard("Discussions", activeDiscCount.toString(), "$activeTeamCount active team(s)", Icons.Filled.Forum, ext.gold, Modifier.weight(1f))
                }
            }
        }

        // M9 Operational Intelligence Panel
        item {
            val summary = state.operationalSummary
            Surface(
                modifier = Modifier.fillMaxWidth().testTag("m9_operational_panel"),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Operational Intelligence", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Real Room metrics • zero fabricated activity",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        OutlinedButton(
                            onClick = onRefreshSummary,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("owner_refresh_intelligence_button")
                        ) { Text("Audit Now") }
                    }
                    if (summary != null) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StatusBadge("LOCAL LLM: ${summary.aiOrigins.realLocalLlmCount}", MaterialTheme.colorScheme.primary)
                            StatusBadge("REMOTE: ${summary.aiOrigins.remoteLlmCount}", ext.emerald)
                            StatusBadge("OFFLINE: ${summary.aiOrigins.deterministicOfflineCount}", ext.gold)
                        }
                        if (summary.warnings.isNotEmpty()) {
                            summary.warnings.take(4).forEach { w ->
                                Text("• $w", style = MaterialTheme.typography.bodySmall, color = ext.amber)
                            }
                        } else {
                            Text("No active operational warnings detected.", style = MaterialTheme.typography.bodySmall, color = ext.emerald)
                        }
                        if (summary.resourceConflicts.isNotEmpty()) {
                            summary.resourceConflicts.take(3).forEach { c ->
                                Text("Conflict: $c", style = MaterialTheme.typography.labelSmall, color = ext.crimson)
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        state.departments.take(6).forEach { dept ->
                            val report = summary.departmentReports.firstOrNull { it.departmentId == dept.id }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("${dept.name} (${report?.activeEmployees ?: 0} active)", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                                    Text(
                                        "Mgr: ${report?.managerName ?: "Unassigned"} • ${report?.activeTasks ?: 0} open / ${report?.blockedTasks ?: 0} blocked",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                TextButton(
                                    onClick = { onToggleDepartmentPause(dept) },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Text(if (dept.isPaused) "Resume" else "Pause", color = if (dept.isPaused) ext.emerald else ext.amber)
                                }
                            }
                        }
                    } else {
                        Text(
                            "Tap Audit Now to generate a live department, workload, conflict, and AI-origin snapshot.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Provider Health Strip
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("AI Provider Health", style = MaterialTheme.typography.titleMedium)
                    state.providers.filter { it.isEnabled || it.providerType == "LOCAL_ENGINE" }.forEach { prov ->
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(prov.name, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                                if (prov.lastError.isNotBlank()) {
                                    Text(prov.lastError, style = MaterialTheme.typography.labelSmall, color = ext.crimson, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            StatusBadgeForState(if (prov.providerType == "LOCAL_ENGINE") "HEALTHY" else prov.healthStatus)
                        }
                    }
                }
            }
        }

        // CEO Directive Composer
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = ext.gold)
                        Text("Issue Directive to CEO", style = MaterialTheme.typography.titleLarge)
                    }
                    Text(
                        "CEO selects only relevant departments/specialists, creates dependencies, tracks exact output origin (LLM vs deterministic offline), and escalates sensitive actions for approval.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = directive,
                        onValueChange = { directive = it },
                        placeholder = { Text("Describe the objective or business opportunity...") },
                        modifier = Modifier.fillMaxWidth().testTag("owner_directive_input"),
                        minLines = 3
                    )
                    AssistChip(
                        onClick = { directive = "Research a business opportunity in Hurghada and prepare a complete investment proposal." },
                        label = { Text("Try: Hurghada investment proposal") },
                        leadingIcon = { Icon(Icons.Filled.Lightbulb, contentDescription = null, modifier = Modifier.size(16.dp)) }
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = {
                                if (directive.isNotBlank()) {
                                    onSubmitDirective(directive)
                                    directive = ""
                                }
                            },
                            enabled = !isPaused && directive.isNotBlank(),
                            modifier = Modifier.weight(1f).height(48.dp).testTag("owner_dispatch_button"),
                            shape = MaterialTheme.shapes.small
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Mobilize Workforce")
                        }
                        if (isPaused) {
                            Button(
                                onClick = onResumeOps,
                                colors = ButtonDefaults.buttonColors(containerColor = ext.emerald, contentColor = Color(0xFF042018)),
                                modifier = Modifier.height(48.dp).testTag("owner_resume_button"),
                                shape = MaterialTheme.shapes.small
                            ) { Text("Resume") }
                        } else {
                            OutlinedButton(
                                onClick = onEmergencyStop,
                                border = BorderStroke(1.dp, ext.crimson),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = ext.crimson),
                                modifier = Modifier.height(48.dp).testTag("owner_emergency_stop_button"),
                                shape = MaterialTheme.shapes.small
                            ) { Icon(Icons.Filled.StopCircle, contentDescription = null, modifier = Modifier.size(18.dp)) }
                        }
                    }
                }
            }
        }

        // Pending Approvals (strictly permission-only, NEVER auto-completes task!)
        item { Text("Pending Approvals (${pendingApprovals.size})", style = MaterialTheme.typography.titleLarge) }
        if (pendingApprovals.isEmpty()) {
            item {
                EmptyStatePanel(
                    title = "Approval Queue Clear",
                    description = "Approving grants permission bound to an exact SHA-256 payload hash. External actions remain DRAFT_ONLY until an authorized handler executes them.",
                    icon = Icons.Filled.VerifiedUser
                )
            }
        } else {
            items(pendingApprovals, key = { it.id }) { appr ->
                var note by remember { mutableStateOf("") }
                Surface(
                    modifier = Modifier.fillMaxWidth().testTag("approval_card_${appr.id}"),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, ext.amber.copy(alpha = 0.55f))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(appr.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                            StatusBadgeForState(appr.riskLevel)
                        }
                        Text(appr.justification, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Action: ${appr.actionType} • v${appr.requestVersion} • SHA-256: ${appr.actionPayloadHash.take(14)}...", style = MaterialTheme.typography.labelSmall, color = ext.gold)
                        OutlinedTextField(value = note, onValueChange = { note = it }, placeholder = { Text("Owner decision note") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button(
                                onClick = { onDecideApproval(appr, "APPROVED", note.ifBlank { "Approved (permission only)" }) },
                                colors = ButtonDefaults.buttonColors(containerColor = ext.emerald, contentColor = Color(0xFF042018)),
                                modifier = Modifier.weight(1f).testTag("approve_btn_${appr.id}")
                            ) { Text("Approve") }
                            OutlinedButton(
                                onClick = { onDecideApproval(appr, "CHANGES_REQUESTED", note.ifBlank { "Revise draft" }) },
                                modifier = Modifier.weight(1f)
                            ) { Text("Revise") }
                            OutlinedButton(
                                onClick = { onDecideApproval(appr, "REJECTED", note.ifBlank { "Rejected by Owner" }) },
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = ext.crimson),
                                border = BorderStroke(1.dp, ext.crimson.copy(alpha = 0.6f))
                            ) { Text("Reject") }
                        }
                    }
                }
            }
        }

        // Approved Actions Awaiting Authorized Execution / Draft-Only
        if (approvedAwaitingExec.isNotEmpty()) {
            item { Text("Approved — Pending Execution (${approvedAwaitingExec.size})", style = MaterialTheme.typography.titleLarge) }
            items(approvedAwaitingExec, key = { it.id }) { appr ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(appr.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            StatusBadgeForState(appr.executionStatus)
                        }
                        Text("Hash: ${appr.actionPayloadHash.take(14)}... • v${appr.requestVersion}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { onExecuteApproved(appr) }, modifier = Modifier.weight(1f)) {
                                Text("Run Authorized Handler")
                            }
                            OutlinedButton(
                                onClick = { onDecideApproval(appr, "REVOKED", "Revoked prior to execution") },
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = ext.crimson)
                            ) { Text("Revoke") }
                        }
                    }
                }
            }
        }

        // Recent Execution History (LLM vs Deterministic Offline!)
        if (state.recentExecutions.isNotEmpty()) {
            item { Text("Recent Execution History", style = MaterialTheme.typography.titleLarge) }
            items(state.recentExecutions.take(8), key = { it.id }) { ex ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Attempt #${ex.attemptNumber} • ${ex.modelId}", style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            ExecutionOriginBadge(ex.executionOrigin, ex.fallbackUsed)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            StatusBadgeForState(ex.status)
                            Text("${ex.durationMs}ms • ${formatTimeShort(ex.startedAt)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (ex.fallbackReason.isNotBlank()) {
                            Text("Fallback: ${ex.fallbackReason}", style = MaterialTheme.typography.labelSmall, color = ext.amber)
                        }
                    }
                }
            }
        }

        if (activeMeetings.isNotEmpty()) {
            item { Text("Active Meetings", style = MaterialTheme.typography.titleLarge) }
            items(activeMeetings, key = { it.id }) { mtg ->
                var meetingSummary by remember(mtg.id) { mutableStateOf(mtg.summary) }
                Surface(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(mtg.title, style = MaterialTheme.typography.titleMedium)
                        Text("Zone: ${mtg.roomZone}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedTextField(
                            value = meetingSummary,
                            onValueChange = { meetingSummary = it.take(8_000) },
                            label = { Text("Meeting summary (optional)") },
                            minLines = 2,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedButton(onClick = { onEndMeeting(mtg, meetingSummary) }, modifier = Modifier.align(Alignment.End)) { Text("End & post summary") }
                    }
                }
            }
        }

        // M9 Active Multi-Agent Discussions
        if (state.discussions.isNotEmpty()) {
            item { Text("Multi-Agent Discussions (${state.discussions.size})", style = MaterialTheme.typography.titleLarge) }
            items(state.discussions.take(6), key = { it.id }) { disc ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(disc.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            StatusBadgeForState(disc.status)
                        }
                        Text(
                            "Round ${disc.currentRound}/${disc.maxRounds} • Tokens ${disc.tokensUsed}/${disc.maxTokenBudget}",
                            style = MaterialTheme.typography.labelSmall,
                            color = ext.gold
                        )
                        if (disc.consensusSummary.isNotBlank()) {
                            Text(disc.consensusSummary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (disc.status in listOf("OPEN", "IN_PROGRESS")) {
                                Button(onClick = { onAdvanceDiscussion(disc.id) }, modifier = Modifier.heightIn(min = 48.dp)) {
                                    Text("Run Next Round")
                                }
                            }
                            OutlinedButton(onClick = onOpenMessages, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text("Open Thread")
                            }
                        }
                    }
                }
            }
        }

        // M9 Active Temporary & Cross-Department Teams
        val activeTeams = state.teams.filter { it.status == "ACTIVE" }
        if (activeTeams.isNotEmpty()) {
            item { Text("Active Collaboration Teams (${activeTeams.size})", style = MaterialTheme.typography.titleLarge) }
            items(activeTeams.take(4), key = { it.id }) { team ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(team.name, style = MaterialTheme.typography.titleSmall)
                            Text(team.purpose, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        TextButton(onClick = { onDissolveTeam(team.id) }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text("Dissolve", color = ext.crimson)
                        }
                    }
                }
            }
        }

        // M9 Collaboration Limits Control
        item {
            val limits = state.collaborationLimits
            var maxRounds by remember(limits?.maxDiscussionRounds) { mutableStateOf((limits?.maxDiscussionRounds ?: 3).toString()) }
            var maxTokens by remember(limits?.maxDiscussionTokens) { mutableStateOf((limits?.maxDiscussionTokens ?: 4000).toString()) }
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Collaboration Guardrails", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = maxRounds,
                            onValueChange = { maxRounds = it.filter(Char::isDigit).take(1) },
                            label = { Text("Max Rounds") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = maxTokens,
                            onValueChange = { maxTokens = it.filter(Char::isDigit).take(5) },
                            label = { Text("Token Budget") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Button(
                        onClick = {
                            onUpdateCollaborationLimits(
                                maxRounds.toIntOrNull() ?: 3,
                                maxTokens.toIntOrNull() ?: 4000,
                                limits?.consensusThreshold ?: 0.67f
                            )
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("owner_save_limits_button")
                    ) { Text("Save Collaboration Limits") }
                }
            }
        }

        // M10 Autonomous Operations Center
        operationsCenterSection(
            state = state,
            onCreateFromTemplate = onCreateWorkflowFromTemplate,
            onRunWorkflow = onRunWorkflow,
            onPauseWorkflow = onPauseWorkflow,
            onResumeWorkflow = onResumeWorkflow,
            onCancelWorkflow = onCancelWorkflow,
            onRetryWorkflow = onRetryWorkflow,
            onApproveLearning = onApproveLearning,
            onRefreshMetrics = onRefreshOperationsMetrics
        )

        item {
            OutlinedButton(onClick = onLockSession, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Lock Owner Session")
            }
        }
    }
}
