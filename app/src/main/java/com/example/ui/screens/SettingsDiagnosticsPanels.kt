package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.prefs.SecurityPreferences
import com.example.engine.ai.AiProviderPreset
import com.example.engine.ai.ModelRouter
import com.example.engine.operations.ConnectorDescriptor
import com.example.engine.operations.ConnectorStatus
import com.example.engine.operations.ExternalConnectorRegistry
import com.example.engine.operations.HttpEmailApiConnector
import com.example.ui.components.StatusBadge
import com.example.ui.theme.SardenaTheme

@Composable
fun AiProviderQuickPresetsRow(
    onSelectPreset: (AiProviderPreset) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            "Quick Setup Presets",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ModelRouter.PROVIDER_PRESETS.forEach { preset ->
                AssistChip(
                    onClick = { onSelectPreset(preset) },
                    label = { Text(preset.label, style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.testTag("ai_preset_${preset.label.lowercase().replace(Regex("[^a-z0-9]+"), "_")}")
                )
            }
        }
    }
}

@Composable
fun CredentialHealthPanel(
    entries: List<SecurityPreferences.CredentialHealthEntry>,
    onRefresh: () -> Unit,
    onConfirmResetAndRotate: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showResetDialog by remember { mutableStateOf(false) }
    val hasIssues = entries.any { it.status == "CORRUPTED" || it.status == "KEYSTORE_UNAVAILABLE" }

    Surface(
        modifier = modifier.fillMaxWidth().testTag("credential_health_panel"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            1.dp,
            if (hasIssues) SardenaTheme.extended.crimson.copy(alpha = 0.6f)
            else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.Key, contentDescription = null, tint = if (hasIssues) SardenaTheme.extended.crimson else SardenaTheme.extended.gold)
                    Column {
                        Text("Encrypted Credential Health", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text("Android Keystore AES-256-GCM status", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                IconButton(onClick = onRefresh, modifier = Modifier.testTag("credential_health_refresh")) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Refresh credential health")
                }
            }

            if (entries.isEmpty()) {
                Text(
                    "No encrypted credential aliases detected yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                entries.forEach { entry ->
                    val badgeColor = when (entry.status) {
                        "CONFIGURED" -> SardenaTheme.extended.emerald
                        "MISSING" -> MaterialTheme.colorScheme.onSurfaceVariant
                        else -> SardenaTheme.extended.crimson
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceContainerLow
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(entry.label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                                StatusBadge(entry.status.replace('_', ' '), badgeColor)
                            }
                            Text(entry.detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            OutlinedButton(
                onClick = { showResetDialog = true },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("credential_reset_button"),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = if (hasIssues) SardenaTheme.extended.crimson else MaterialTheme.colorScheme.onSurface
                )
            ) {
                Icon(Icons.Filled.Security, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Reset Stored Secrets & Rotate Key")
            }
        }
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text("Reset Encrypted Credentials?") },
            text = {
                Text(
                    "This clears all stored AI provider API keys and the Email API key from local encrypted storage, deletes the current Keystore master key, and generates a fresh AES-256-GCM key. Company records, tasks, and deliverables are NOT deleted. You will need to re-enter any API keys you still use.",
                    style = MaterialTheme.typography.bodySmall
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showResetDialog = false
                        onConfirmResetAndRotate()
                    },
                    modifier = Modifier.testTag("confirm_credential_reset_button")
                ) {
                    Text("Clear & Rotate Key")
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
fun ExternalConnectorsPanel(
    descriptors: List<ConnectorDescriptor>,
    emailConfig: SecurityPreferences.EmailConnectorConfig,
    onRefresh: () -> Unit,
    onSaveEmailConfig: (endpointUrl: String, fromAddress: String, apiKey: String, enabled: Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    var showEmailDialog by remember { mutableStateOf(false) }

    Surface(
        modifier = modifier.fillMaxWidth().testTag("external_connectors_panel"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("External Connectors", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("Approval-gated integrations (Emergency Stop enforced)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = onRefresh, modifier = Modifier.testTag("connectors_refresh_button")) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Refresh connector status")
                }
            }

            descriptors.forEach { d ->
                val badgeColor = when (d.status) {
                    ConnectorStatus.READY -> SardenaTheme.extended.emerald
                    ConnectorStatus.AUTH_REQUIRED -> SardenaTheme.extended.amber
                    ConnectorStatus.ERROR -> SardenaTheme.extended.crimson
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(d.displayName, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                            StatusBadge(d.status.name.replace('_', ' '), badgeColor)
                        }
                        Text(d.statusNote, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (d.id == ExternalConnectorRegistry.ID_EMAIL) {
                            OutlinedButton(
                                onClick = { showEmailDialog = true },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("configure_email_connector_button")
                            ) {
                                Icon(Icons.Filled.Email, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Configure Email API")
                            }
                        }
                    }
                }
            }
        }
    }

    if (showEmailDialog) {
        EmailConnectorConfigDialog(
            initialConfig = emailConfig,
            onDismiss = { showEmailDialog = false },
            onSave = { endpoint, from, key, enabled ->
                onSaveEmailConfig(endpoint, from, key, enabled)
                showEmailDialog = false
            }
        )
    }
}

@Composable
private fun EmailConnectorConfigDialog(
    initialConfig: SecurityPreferences.EmailConnectorConfig,
    onDismiss: () -> Unit,
    onSave: (endpointUrl: String, fromAddress: String, apiKey: String, enabled: Boolean) -> Unit
) {
    var endpoint by remember { mutableStateOf(initialConfig.endpointUrl) }
    var fromAddress by remember { mutableStateOf(initialConfig.fromAddress) }
    var apiKey by remember { mutableStateOf("") }
    var enabled by remember { mutableStateOf(initialConfig.enabled) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Configure Outbound Email API") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Compatible with Bearer-authenticated HTTPS JSON mail APIs ({from, to, subject, text}). Leave API key blank to keep an existing stored key.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                AssistChip(
                    onClick = { endpoint = HttpEmailApiConnector.DEFAULT_RESEND_ENDPOINT },
                    label = { Text("Use Resend HTTPS Endpoint", style = MaterialTheme.typography.labelSmall) }
                )
                OutlinedTextField(
                    value = endpoint,
                    onValueChange = { endpoint = it },
                    label = { Text("HTTPS Endpoint URL") },
                    placeholder = { Text(HttpEmailApiConnector.DEFAULT_RESEND_ENDPOINT) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("email_endpoint_input")
                )
                OutlinedTextField(
                    value = fromAddress,
                    onValueChange = { fromAddress = it },
                    label = { Text("Sender Email Address") },
                    placeholder = { Text("ops@yourdomain.com") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("email_from_input")
                )
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("API Key (stored in Keystore)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("email_apikey_input")
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Enabled (still requires Owner approval)")
                    Switch(checked = enabled, onCheckedChange = { enabled = it })
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(endpoint, fromAddress, apiKey, enabled) },
                modifier = Modifier.testTag("save_email_connector_button")
            ) {
                Text("Save")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
