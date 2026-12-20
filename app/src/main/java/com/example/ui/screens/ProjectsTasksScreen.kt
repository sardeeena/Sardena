package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.db.*
import com.example.ui.components.*
import com.example.ui.theme.SardenaTheme
import kotlinx.coroutines.flow.Flow

@Composable
fun ProjectsTasksScreen(
    projects: List<ProjectEntity>,
    tasks: List<TaskEntity>,
    dependencies: List<TaskDependencyEntity>,
    approvals: List<ApprovalEntity>,
    departments: List<DepartmentEntity>,
    employees: List<EmployeeEntity>,
    initialShowTasks: Boolean = false,
    observeExecutions: (String) -> Flow<List<TaskExecutionEntity>>,
    onCreateProject: (title: String, objective: String, leadDeptId: String, priority: String, budget: Double) -> Unit,
    onCreateTask: (title: String, description: String, projectId: String?, deptId: String, assigneeId: String, priority: String, requiresApproval: Boolean) -> Unit,
    onRunTaskNow: (taskId: String) -> Unit,
    onRetryTask: (taskId: String) -> Unit,
    onCancelTask: (taskId: String) -> Unit,
    onMoveTaskStatus: (TaskEntity, String) -> Unit,
    onOpenProjectChannel: (ProjectEntity) -> Unit = {},
    onOpenTaskDiscussion: (TaskEntity) -> Unit = {},
    modifier: Modifier = Modifier
) {
    var tab by remember { mutableIntStateOf(if (initialShowTasks) 1 else 0) }
    var showCreateProject by remember { mutableStateOf(false) }
    var showCreateTask by remember { mutableStateOf(false) }
    var inspectingTask by remember { mutableStateOf<TaskEntity?>(null) }

    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Projects (${projects.size})") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Tasks (${tasks.size})") })
                Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text("Kanban") })
            }

            when (tab) {
                0 -> {
                    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (projects.isEmpty()) {
                            item {
                                EmptyStatePanel("No Projects Yet", "Tap + to create a project or issue a directive to your CEO from Owner Office.", Icons.Filled.FolderOpen)
                            }
                        } else {
                            items(projects, key = { it.id }) { proj ->
                                val dept = departments.firstOrNull { it.id == proj.leadDepartmentId }
                                val projTasks = tasks.filter { it.projectId == proj.id }
                                val doneCount = projTasks.count { it.status == "COMPLETED" }
                                Surface(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                            Text(proj.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            StatusBadgeForState(proj.status)
                                        }
                                        Text(proj.objective, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3)
                                        TextButton(onClick = { onOpenProjectChannel(proj) }) { Text("Open project channel") }
                                        LinearProgressIndicator(progress = { proj.progressPercent / 100f }, modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)))
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text("${dept?.name ?: "Operations"} • $doneCount/${projTasks.size} completed", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Text("${proj.progressPercent}% • ${formatCurrency(proj.budgetAllocated)}", style = MaterialTheme.typography.labelSmall, color = SardenaTheme.extended.gold)
                                        }
                                    }
                                }
                            }
                        }
                        item { Spacer(Modifier.height(72.dp)) }
                    }
                }
                1 -> {
                    LazyColumn(modifier = Modifier.fillMaxSize().testTag("tasks_list"), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (tasks.isEmpty()) {
                            item { EmptyStatePanel("Task Queue Empty", "Create a task directly or send a CEO directive to auto-decompose work.", Icons.Filled.Checklist) }
                        } else {
                            items(tasks, key = { it.id }) { task ->
                                val assignee = employees.firstOrNull { it.id == task.assigneeId }
                                val dept = departments.firstOrNull { it.id == task.departmentId }
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    TaskRowCard(task, assignee?.name ?: "Unassigned", dept?.code ?: "DEPT", { inspectingTask = task }, onRunTaskNow, onRetryTask, onCancelTask)
                                    TextButton(onClick = { onOpenTaskDiscussion(task) }) { Text("Open task discussion") }
                                }
                            }
                        }
                        item { Spacer(Modifier.height(72.dp)) }
                    }
                }
                else -> {
                    val columns = listOf("QUEUED", "WAITING_FOR_DEPENDENCY", "IN_PROGRESS", "WAITING_FOR_APPROVAL", "APPROVED_PENDING_EXECUTION", "COMPLETED", "FAILED", "PAUSED")
                    Row(modifier = Modifier.fillMaxSize().horizontalScroll(rememberScrollState()).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        columns.forEach { col ->
                            val colTasks = tasks.filter { it.status == col }
                            Surface(modifier = Modifier.width(248.dp).fillMaxHeight(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Text(col.replace("_", " "), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                        StatusBadge(colTasks.size.toString(), MaterialTheme.colorScheme.primary)
                                    }
                                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        items(colTasks, key = { it.id }) { task ->
                                            val emp = employees.firstOrNull { it.id == task.assigneeId }
                                            Surface(
                                                modifier = Modifier.fillMaxWidth().clickable { inspectingTask = task },
                                                shape = MaterialTheme.shapes.small,
                                                color = MaterialTheme.colorScheme.surfaceContainer,
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                            ) {
                                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                    Text(task.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                                    ExecutionOriginBadge(task.executionOrigin, task.fallbackUsed)
                                                    Text(emp?.name ?: "Unassigned", style = MaterialTheme.typography.labelSmall, color = SardenaTheme.extended.gold)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = { if (tab == 0) showCreateProject = true else showCreateTask = true },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp).testTag("projects_tasks_fab"),
            containerColor = MaterialTheme.colorScheme.primary
        ) {
            Icon(Icons.Filled.Add, contentDescription = if (tab == 0) "Create project" else "Create task")
        }
    }

    // Rich M2 Task Inspection Dialog
    inspectingTask?.let { task ->
        val executions by observeExecutions(task.id).collectAsStateWithLifecycle(initialValue = emptyList())
        val assignee = employees.firstOrNull { it.id == task.assigneeId }
        val manager = employees.firstOrNull { it.id == assignee?.managerId }
        val dept = departments.firstOrNull { it.id == task.departmentId }
        val taskDeps = dependencies.filter { it.taskId == task.id }.mapNotNull { dep -> tasks.firstOrNull { it.id == dep.dependsOnTaskId } }
        val taskApprovals = approvals.filter { it.relatedTaskId == task.id }

        AlertDialog(
            onDismissRequest = { inspectingTask = null },
            title = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(task.title, style = MaterialTheme.typography.titleLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StatusBadgeForState(task.status)
                        ExecutionOriginBadge(task.executionOrigin, task.fallbackUsed)
                    }
                }
            },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Assignee: ${assignee?.name ?: "Unassigned"} (${assignee?.jobTitle ?: ""})", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                    Text("Department: ${dept?.name ?: task.departmentId} • Manager: ${manager?.name ?: "Owner"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Version: v${task.outputVersion} • Attempts: ${task.executionCount} • Retries: ${task.retryCount}/${task.maxRetries}", style = MaterialTheme.typography.labelSmall, color = SardenaTheme.extended.gold)
                    task.idempotencyKey?.let { Text("Idempotency Key: ${it.take(28)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    if (task.startedAt != null) Text("Started: ${formatTimeShort(task.startedAt)}", style = MaterialTheme.typography.labelSmall)
                    if (task.completedAt != null) Text("Completed: ${formatTimeShort(task.completedAt)}", style = MaterialTheme.typography.labelSmall)
                    if (task.fallbackUsed) {
                        Surface(color = SardenaTheme.extended.amberContainer, shape = MaterialTheme.shapes.small) {
                            Text("Fallback recorded: ${task.fallbackReason}", style = MaterialTheme.typography.bodySmall, color = SardenaTheme.extended.amber, modifier = Modifier.padding(8.dp))
                        }
                    }
                    if (task.lastError.isNotBlank()) {
                        Surface(color = SardenaTheme.extended.crimsonContainer, shape = MaterialTheme.shapes.small) {
                            Text("Last Error: ${task.lastError}", style = MaterialTheme.typography.bodySmall, color = SardenaTheme.extended.crimson, modifier = Modifier.padding(8.dp))
                        }
                    }
                    HorizontalDivider()
                    Text("Result Summary", style = MaterialTheme.typography.labelMedium)
                    Text(task.resultSummary.ifBlank { "No output generated yet." }, style = MaterialTheme.typography.bodySmall)
                    if (taskDeps.isNotEmpty()) {
                        HorizontalDivider()
                        Text("Dependencies (${taskDeps.size})", style = MaterialTheme.typography.labelMedium)
                        taskDeps.forEach { d -> Text("• ${d.title} [${d.status}]", style = MaterialTheme.typography.bodySmall) }
                    }
                    if (taskApprovals.isNotEmpty()) {
                        HorizontalDivider()
                        Text("Approval History (${taskApprovals.size})", style = MaterialTheme.typography.labelMedium)
                        taskApprovals.forEach { a ->
                            Text("• ${a.actionType} v${a.requestVersion}: ${a.status} / ${a.executionStatus}", style = MaterialTheme.typography.bodySmall, color = SardenaTheme.extended.gold)
                        }
                    }
                    if (executions.isNotEmpty()) {
                        HorizontalDivider()
                        Text("Execution History (${executions.size})", style = MaterialTheme.typography.labelMedium)
                        executions.take(4).forEach { ex ->
                            Text("• #${ex.attemptNumber} ${ex.status} [${ex.executionOrigin}] ${ex.durationMs}ms ${if (ex.fallbackUsed) "(FALLBACK)" else ""}", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            },
            confirmButton = {
                if (task.status == "QUEUED") {
                    Button(onClick = { onRunTaskNow(task.id); inspectingTask = null }) { Text("Run Now") }
                } else if (task.status in listOf("FAILED", "PAUSED")) {
                    Button(onClick = { onRetryTask(task.id); inspectingTask = null }) { Text("Retry") }
                } else {
                    TextButton(onClick = { inspectingTask = null }) { Text("Close") }
                }
            },
            dismissButton = {
                Row {
                    if (task.status !in listOf("COMPLETED", "CANCELLED")) {
                        TextButton(onClick = { onCancelTask(task.id); inspectingTask = null }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Cancel Task") }
                    }
                    TextButton(onClick = { inspectingTask = null }) { Text("Close") }
                }
            }
        )
    }

    if (showCreateProject && departments.isNotEmpty()) {
        var title by remember { mutableStateOf("") }
        var obj by remember { mutableStateOf("") }
        var deptId by remember { mutableStateOf(departments.first().id) }
        var priority by remember { mutableStateOf("MEDIUM") }
        var budget by remember { mutableStateOf("25000") }

        AlertDialog(
            onDismissRequest = { showCreateProject = false },
            title = { Text("New Project") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Project Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = obj, onValueChange = { obj = it }, label = { Text("Objective") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        departments.forEach { d -> FilterChip(selected = deptId == d.id, onClick = { deptId = d.id }, label = { Text(d.code) }) }
                    }
                    OutlinedTextField(value = budget, onValueChange = { budget = it }, label = { Text("Budget (USD)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (title.isNotBlank()) {
                        onCreateProject(title, obj.ifBlank { title }, deptId, priority, budget.toDoubleOrNull() ?: 0.0)
                        showCreateProject = false
                    }
                }) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showCreateProject = false }) { Text("Cancel") } }
        )
    }

    if (showCreateTask && departments.isNotEmpty() && employees.isNotEmpty()) {
        var title by remember { mutableStateOf("") }
        var desc by remember { mutableStateOf("") }
        var deptId by remember { mutableStateOf(departments.first().id) }
        var assigneeId by remember { mutableStateOf(employees.firstOrNull { it.seniority != "OWNER" }?.id ?: employees.first().id) }
        var reqApproval by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showCreateTask = false },
            title = { Text("Assign New Task") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Task Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = desc, onValueChange = { desc = it }, label = { Text("Instructions") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        employees.filter { it.seniority != "OWNER" }.take(12).forEach { e ->
                            FilterChip(selected = assigneeId == e.id, onClick = { assigneeId = e.id; deptId = e.departmentId }, label = { Text(e.avatarInitials) })
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = reqApproval, onCheckedChange = { reqApproval = it })
                        Text("Require Owner approval before execution", style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (title.isNotBlank()) {
                        onCreateTask(title, desc.ifBlank { title }, projects.firstOrNull()?.id, deptId, assigneeId, "MEDIUM", reqApproval)
                        showCreateTask = false
                    }
                }) { Text("Queue") }
            },
            dismissButton = { TextButton(onClick = { showCreateTask = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun TaskRowCard(
    task: TaskEntity,
    assigneeName: String,
    deptCode: String,
    onInspect: () -> Unit,
    onRunTaskNow: (String) -> Unit,
    onRetryTask: (String) -> Unit,
    onCancelTask: (String) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth().clickable { onInspect() }.testTag("task_card_${task.id}"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(task.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                StatusBadgeForState(task.status)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                ExecutionOriginBadge(task.executionOrigin, task.fallbackUsed)
                Text("$deptCode • $assigneeName", style = MaterialTheme.typography.labelSmall, color = SardenaTheme.extended.gold)
            }
            if (task.resultSummary.isNotBlank()) {
                Text(task.resultSummary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (task.status == "QUEUED") {
                    Button(onClick = { onRunTaskNow(task.id) }) { Text("Execute") }
                } else if (task.status in listOf("FAILED", "PAUSED")) {
                    Button(onClick = { onRetryTask(task.id) }) { Text("Retry") }
                }
                OutlinedButton(onClick = onInspect) { Text("Details") }
            }
        }
    }
}
