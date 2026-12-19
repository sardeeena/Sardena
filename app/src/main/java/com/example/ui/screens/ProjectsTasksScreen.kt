package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.example.data.db.DepartmentEntity
import com.example.data.db.EmployeeEntity
import com.example.data.db.ProjectEntity
import com.example.data.db.TaskEntity
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.StatusBadge
import com.example.ui.components.StatusBadgeForState
import com.example.ui.components.formatCurrency
import com.example.ui.theme.SardenaTheme

@Composable
fun ProjectsTasksScreen(
    projects: List<ProjectEntity>,
    tasks: List<TaskEntity>,
    departments: List<DepartmentEntity>,
    employees: List<EmployeeEntity>,
    initialShowTasks: Boolean = false,
    onCreateProject: (title: String, objective: String, leadDeptId: String, priority: String, budget: Double) -> Unit,
    onCreateTask: (title: String, description: String, projectId: String?, deptId: String, assigneeId: String, priority: String, requiresApproval: Boolean) -> Unit,
    onRunTaskNow: (taskId: String) -> Unit,
    onMoveTaskStatus: (TaskEntity, String) -> Unit,
    modifier: Modifier = Modifier
) {
    var tab by remember { mutableIntStateOf(if (initialShowTasks) 1 else 0) } // 0 = Projects, 1 = Tasks List, 2 = Kanban
    var showCreateProject by remember { mutableStateOf(false) }
    var showCreateTask by remember { mutableStateOf(false) }

    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Projects (${projects.size})") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Tasks (${tasks.size})") })
                Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text("Kanban") })
            }

            when (tab) {
                0 -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (projects.isEmpty()) {
                            item {
                                EmptyStatePanel(
                                    title = "No Projects Yet",
                                    description = "Tap + to create a project or issue a directive to your CEO from Owner Office.",
                                    icon = Icons.Filled.FolderOpen
                                )
                            }
                        } else {
                            items(projects, key = { it.id }) { proj ->
                                val dept = departments.firstOrNull { it.id == proj.leadDepartmentId }
                                val taskCount = tasks.count { it.projectId == proj.id }
                                val doneCount = tasks.count { it.projectId == proj.id && it.status == "DONE" }
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                ) {
                                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                            Text(proj.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            StatusBadgeForState(proj.status)
                                        }
                                        Text(proj.objective, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3)
                                        LinearProgressIndicator(
                                            progress = { proj.progressPercent / 100f },
                                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp))
                                        )
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text("${dept?.name ?: "Operations"} • $doneCount/$taskCount tasks", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Text("${proj.progressPercent}% • ${formatCurrency(proj.budgetAllocated)}", style = MaterialTheme.typography.labelSmall, color = SardenaTheme.extended.gold)
                                        }
                                        if (proj.milestonesCsv.isNotBlank()) {
                                            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                proj.milestonesCsv.split(",").forEach { ms ->
                                                    StatusBadge(ms.trim(), MaterialTheme.colorScheme.primary)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        item { Spacer(Modifier.height(72.dp)) }
                    }
                }
                1 -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (tasks.isEmpty()) {
                            item {
                                EmptyStatePanel(
                                    title = "Task Queue Empty",
                                    description = "Create a task directly or send a CEO directive to auto-decompose work across departments.",
                                    icon = Icons.Filled.Checklist
                                )
                            }
                        } else {
                            items(tasks, key = { it.id }) { task ->
                                val assignee = employees.firstOrNull { it.id == task.assigneeId }
                                val dept = departments.firstOrNull { it.id == task.departmentId }
                                TaskRowCard(task, assignee?.name ?: "Unassigned", dept?.code ?: "DEPT", onRunTaskNow, onMoveTaskStatus)
                            }
                        }
                        item { Spacer(Modifier.height(72.dp)) }
                    }
                }
                else -> {
                    val columns = listOf("TODO", "IN_PROGRESS", "NEEDS_APPROVAL", "DONE", "FAILED")
                    Row(
                        modifier = Modifier.fillMaxSize().horizontalScroll(rememberScrollState()).padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        columns.forEach { col ->
                            val colTasks = tasks.filter { it.status == col }
                            Surface(
                                modifier = Modifier.width(260.dp).fillMaxHeight(),
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Text(col.replace("_", " "), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                        StatusBadge(colTasks.size.toString(), MaterialTheme.colorScheme.primary)
                                    }
                                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        items(colTasks, key = { it.id }) { task ->
                                            val emp = employees.firstOrNull { it.id == task.assigneeId }
                                            Surface(
                                                shape = MaterialTheme.shapes.small,
                                                color = MaterialTheme.colorScheme.surfaceContainer,
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                            ) {
                                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                    Text(task.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                                    Text(emp?.name ?: "Unassigned", style = MaterialTheme.typography.labelSmall, color = SardenaTheme.extended.gold)
                                                    if (task.status == "TODO" || task.status == "FAILED") {
                                                        TextButton(onClick = { onRunTaskNow(task.id) }) { Text("Run Now") }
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
        }

        FloatingActionButton(
            onClick = { if (tab == 0) showCreateProject = true else showCreateTask = true },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp).testTag("projects_tasks_fab"),
            containerColor = MaterialTheme.colorScheme.primary
        ) {
            Icon(Icons.Filled.Add, contentDescription = if (tab == 0) "Create project" else "Create task")
        }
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
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("LOW", "MEDIUM", "HIGH", "CRITICAL").forEach { p -> FilterChip(selected = priority == p, onClick = { priority = p }, label = { Text(p) }) }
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
        var priority by remember { mutableStateOf("MEDIUM") }
        var reqApproval by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showCreateTask = false },
            title = { Text("Assign New Task") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Task Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = desc, onValueChange = { desc = it }, label = { Text("Instructions & Acceptance Criteria") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        employees.filter { it.seniority != "OWNER" }.take(12).forEach { e ->
                            FilterChip(selected = assigneeId == e.id, onClick = { assigneeId = e.id; deptId = e.departmentId }, label = { Text(e.avatarInitials + " " + e.name.split(" ").first()) })
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Checkbox(checked = reqApproval, onCheckedChange = { reqApproval = it })
                        Text("Require Owner approval before DONE", style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (title.isNotBlank()) {
                        onCreateTask(title, desc.ifBlank { title }, projects.firstOrNull()?.id, deptId, assigneeId, priority, reqApproval)
                        showCreateTask = false
                    }
                }) { Text("Assign") }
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
    onRunTaskNow: (String) -> Unit,
    onMoveTaskStatus: (TaskEntity, String) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(task.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                StatusBadgeForState(task.status)
            }
            Text(
                "$deptCode • $assigneeName • ${task.priority}",
                style = MaterialTheme.typography.labelSmall,
                color = SardenaTheme.extended.gold
            )
            if (task.resultSummary.isNotBlank()) {
                Text(task.resultSummary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (task.status in listOf("TODO", "FAILED", "WAITING")) {
                    Button(onClick = { onRunTaskNow(task.id) }) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Execute")
                    }
                }
                if (task.status != "DONE" && !task.requiresApproval) {
                    OutlinedButton(onClick = { onMoveTaskStatus(task, "DONE") }) {
                        Text("Mark Done")
                    }
                }
            }
        }
    }
}
