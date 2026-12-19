package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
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
import com.example.ui.SardenaUiState
import com.example.ui.components.*
import com.example.ui.theme.SardenaTheme

@Composable
fun CompanyHqScreen(
    state: SardenaUiState,
    onNavigate: (String) -> Unit,
    onEmergencyStop: () -> Unit,
    onResumeOps: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ext = SardenaTheme.extended
    val isPaused = state.company?.isPaused == true
    val pendingApprovals = state.approvals.filter { it.status == "PENDING" }
    val activeProjects = state.projects.filter { it.status in listOf("ACTIVE", "PLANNING", "REVIEW") }
    val doneTasks = state.tasks.count { it.status == "COMPLETED" }
    val inProgressTasks = state.tasks.count { it.status == "IN_PROGRESS" }
    val blockedTasks = state.tasks.count { it.status in listOf("WAITING_FOR_DEPENDENCY", "PAUSED") }
    val failedTasks = state.tasks.count { it.status == "FAILED" }
    val totalBudget = state.departments.sumOf { it.annualBudget }
    val ceo = state.employees.firstOrNull { it.id == "emp-ceo" } ?: state.employees.firstOrNull { it.seniority == "C_LEVEL" }
    val latestBriefing = state.recentMessages.firstOrNull { it.threadType == "BRIEFING" }
    val healthyExternalProviders = state.providers.count { it.providerType != "LOCAL_ENGINE" && it.healthStatus == "HEALTHY" }

    LazyColumn(
        modifier = modifier.fillMaxSize().testTag("hq_screen_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Executive Hero Banner
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(176.dp)
                    .clip(MaterialTheme.shapes.large)
                    .clickable { onNavigate("owner") }
            ) {
                Image(
                    painter = painterResource(R.drawable.img_hq_hero),
                    contentDescription = "Sardena OPS Executive Headquarters",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color(0x3309080E), Color(0xCC09080E), Color(0xF009080E))
                            )
                        )
                )
                Column(
                    modifier = Modifier.align(Alignment.BottomStart).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        StatusBadge(
                            label = if (isPaused) "PAUSED • STOP ACTIVE" else "LOCAL-FIRST • ONLINE",
                            color = if (isPaused) ext.crimson else ext.emerald
                        )
                        StatusBadge(
                            label = "${state.activeJobCount} ACTIVE",
                            color = ext.gold
                        )
                    }
                    Text(
                        text = state.company?.name ?: "Sardena OPS",
                        style = MaterialTheme.typography.headlineLarge,
                        color = Color.White
                    )
                    Text(
                        text = state.engineBanner,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFD9D3EB),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Global Emergency Stop / Resume Quick Action
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { onNavigate("ceo") },
                    modifier = Modifier.weight(1f).height(48.dp).testTag("hq_dispatch_ceo_btn"),
                    shape = MaterialTheme.shapes.small
                ) {
                    Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("CEO Command")
                }
                if (isPaused) {
                    Button(
                        onClick = onResumeOps,
                        colors = ButtonDefaults.buttonColors(containerColor = ext.emerald, contentColor = Color(0xFF062018)),
                        modifier = Modifier.height(48.dp).testTag("hq_resume_btn"),
                        shape = MaterialTheme.shapes.small
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Resume")
                    }
                } else {
                    OutlinedButton(
                        onClick = onEmergencyStop,
                        border = BorderStroke(1.dp, ext.crimson.copy(alpha = 0.7f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = ext.crimson),
                        modifier = Modifier.height(48.dp).testTag("hq_emergency_stop_btn"),
                        shape = MaterialTheme.shapes.small
                    ) {
                        Icon(Icons.Filled.StopCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Stop All")
                    }
                }
            }
        }

        // Executive KPI Grid (2x2)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricCard(
                        label = "Departments",
                        value = state.departments.size.toString(),
                        subtitle = "${state.departments.count { it.isPaused }} paused",
                        icon = Icons.Filled.AccountTree,
                        accent = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f)
                    )
                    MetricCard(
                        label = "AI Workforce",
                        value = state.employees.count { it.seniority != "OWNER" }.toString(),
                        subtitle = "No cap • scalable",
                        icon = Icons.Filled.Groups,
                        accent = ext.gold,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricCard(
                        label = "Tasks Verified",
                        value = "$doneTasks/${state.tasks.size}",
                        subtitle = if (failedTasks > 0) "$failedTasks failed" else "${state.deliverables.size} files saved",
                        icon = Icons.Filled.TaskAlt,
                        accent = if (failedTasks > 0) ext.crimson else ext.emerald,
                        modifier = Modifier.weight(1f)
                    )
                    MetricCard(
                        label = "Pending Approvals",
                        value = pendingApprovals.size.toString(),
                        subtitle = "$blockedTasks blocked • $inProgressTasks active",
                        icon = Icons.Filled.Gavel,
                        accent = if (pendingApprovals.isNotEmpty()) ext.amber else ext.info,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // M3 CEO Status, Concurrency & Provider Availability Card
        item {
            Surface(
                modifier = Modifier.fillMaxWidth().clickable { onNavigate("ceo") }.testTag("hq_ceo_status_card"),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            AvatarBadge(ceo?.avatarInitials ?: "CE", ceo?.avatarColorHex ?: "#C9A24B", size = 34.dp)
                            Column {
                                Text(ceo?.name ?: "Executive CEO", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                Text(ceo?.currentActivity ?: "Standing by", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        StatusBadge(
                            label = "POOL ${state.activeJobCount}/${state.effectiveConcurrencyLimit}",
                            color = ext.gold
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StatusBadge(
                            label = if (healthyExternalProviders > 0) "$healthyExternalProviders LLM READY" else "OFFLINE ENGINE",
                            color = if (healthyExternalProviders > 0) ext.emerald else ext.info
                        )
                        StatusBadge(
                            label = "MAX ${state.company?.maxConcurrency ?: 2}",
                            color = MaterialTheme.colorScheme.primary
                        )
                        if (blockedTasks > 0) {
                            StatusBadge("$blockedTasks BLOCKED", ext.amber)
                        }
                    }
                    if (latestBriefing != null) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Text("Latest CEO Briefing", style = MaterialTheme.typography.labelSmall, color = ext.gold)
                        Text(latestBriefing.body, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        // Pending Approvals Alert Banner
        if (pendingApprovals.isNotEmpty()) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth().clickable { onNavigate("owner") },
                    shape = MaterialTheme.shapes.medium,
                    color = ext.amberContainer,
                    border = BorderStroke(1.dp, ext.amber.copy(alpha = 0.5f))
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(Icons.Filled.Shield, contentDescription = null, tint = ext.amber)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${pendingApprovals.size} Sensitive Action(s) Awaiting Approval", style = MaterialTheme.typography.titleSmall, color = ext.amber)
                            Text(pendingApprovals.first().title, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = ext.amber)
                    }
                }
            }
        }

        // Active Projects
        item {
            SectionHeader(
                title = "Active Projects",
                subtitle = "Tracked across departments",
                actionLabel = "View All",
                onAction = { onNavigate("projects") }
            )
        }

        if (activeProjects.isEmpty()) {
            item {
                EmptyStatePanel(
                    title = "No Active Projects Yet",
                    description = "Send a directive to your CEO from Owner Office to create a project and mobilize departments automatically.",
                    icon = Icons.Filled.RocketLaunch
                )
            }
        } else {
            items(activeProjects.take(4), key = { it.id }) { proj ->
                Surface(
                    modifier = Modifier.fillMaxWidth().clickable { onNavigate("projects") },
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(proj.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            StatusBadgeForState(proj.status)
                        }
                        Text(proj.objective, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        LinearProgressIndicator(
                            progress = { proj.progressPercent / 100f },
                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${proj.progressPercent}% complete", style = MaterialTheme.typography.labelSmall, color = ext.gold)
                            Text("Budget ${formatCurrency(proj.budgetAllocated)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }

        // Departments Overview
        item {
            SectionHeader(
                title = "Departments",
                subtitle = "${state.departments.size} divisions configured",
                actionLabel = "Manage",
                onAction = { onNavigate("departments") }
            )
        }

        items(state.departments.take(5), key = { it.id }) { dept ->
            val staffCount = state.employees.count { it.departmentId == dept.id }
            val openTasks = state.tasks.count { it.departmentId == dept.id && it.status !in listOf("COMPLETED", "CANCELLED") }
            Surface(
                modifier = Modifier.fillMaxWidth().clickable { onNavigate("departments") },
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    AvatarBadge(dept.code, dept.accentHex, size = 40.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(dept.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text("$staffCount staff • $openTasks open task(s)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (dept.isPaused) StatusBadgeForState("PAUSED")
                    else Text(formatCurrency(dept.annualBudget), style = MaterialTheme.typography.labelMedium, color = ext.gold)
                }
            }
        }

        // Recent Deliverables with Validation Badges
        if (state.deliverables.isNotEmpty()) {
            item {
                SectionHeader(
                    title = "Recent Deliverables",
                    subtitle = "${state.deliverables.count { it.validationStatus == "VALID" }} validated",
                    actionLabel = "All Files",
                    onAction = { onNavigate("reports") }
                )
            }
            items(state.deliverables.take(3), key = { "deliv_${it.id}" }) { dl ->
                Surface(
                    modifier = Modifier.fillMaxWidth().clickable { onNavigate("reports") },
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Filled.Description, contentDescription = null, tint = ext.gold, modifier = Modifier.size(18.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${dl.title} (v${dl.currentVersion})", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${dl.format} • ${dl.executionOrigin}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        StatusBadge(
                            label = dl.validationStatus,
                            color = if (dl.validationStatus == "VALID") ext.emerald else if (dl.validationStatus == "INVALID") ext.crimson else ext.amber
                        )
                    }
                }
            }
        }

        // Recent Activity Feed
        item {
            SectionHeader(
                title = "Recent Activity",
                subtitle = "Live audit trail",
                actionLabel = "Messages",
                onAction = { onNavigate("messages") }
            )
        }

        items(state.auditLogs.take(5), key = { it.id }) { log ->
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        Icons.Filled.History,
                        contentDescription = null,
                        tint = if (log.severity == "CRITICAL") ext.crimson else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(log.action.replace("_", " "), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
                        Text(log.details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Text(formatTimeShort(log.timestamp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        item { Spacer(Modifier.height(12.dp)) }
    }
}
