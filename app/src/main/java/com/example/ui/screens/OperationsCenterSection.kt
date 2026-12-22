package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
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
import com.example.data.db.*
import com.example.engine.operations.WorkflowTemplates
import com.example.ui.SardenaUiState
import com.example.ui.theme.SardenaTheme

/**
 * M10 Owner Operations Center section rendered inside OwnerOfficeScreen.
 * Shows real persisted workflow execution, templates, execution KPIs, tool audit,
 * provider availability, deliverable QA queue, and learning promotion controls.
 *
 * Uses strictly real data from Room — zero fabricated metrics or fake connector badges.
 */
fun LazyListScope.operationsCenterSection(
    state: SardenaUiState,
    onCreateFromTemplate: (templateId: String, title: String) -> Unit,
    onRunWorkflow: (workflowId: String) -> Unit,
    onPauseWorkflow: (workflowId: String) -> Unit,
    onResumeWorkflow: (workflowId: String) -> Unit,
    onCancelWorkflow: (workflowId: String) -> Unit,
    onRetryWorkflow: (workflowId: String) -> Unit,
    onApproveLearning: (recordId: String, approve: Boolean) -> Unit,
    onRefreshMetrics: () -> Unit
) {
    item {
        val ext = SardenaTheme.extended
        val metrics = state.operationsMetrics
        Surface(
            modifier = Modifier.fillMaxWidth().testTag("m10_operations_center"),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.AccountTree, contentDescription = null, tint = ext.gold)
                        Text("Operations Center", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                    TextButton(
                        onClick = onRefreshMetrics,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("m10_refresh_metrics_button")
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh metrics", modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Refresh")
                    }
                }

                // Real persisted KPI grid (no fabricated scores)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OpsMetricTile(
                        label = "Workflows",
                        value = "${state.workflows.size}",
                        sub = "${state.workflows.count { it.status == WorkflowStatus.COMPLETED.name }} done",
                        modifier = Modifier.weight(1f)
                    )
                    OpsMetricTile(
                        label = "Tools",
                        value = "${state.toolExecutions.size}",
                        sub = "${state.toolExecutions.count { it.status == ToolExecutionStatus.FAILED.name || it.status == ToolExecutionStatus.DENIED.name }} err/deny",
                        modifier = Modifier.weight(1f)
                    )
                    OpsMetricTile(
                        label = "Providers",
                        value = "${metrics?.healthyProvidersCount ?: state.providers.count { it.isEnabled && it.healthStatus == "HEALTHY" }}/${metrics?.activeProvidersCount ?: state.providers.count { it.isEnabled }}",
                        sub = "healthy/enabled",
                        modifier = Modifier.weight(1f)
                    )
                }

                metrics?.recommendations?.take(3)?.forEach { rec ->
                    Surface(
                        color = if (rec.severity == "WARN") MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)
                        else MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = if (rec.severity == "WARN") Icons.Filled.WarningAmber else Icons.Filled.Info,
                                contentDescription = rec.severity,
                                modifier = Modifier.size(16.dp),
                                tint = if (rec.severity == "WARN") ext.gold else MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = rec.message,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Text("Launch Workflow Template", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(
                        onClick = { onCreateFromTemplate(WorkflowTemplates.ID_MARKETING_CAMPAIGN, "Marketing Campaign") },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("m10_tpl_marketing"),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp)
                    ) { Text("Marketing", style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    OutlinedButton(
                        onClick = { onCreateFromTemplate(WorkflowTemplates.ID_CUSTOMER_ONBOARDING, "Customer Onboarding") },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("m10_tpl_onboarding"),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp)
                    ) { Text("Onboarding", style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    OutlinedButton(
                        onClick = { onCreateFromTemplate(WorkflowTemplates.ID_FINANCIAL_REPORTING, "Financial Report") },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("m10_tpl_finance"),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp)
                    ) { Text("Finance", style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }

                val pendingLearning = state.learningRecords.filter { it.reviewStatus == "PENDING_REVIEW" }
                if (pendingLearning.isNotEmpty()) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text("Learning Candidates (${pendingLearning.size})", style = MaterialTheme.typography.labelLarge)
                    pendingLearning.take(3).forEach { rec ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(rec.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(rec.category, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            TextButton(
                                onClick = { onApproveLearning(rec.id, true) },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("m10_approve_learning_${rec.id}")
                            ) { Text("Approve") }
                            TextButton(
                                onClick = { onApproveLearning(rec.id, false) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) { Text("Reject") }
                        }
                    }
                }
            }
        }
    }

    if (state.workflows.isNotEmpty()) {
        items(state.workflows.take(6), key = { "wf-${it.id}" }) { wf ->
            val wfSteps = state.workflowSteps.filter { it.workflowId == wf.id }
            val doneSteps = wfSteps.count { it.status == WorkflowStatus.COMPLETED.name }
            val progress = if (wfSteps.isNotEmpty()) doneSteps.toFloat() / wfSteps.size else 0f
            val originBadge = when (wf.executionOrigin) {
                ExecutionOrigin.LLM_GENERATED.name -> "LLM"
                ExecutionOrigin.DETERMINISTIC_OFFLINE.name -> "OFFLINE"
                ExecutionOrigin.HUMAN_PROVIDED.name -> "HUMAN"
                else -> "IDLE"
            }
            Surface(
                modifier = Modifier.fillMaxWidth().testTag("m10_workflow_card_${wf.id}"),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(wf.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${wf.status} • $doneSteps/${wfSteps.size} steps • $originBadge", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Badge { Text(wf.executionMode.take(4)) }
                    }
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (wf.failureReason.isNotBlank()) {
                        Text(wf.failureReason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        when (WorkflowStatus.fromRaw(wf.status)) {
                            WorkflowStatus.READY, WorkflowStatus.DRAFT -> {
                                Button(
                                    onClick = { onRunWorkflow(wf.id) },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("m10_run_${wf.id}")
                                ) { Text("Run") }
                            }
                            WorkflowStatus.RUNNING, WorkflowStatus.WAITING -> {
                                OutlinedButton(
                                    onClick = { onPauseWorkflow(wf.id) },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) { Text("Pause") }
                            }
                            WorkflowStatus.PAUSED -> {
                                Button(
                                    onClick = { onResumeWorkflow(wf.id) },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) { Text("Resume") }
                            }
                            WorkflowStatus.FAILED, WorkflowStatus.BLOCKED -> {
                                Button(
                                    onClick = { onRetryWorkflow(wf.id) },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) { Text("Retry") }
                            }
                            else -> Unit
                        }
                        if (!WorkflowStateMachineIsTerminal(wf.status)) {
                            TextButton(
                                onClick = { onCancelWorkflow(wf.id) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) { Text("Cancel") }
                        }
                    }
                }
            }
        }
    }
}

private fun WorkflowStateMachineIsTerminal(status: String): Boolean =
    status == WorkflowStatus.COMPLETED.name || status == WorkflowStatus.CANCELLED.name

@Composable
private fun OpsMetricTile(
    label: String,
    value: String,
    sub: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
