package com.example.ui.screens

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.db.CompanySeeder
import com.example.data.db.DeliverableEntity
import com.example.data.files.DeliverableFileManager
import kotlinx.coroutines.launch
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.StatusBadge
import com.example.ui.components.formatTimeShort
import com.example.ui.theme.SardenaTheme

@Composable
fun ReportsDeliverablesScreen(
    deliverables: List<DeliverableEntity>,
    fileManager: DeliverableFileManager,
    actorId: String,
    companyId: String,
    onGenerateReport: (title: String, format: String, content: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showCreate by remember { mutableStateOf(false) }
    var previewItem by remember { mutableStateOf<DeliverableEntity?>(null) }
    var previewContent by remember { mutableStateOf("Loading preview...") }

    LaunchedEffect(previewItem?.id, actorId, companyId) {
        val selectedId = previewItem?.id
        previewContent = if (selectedId == null) "" else runCatching {
            fileManager.readPreview(selectedId, actorId, companyId)
        }.getOrElse { it.message ?: "Could not load deliverable preview." }
    }

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Reports & Deliverables", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        "${deliverables.size} local file(s) stored persistently • TXT, MD, CSV, XLSX, PDF, JSON, HTML",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (deliverables.isEmpty()) {
                item {
                    EmptyStatePanel(
                        title = "No Deliverables Saved Yet",
                        description = "Dispatch a CEO directive or tap + to generate a real XLSX, PDF, CSV, Markdown, JSON, or HTML report.",
                        icon = Icons.Filled.Description
                    )
                }
            } else {
                items(deliverables, key = { it.id }) { item ->
                    Surface(
                        modifier = Modifier.fillMaxWidth().clickable { previewItem = item },
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                when (item.format.uppercase()) {
                                    "XLSX", "CSV" -> Icons.Filled.TableChart
                                    "PDF" -> Icons.Filled.PictureAsPdf
                                    else -> Icons.Filled.Description
                                },
                                contentDescription = null,
                                tint = SardenaTheme.extended.gold
                            )
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("${item.title} (v${item.currentVersion})", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(item.fileName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${item.sizeBytes} bytes • ${item.executionOrigin} • ${formatTimeShort(item.createdAt)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                StatusBadge(item.format, MaterialTheme.colorScheme.primary)
                                StatusBadge(
                                    label = item.validationStatus,
                                    color = if (item.validationStatus == "VALID") SardenaTheme.extended.emerald
                                    else if (item.validationStatus == "INVALID") SardenaTheme.extended.crimson
                                    else SardenaTheme.extended.amber
                                )
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(72.dp)) }
        }

        FloatingActionButton(
            onClick = { showCreate = true },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp).testTag("create_report_fab"),
            containerColor = MaterialTheme.colorScheme.primary
        ) {
            Icon(Icons.Filled.NoteAdd, contentDescription = "Generate deliverable")
        }
    }

    previewItem?.let { deliv ->
        AlertDialog(
            onDismissRequest = { previewItem = null },
            title = { Text(deliv.title, maxLines = 2) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusBadge("${deliv.format} • ${deliv.sizeBytes} B", SardenaTheme.extended.gold)
                    Text(
                        previewContent,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    scope.launch {
                        runCatching { fileManager.getShareUri(deliv.id, actorId, companyId) }
                            .onSuccess { uri ->
                                val share = Intent(Intent.ACTION_SEND).apply {
                                    type = "*/*"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(Intent.createChooser(share, "Share ${deliv.fileName}"))
                            }
                    }
                }) {
                    Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Export")
                }
            },
            dismissButton = { TextButton(onClick = { previewItem = null }) { Text("Close") } }
        )
    }

    if (showCreate) {
        var title by remember { mutableStateOf("") }
        var format by remember { mutableStateOf("XLSX") }
        var body by remember { mutableStateOf("Executive summary snapshot exported from Sardena OPS local storage.") }
        val formats = listOf("XLSX", "PDF", "CSV", "MD", "TXT", "JSON", "HTML")

        AlertDialog(
            onDismissRequest = { showCreate = false },
            title = { Text("Generate Deliverable") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Document Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        formats.forEach { f ->
                            FilterChip(selected = format == f, onClick = { format = f }, label = { Text(f) })
                        }
                    }
                    OutlinedTextField(value = body, onValueChange = { body = it }, label = { Text("Notes / Content") }, modifier = Modifier.fillMaxWidth(), minLines = 3)
                    if (format == "XLSX" || format == "CSV") {
                        Text("Automatically exports live departments, budgets, and headcount tables.", style = MaterialTheme.typography.labelSmall, color = SardenaTheme.extended.gold)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (title.isNotBlank()) {
                        onGenerateReport(title, format, body)
                        showCreate = false
                    }
                }) { Text("Generate") }
            },
            dismissButton = { TextButton(onClick = { showCreate = false }) { Text("Cancel") } }
        )
    }
}
