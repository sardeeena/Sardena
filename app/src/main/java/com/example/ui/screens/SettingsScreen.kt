package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.db.AiProviderEntity
import com.example.data.db.AutomationEntity
import com.example.engine.ai.LlamaCppNativeContract
import com.example.ui.SardenaUiState
import com.example.ui.components.StatusBadge
import com.example.ui.components.StatusBadgeForState
import com.example.ui.components.formatTimeShort
import com.example.ui.theme.SardenaTheme
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    state: SardenaUiState,
    onToggleTheme: () -> Unit,
    onSaveProvider: (AiProviderEntity, String, String, Boolean) -> Unit,
    onTestProvider: (AiProviderEntity) -> Unit,
    onSelectActiveModel: (String) -> Unit,
    onAddMemory: (title: String, category: String, content: String, accessLevel: String) -> Unit,
    onArchiveMemory: (String) -> Unit,
    onToggleAutomation: (AutomationEntity) -> Unit,
    onUpdateMaxConcurrency: (Int) -> Unit = {},
    onCreateBackupBytes: suspend (String) -> ByteArray,
    onInspectBackup: (ByteArray, String, (String) -> Unit) -> Unit,
    onConfirmRestore: () -> Unit,
    onDismissRestore: () -> Unit,
    onRefreshCredentialHealth: () -> Unit = {},
    onResetEncryptedCredentials: () -> Unit = {},
    onRefreshConnectors: () -> Unit = {},
    onSaveEmailConnector: (endpointUrl: String, fromAddress: String, apiKey: String, enabled: Boolean) -> Unit = { _, _, _, _ -> },
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) } // 0=AI, 1=Memory, 2=Automation, 3=Security/Connectors, 4=Backup
    var editProvider by remember { mutableStateOf<AiProviderEntity?>(null) }
    var presetUrlForDialog by remember { mutableStateOf<String?>(null) }
    var showAddMemory by remember { mutableStateOf(false) }

    // Backup / Restore SAF flow
    var backupPassword by remember { mutableStateOf("") }
    var restorePassword by remember { mutableStateOf("") }
    var backupError by remember { mutableStateOf<String?>(null) }
    var pendingExportBytes by remember { mutableStateOf<ByteArray?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val bytes = pendingExportBytes
        pendingExportBytes = null
        if (uri != null && bytes != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
            }.onFailure { backupError = "Write failed: ${it.message}" }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && restorePassword.length >= 6) {
            val bytes = runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }.getOrNull()
            if (bytes != null) {
                onInspectBackup(bytes, restorePassword) { err -> backupError = err }
            } else {
                backupError = "Unable to read selected backup file."
            }
        } else if (uri != null) {
            backupError = "Enter your backup password (6+ chars) before choosing the file."
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        ScrollableTabRow(selectedTabIndex = tab, edgePadding = 12.dp) {
            listOf("AI Models", "Memory", "Automations", "Security", "Backup").forEachIndexed { idx, label ->
                Tab(selected = tab == idx, onClick = { tab = idx }, text = { Text(label) })
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize().testTag("settings_list"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when (tab) {
                0 -> {
                    item {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, SardenaTheme.extended.gold.copy(alpha = 0.4f))
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Native Local Runtime Status", style = MaterialTheme.typography.titleMedium, color = SardenaTheme.extended.gold)
                                Text(LlamaCppNativeContract.STATUS_NOTE, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(
                                    "On-device GGUF catalog: ${com.example.engine.ai.LocalModelManager.REFERENCE_CATALOG.size} reference profile(s) (metadata only; zero weights bundled in APK).",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    item {
                        AiProviderQuickPresetsRow(
                            onSelectPreset = { preset ->
                                val target = state.providers.firstOrNull {
                                    if (preset.isLocalServer) it.providerType == "LOCAL_SERVER"
                                    else it.providerType != "LOCAL_ENGINE" && it.providerType != "LOCAL_GGUF" && it.providerType != "LOCAL_SERVER"
                                } ?: state.providers.firstOrNull { it.providerType != "LOCAL_ENGINE" && it.providerType != "LOCAL_GGUF" }
                                if (target != null) {
                                    presetUrlForDialog = preset.baseUrl
                                    editProvider = target
                                }
                            }
                        )
                    }
                    item { Text("AI Providers", style = MaterialTheme.typography.titleLarge) }
                    items(state.providers, key = { it.id }) { p ->
                        val backendLabel = when (p.providerType) {
                            "LOCAL_GGUF" -> "REAL LOCAL LLM"
                            "LOCAL_ENGINE" -> "DETERMINISTIC"
                            else -> "REMOTE / HTTP"
                        }
                        val credStatus = if (p.requiresApiKey && p.secretKeyAlias.isNotBlank()) {
                            state.credentialHealth.firstOrNull { it.alias == p.secretKeyAlias }?.status
                        } else null
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(p.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                    StatusBadgeForState(if (p.providerType == "LOCAL_ENGINE") "HEALTHY" else p.healthStatus)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    StatusBadge(backendLabel, if (p.providerType == "LOCAL_ENGINE") SardenaTheme.extended.gold else MaterialTheme.colorScheme.primary)
                                    if (credStatus != null) {
                                        val cColor = when (credStatus) {
                                            "CONFIGURED" -> SardenaTheme.extended.emerald
                                            "MISSING" -> MaterialTheme.colorScheme.onSurfaceVariant
                                            else -> SardenaTheme.extended.crimson
                                        }
                                        StatusBadge("KEY: ${credStatus.replace('_', ' ')}", cColor)
                                    }
                                }
                                Text(p.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (p.baseUrl.isNotBlank()) Text(p.baseUrl, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                if (p.lastError.isNotBlank()) Text("Last error: ${p.lastError}", style = MaterialTheme.typography.labelSmall, color = SardenaTheme.extended.crimson)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = { onTestProvider(p) }) { Text("Test Connection") }
                                    if (p.providerType != "LOCAL_ENGINE") {
                                        OutlinedButton(onClick = { presetUrlForDialog = null; editProvider = p }) { Text("Configure") }
                                    }
                                }
                            }
                        }
                    }
                    item { Text("Model Catalog & Licenses", style = MaterialTheme.typography.titleLarge) }
                    items(state.models, key = { it.id }) { m ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, if (m.isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(m.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                    StatusBadge(m.profile, SardenaTheme.extended.gold)
                                }
                                Text("License: ${m.licenseName} • Min RAM: ${m.minRamGb} GB • Size: ${if (m.sizeMb == 0) "Built-in/API" else "${m.sizeMb} MB"}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(m.compatibilityNotes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    StatusBadgeForState(m.downloadStatus)
                                    if (!m.isActive) {
                                        TextButton(onClick = { onSelectActiveModel(m.id) }) { Text("Set Default") }
                                    } else {
                                        Text("Active Default", style = MaterialTheme.typography.labelSmall, color = SardenaTheme.extended.emerald)
                                    }
                                }
                            }
                        }
                    }
                }
                1 -> {
                    item {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Company Memory (${state.companyMemory.size})", style = MaterialTheme.typography.titleLarge)
                            Button(onClick = { showAddMemory = true }) { Text("Add Note") }
                        }
                    }
                    items(state.companyMemory, key = { it.id }) { mem ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(mem.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                    StatusBadge(mem.category, MaterialTheme.colorScheme.primary)
                                }
                                Text(mem.content, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text("Access: ${mem.accessLevel}", style = MaterialTheme.typography.labelSmall, color = SardenaTheme.extended.gold)
                                    TextButton(onClick = { onArchiveMemory(mem.id) }) { Text("Archive") }
                                }
                            }
                        }
                    }
                }
                2 -> {
                    item {
                        val currentMax = state.company?.maxConcurrency ?: 2
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Dynamic Worker Concurrency", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "Configured max: $currentMax parallel task(s). Automatically capped by device CPU cores and available RAM with department-fair scheduling.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    OutlinedButton(
                                        onClick = { if (currentMax > 1) onUpdateMaxConcurrency(currentMax - 1) },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) { Text("−") }
                                    Text("$currentMax max", style = MaterialTheme.typography.titleLarge, color = SardenaTheme.extended.gold)
                                    OutlinedButton(
                                        onClick = { if (currentMax < 16) onUpdateMaxConcurrency(currentMax + 1) },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) { Text("+") }
                                }
                            }
                        }
                    }
                    item {
                        Text(
                            "Background jobs use AndroidX WorkManager with unique work IDs and atomic DB claims. Android enforces battery/Doze limits and a 15-minute minimum periodic interval — no false 24/7 guarantee.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    items(state.automations, key = { it.id }) { auto ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(auto.name, style = MaterialTheme.typography.titleMedium)
                                    Text("${auto.scheduleLabel} • ${auto.automationType}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Switch(checked = auto.isEnabled, onCheckedChange = { onToggleAutomation(auto) })
                            }
                        }
                    }
                }
                3 -> {
                    item {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Column {
                                    Text("Dark Executive Theme", style = MaterialTheme.typography.titleMedium)
                                    Text("Obsidian / deep purple default", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Switch(checked = state.isDarkTheme, onCheckedChange = { onToggleTheme() })
                            }
                        }
                    }
                    item {
                        CredentialHealthPanel(
                            entries = state.credentialHealth,
                            onRefresh = onRefreshCredentialHealth,
                            onConfirmResetAndRotate = onResetEncryptedCredentials
                        )
                    }
                    item {
                        ExternalConnectorsPanel(
                            descriptors = state.connectorDescriptors,
                            emailConfig = state.emailConnectorConfig,
                            onRefresh = onRefreshConnectors,
                            onSaveEmailConfig = onSaveEmailConnector
                        )
                    }
                    item { Text("Audit Log (${state.auditLogs.size})", style = MaterialTheme.typography.titleLarge) }
                    items(state.auditLogs.take(40), key = { it.id }) { log ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.surfaceContainerLow
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(log.action, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                                    StatusBadgeForState(log.severity)
                                }
                                Text("${log.actorName}: ${log.details}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(formatTimeShort(log.timestamp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                4 -> {
                    item {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("Export Encrypted Backup (.sardena)", style = MaterialTheme.typography.titleLarge)
                                Text("Authenticated AES-256-GCM encryption derived with PBKDF2. Includes company structure, employees, projects, tasks, messages, memory, deliverables metadata, and audit logs.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                OutlinedTextField(
                                    value = backupPassword,
                                    onValueChange = { backupPassword = it; backupError = null },
                                    label = { Text("Backup Password (min 6 chars)") },
                                    visualTransformation = PasswordVisualTransformation(),
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Button(
                                    onClick = {
                                        if (backupPassword.length < 6) {
                                            backupError = "Use at least 6 characters for the backup password."
                                        } else {
                                            scope.launch {
                                                val bytes = onCreateBackupBytes(backupPassword)
                                                pendingExportBytes = bytes
                                                exportLauncher.launch("sardena_ops_backup.sardena")
                                            }
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("Create & Export Archive") }
                            }
                        }
                    }
                    item {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("Validate & Restore Backup", style = MaterialTheme.typography.titleLarge)
                                OutlinedTextField(
                                    value = restorePassword,
                                    onValueChange = { restorePassword = it; backupError = null },
                                    label = { Text("Archive Password") },
                                    visualTransformation = PasswordVisualTransformation(),
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedButton(
                                    onClick = { importLauncher.launch(arrayOf("*/*")) },
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("Select .sardena Backup") }
                                if (backupError != null) {
                                    Text(backupError!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }

    // Provider Config Dialog
    editProvider?.let { p ->
        var url by remember(p.id, presetUrlForDialog) { mutableStateOf(presetUrlForDialog ?: p.baseUrl) }
        var key by remember(p.id) { mutableStateOf("") }
        var enabled by remember(p.id) { mutableStateOf(p.isEnabled) }
        AlertDialog(
            onDismissRequest = { editProvider = null; presetUrlForDialog = null },
            title = { Text("Configure ${p.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("Base URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (p.requiresApiKey) {
                        OutlinedTextField(value = key, onValueChange = { key = it }, label = { Text("API Key (saved in Keystore)") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("Enabled")
                        Switch(checked = enabled, onCheckedChange = { enabled = it })
                    }
                }
            },
            confirmButton = {
                Button(onClick = { onSaveProvider(p, url, key, enabled); editProvider = null; presetUrlForDialog = null }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editProvider = null; presetUrlForDialog = null }) { Text("Cancel") } }
        )
    }

    // Add Company Memory Dialog
    if (showAddMemory) {
        var title by remember { mutableStateOf("") }
        var content by remember { mutableStateOf("") }
        var category by remember { mutableStateOf("POLICY") }
        AlertDialog(
            onDismissRequest = { showAddMemory = false },
            title = { Text("Add Company Knowledge") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = content, onValueChange = { content = it }, label = { Text("Content / Procedure") }, modifier = Modifier.fillMaxWidth(), minLines = 3)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("POLICY", "RESEARCH", "DECISION", "NOTE").forEach { c ->
                            FilterChip(selected = category == c, onClick = { category = c }, label = { Text(c) })
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (title.isNotBlank() && content.isNotBlank()) {
                        onAddMemory(title, category, content, "COMPANY")
                        showAddMemory = false
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showAddMemory = false }) { Text("Cancel") } }
        )
    }

    // Restore Preview Confirmation Dialog (never overwrites without confirmation!)
    state.pendingRestorePreview?.let { prev ->
        AlertDialog(
            onDismissRequest = onDismissRestore,
            title = { Text("Confirm Restore Preview") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Archive verified with AES-256-GCM (Schema v${prev.schemaVersion}).", color = SardenaTheme.extended.emerald, style = MaterialTheme.typography.bodySmall)
                    Text("Company: ${prev.companyName}", fontWeight = FontWeight.SemiBold)
                    Text("Departments: ${prev.departmentCount} • Employees: ${prev.employeeCount}")
                    Text("Projects: ${prev.projectCount} • Tasks: ${prev.taskCount}")
                    Text("Executions: ${prev.executionCount} • Approvals: ${prev.approvalCount}")
                    Text("Messages: ${prev.messageCount} • Memory: ${prev.memoryCount} • Files: ${prev.deliverableCount}")
                    Text("API keys & Keystore secrets are never included in backups.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("SHA-256: ${prev.checksumSha256.take(18)}...", style = MaterialTheme.typography.labelSmall)
                    Text("Restoring replaces current company records. Continue?", color = SardenaTheme.extended.amber, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { Button(onClick = onConfirmRestore) { Text("Overwrite & Restore") } },
            dismissButton = { TextButton(onClick = onDismissRestore) { Text("Cancel") } }
        )
    }
}
