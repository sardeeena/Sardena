package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.db.AiModelEntity
import com.example.data.db.DepartmentEntity
import com.example.data.db.EmployeeEntity
import com.example.ui.components.AvatarBadge
import com.example.ui.components.StatusBadge
import com.example.ui.components.StatusBadgeForState
import com.example.ui.theme.SardenaTheme

@Composable
fun EmployeesScreen(
    employees: List<EmployeeEntity>,
    departments: List<DepartmentEntity>,
    models: List<AiModelEntity>,
    onHireEmployee: (name: String, title: String, deptId: String, seniority: String, managerId: String?, skills: String, instructions: String, modelId: String, avatarHex: String) -> Unit,
    onCloneEmployee: (EmployeeEntity) -> Unit,
    onUpdateStatus: (EmployeeEntity, String) -> Unit,
    onDeleteEmployee: (EmployeeEntity) -> Unit,
    onAssignModel: (employeeId: String, modelId: String) -> Unit,
    onMessageEmployee: (EmployeeEntity) -> Unit,
    modifier: Modifier = Modifier,
    initialSelectedEmployeeId: String? = null,
    onConsumeInitialSelection: () -> Unit = {},
    onTransferEmployee: (EmployeeEntity, String) -> Unit = { _, _ -> },
    onChangeManager: (EmployeeEntity, String?) -> Unit = { _, _ -> }
) {
    var search by remember { mutableStateOf("") }
    var selectedDeptFilter by remember { mutableStateOf<String?>(null) }
    var showHireDialog by remember { mutableStateOf(false) }
    var selectedEmployee by remember { mutableStateOf<EmployeeEntity?>(null) }

    LaunchedEffect(initialSelectedEmployeeId, employees) {
        if (!initialSelectedEmployeeId.isNullOrBlank()) {
            employees.firstOrNull { it.id == initialSelectedEmployeeId }?.let { emp ->
                selectedEmployee = emp
                onConsumeInitialSelection()
            }
        }
    }

    val filtered = remember(employees, search, selectedDeptFilter) {
        employees.filter { emp ->
            val deptOk = selectedDeptFilter == null || emp.departmentId == selectedDeptFilter
            val qOk = search.isBlank() ||
                emp.name.contains(search, true) ||
                emp.jobTitle.contains(search, true) ||
                emp.skillsCsv.contains(search, true)
            deptOk && qOk
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().testTag("employees_list"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Workforce Directory (${employees.size})", style = MaterialTheme.typography.headlineMedium)
                    OutlinedTextField(
                        value = search,
                        onValueChange = { search = it },
                        placeholder = { Text("Search name, role, or skill...") },
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("employee_search_input")
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(selected = selectedDeptFilter == null, onClick = { selectedDeptFilter = null }, label = { Text("All") })
                        departments.forEach { d ->
                            FilterChip(
                                selected = selectedDeptFilter == d.id,
                                onClick = { selectedDeptFilter = d.id },
                                label = { Text(d.code) }
                            )
                        }
                    }
                }
            }

            items(filtered, key = { it.id }) { emp ->
                val dept = departments.firstOrNull { it.id == emp.departmentId }
                val manager = employees.firstOrNull { it.id == emp.managerId }
                val dotColor = when (emp.status) {
                    "ACTIVE" -> SardenaTheme.extended.emerald
                    "WORKING", "MEETING" -> MaterialTheme.colorScheme.primary
                    "NEEDS_APPROVAL" -> SardenaTheme.extended.amber
                    else -> SardenaTheme.extended.crimson
                }

                Surface(
                    modifier = Modifier.fillMaxWidth().clickable { selectedEmployee = emp },
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        AvatarBadge(emp.avatarInitials, emp.avatarColorHex, size = 46.dp, statusDotColor = dotColor)
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(emp.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (emp.seniority in listOf("OWNER", "C_LEVEL")) {
                                    StatusBadge(emp.seniority, SardenaTheme.extended.gold)
                                }
                            }
                            Text("${emp.jobTitle} • ${dept?.name ?: "Unassigned"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                manager?.let { "Reports to ${it.name} • Done ${emp.tasksCompleted}" } ?: "Top Authority",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = { onMessageEmployee(emp) }) {
                            Icon(Icons.Filled.ChatBubbleOutline, contentDescription = "Message ${emp.name}", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(72.dp)) }
        }

        FloatingActionButton(
            onClick = { showHireDialog = true },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp).testTag("hire_employee_fab"),
            containerColor = MaterialTheme.colorScheme.primary
        ) {
            Icon(Icons.Filled.PersonAdd, contentDescription = "Hire employee")
        }
    }

    // Employee Detail & Lifecycle Dialog
    selectedEmployee?.let { emp ->
        val dept = departments.firstOrNull { it.id == emp.departmentId }
        AlertDialog(
            onDismissRequest = { selectedEmployee = null },
            title = {
                Column {
                    Text(emp.name)
                    Text("${emp.jobTitle} (${emp.seniority})", style = MaterialTheme.typography.bodySmall, color = SardenaTheme.extended.gold)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusBadgeForState(emp.status)
                    Text("Department: ${dept?.name ?: emp.departmentId}", style = MaterialTheme.typography.bodySmall)
                    Text("Skills: ${emp.skillsCsv.ifBlank { "General" }}", style = MaterialTheme.typography.bodySmall)
                    Text("Activity: ${emp.currentActivity}", style = MaterialTheme.typography.bodySmall)
                    Text("Permissions: ${emp.permissionsCsv} • Scope: ${emp.knowledgeScope}", style = MaterialTheme.typography.labelSmall)
                    Text("Assigned Model:", style = MaterialTheme.typography.labelMedium)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        models.forEach { m ->
                            FilterChip(
                                selected = emp.modelId == m.id,
                                onClick = {
                                    onAssignModel(emp.id, m.id)
                                    selectedEmployee = emp.copy(modelId = m.id)
                                },
                                label = { Text(m.name.take(14)) }
                            )
                        }
                    }
                    if (emp.seniority != "OWNER" && departments.size > 1) {
                        Text("Transfer Department:", style = MaterialTheme.typography.labelMedium)
                        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            departments.forEach { d ->
                                FilterChip(
                                    selected = emp.departmentId == d.id,
                                    onClick = {
                                        onTransferEmployee(emp, d.id)
                                        selectedEmployee = emp.copy(departmentId = d.id)
                                    },
                                    label = { Text(d.code) }
                                )
                            }
                        }
                        Text("Reports To (Manager):", style = MaterialTheme.typography.labelMedium)
                        val candidates = employees.filter { it.id != emp.id && it.seniority in listOf("OWNER", "C_LEVEL", "DIRECTOR", "MANAGER") }
                        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = emp.managerId.isNullOrBlank(),
                                onClick = {
                                    onChangeManager(emp, null)
                                    selectedEmployee = emp.copy(managerId = null)
                                },
                                label = { Text("None") }
                            )
                            candidates.forEach { mgr ->
                                FilterChip(
                                    selected = emp.managerId == mgr.id,
                                    onClick = {
                                        onChangeManager(emp, mgr.id)
                                        selectedEmployee = emp.copy(managerId = mgr.id)
                                    },
                                    label = { Text(mgr.name.split(" ").first()) }
                                )
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick = { onCloneEmployee(emp); selectedEmployee = null }) { Text("Clone") }
                        if (emp.seniority != "OWNER") {
                            OutlinedButton(onClick = {
                                onUpdateStatus(emp, if (emp.status == "SUSPENDED") "ACTIVE" else "SUSPENDED")
                                selectedEmployee = null
                            }) { Text(if (emp.status == "SUSPENDED") "Reactivate" else "Suspend") }
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = { onMessageEmployee(emp); selectedEmployee = null }) { Text("Chat") }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (emp.seniority != "OWNER") {
                        TextButton(
                            onClick = { onDeleteEmployee(emp); selectedEmployee = null },
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                        ) { Text("Delete") }
                    }
                    TextButton(onClick = { selectedEmployee = null }) { Text("Close") }
                }
            }
        )
    }

    if (showHireDialog && departments.isNotEmpty()) {
        var name by remember { mutableStateOf("") }
        var title by remember { mutableStateOf("") }
        var deptId by remember { mutableStateOf(departments.first().id) }
        var seniority by remember { mutableStateOf("SPECIALIST") }
        var skills by remember { mutableStateOf("") }
        var instructions by remember { mutableStateOf("") }
        val mgr = employees.firstOrNull { it.departmentId == deptId && it.seniority in listOf("C_LEVEL", "DIRECTOR", "MANAGER") }?.id ?: "emp-ceo"

        AlertDialog(
            onDismissRequest = { showHireDialog = false },
            title = { Text("Hire AI Employee") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Full Name") }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("emp_name_input"))
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Job Title (e.g., Data Analyst)") }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("emp_title_input"))
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        departments.forEach { d ->
                            FilterChip(selected = deptId == d.id, onClick = { deptId = d.id }, label = { Text(d.code) })
                        }
                    }
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("C_LEVEL", "DIRECTOR", "MANAGER", "SENIOR", "SPECIALIST").forEach { s ->
                            FilterChip(selected = seniority == s, onClick = { seniority = s }, label = { Text(s) })
                        }
                    }
                    OutlinedTextField(value = skills, onValueChange = { skills = it }, label = { Text("Skills (comma-separated)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = instructions, onValueChange = { instructions = it }, label = { Text("System Instructions") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (name.isNotBlank() && title.isNotBlank()) {
                            val accent = departments.firstOrNull { it.id == deptId }?.accentHex ?: "#8B6CFF"
                            onHireEmployee(name, title, deptId, seniority, mgr, skills, instructions, models.firstOrNull()?.id ?: "local-deterministic-v1", accent)
                            showHireDialog = false
                        }
                    },
                    modifier = Modifier.testTag("emp_save_button")
                ) { Text("Hire") }
            },
            dismissButton = { TextButton(onClick = { showHireDialog = false }) { Text("Cancel") } }
        )
    }
}
