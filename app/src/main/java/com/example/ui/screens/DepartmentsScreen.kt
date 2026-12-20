package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.db.DepartmentEntity
import com.example.data.db.EmployeeEntity
import com.example.data.db.TaskEntity
import com.example.ui.components.AvatarBadge
import com.example.ui.components.StatusBadgeForState
import com.example.ui.components.formatCurrency
import com.example.ui.theme.SardenaTheme

@Composable
fun DepartmentsScreen(
    departments: List<DepartmentEntity>,
    employees: List<EmployeeEntity>,
    tasks: List<TaskEntity>,
    onCreateDepartment: (name: String, code: String, description: String, objectives: String, budget: Double, accentHex: String) -> Unit,
    onTogglePause: (DepartmentEntity) -> Unit,
    onDeleteDepartment: (DepartmentEntity) -> Unit,
    onOpenDepartmentChannel: (DepartmentEntity) -> Unit = {},
    modifier: Modifier = Modifier
) {
    var showCreate by remember { mutableStateOf(false) }

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().testTag("departments_list"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Departments", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        "${departments.size} dynamic divisions • No hardcoded limit",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            items(departments, key = { it.id }) { dept ->
                val deptStaff = employees.filter { it.departmentId == dept.id }
                val director = employees.firstOrNull { it.id == dept.directorEmployeeId }
                val deptTasks = tasks.filter { it.departmentId == dept.id }
                val openTasks = deptTasks.count { it.status !in listOf("COMPLETED", "CANCELLED") }
                val doneTasks = deptTasks.count { it.status == "COMPLETED" }

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            AvatarBadge(dept.code, dept.accentHex, size = 46.dp)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(dept.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                                Text(
                                    director?.let { "Lead: ${it.name} (${it.jobTitle})" } ?: "No director assigned",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = SardenaTheme.extended.gold
                                )
                            }
                            StatusBadgeForState(if (dept.isPaused) "PAUSED" else "ACTIVE")
                        }
                        Text(dept.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Objectives: ${dept.objectives}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface)
                        TextButton(onClick = { onOpenDepartmentChannel(dept) }) { Text("Open team channel") }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "${deptStaff.size} staff • $openTasks open • $doneTasks done • ${formatCurrency(dept.annualBudget)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { onTogglePause(dept) }) {
                                Icon(if (dept.isPaused) Icons.Filled.PlayArrow else Icons.Filled.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(if (dept.isPaused) "Resume" else "Pause")
                            }
                            TextButton(
                                onClick = { onDeleteDepartment(dept) },
                                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                            ) {
                                Icon(Icons.Filled.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Remove")
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(72.dp)) }
        }

        FloatingActionButton(
            onClick = { showCreate = true },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp).testTag("add_department_fab"),
            containerColor = MaterialTheme.colorScheme.primary
        ) {
            Icon(Icons.Filled.Add, contentDescription = "Add department")
        }
    }

    if (showCreate) {
        var name by remember { mutableStateOf("") }
        var code by remember { mutableStateOf("") }
        var description by remember { mutableStateOf("") }
        var objectives by remember { mutableStateOf("") }
        var budgetText by remember { mutableStateOf("100000") }
        val accents = listOf("#8B6CFF", "#43C9A3", "#D4AF63", "#66A6F5", "#E6A94C", "#ED5E74", "#5CCAD4")
        var selectedAccent by remember { mutableStateOf(accents.first()) }

        AlertDialog(
            onDismissRequest = { showCreate = false },
            title = { Text("Create Department") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Department Name") }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("dept_name_input"))
                    OutlinedTextField(value = code, onValueChange = { code = it }, label = { Text("Short Code (e.g., TRVL)") }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("dept_code_input"))
                    OutlinedTextField(value = description, onValueChange = { description = it }, label = { Text("Description") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = objectives, onValueChange = { objectives = it }, label = { Text("Objectives") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(
                        value = budgetText,
                        onValueChange = { budgetText = it },
                        label = { Text("Annual Budget (USD)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        accents.forEach { hex ->
                            FilterChip(
                                selected = selectedAccent == hex,
                                onClick = { selectedAccent = hex },
                                label = { Text("●") }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (name.isNotBlank()) {
                            onCreateDepartment(name, code.ifBlank { name.take(4) }, description, objectives, budgetText.toDoubleOrNull() ?: 0.0, selectedAccent)
                            showCreate = false
                        }
                    },
                    modifier = Modifier.testTag("dept_save_button")
                ) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showCreate = false }) { Text("Cancel") } }
        )
    }
}
