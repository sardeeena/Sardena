package com.example.ui.office

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.db.DepartmentEntity
import com.example.data.db.EmployeeEntity
import com.example.data.db.MeetingEntity
import com.example.data.db.TaskEntity
import com.example.engine.godot.AvatarAnimationState
import com.example.engine.godot.BridgeSyncStats
import com.example.engine.godot.GodotRuntimeDiagnostics
import com.example.engine.godot.OfficeAvatarState
import com.example.ui.components.AvatarBadge
import com.example.ui.components.StatusBadge
import com.example.ui.components.StatusBadgeForState
import com.example.ui.theme.SardenaTheme

@Composable
fun EmployeeInspectionDialog(
    employee: EmployeeEntity,
    avatar: OfficeAvatarState?,
    department: DepartmentEntity?,
    manager: EmployeeEntity?,
    activeTask: TaskEntity?,
    isFollowing: Boolean,
    onDismiss: () -> Unit,
    onToggleFollow: () -> Unit,
    onMessage: () -> Unit,
    onOpenProfile: () -> Unit,
    onOpenDepartment: () -> Unit,
    onOpenTask: (TaskEntity) -> Unit
) {
    val animLabel = avatar?.animationState?.name?.replace("_", " ") ?: AvatarAnimationState.IDLE.name
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("office_employee_dialog"),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AvatarBadge(employee.avatarInitials, employee.avatarColorHex, size = 44.dp)
                Column(modifier = Modifier.weight(1f)) {
                    Text(employee.name, style = MaterialTheme.typography.titleLarge)
                    Text(
                        "${employee.jobTitle} • ${department?.name ?: employee.departmentId}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusBadgeForState(employee.status)
                    StatusBadge(
                        animLabel,
                        when (avatar?.animationState) {
                            AvatarAnimationState.CELEBRATING -> SardenaTheme.extended.emerald
                            AvatarAnimationState.ATTENDING_MEETING,
                            AvatarAnimationState.PRESENTING,
                            AvatarAnimationState.COLLABORATING -> SardenaTheme.extended.gold
                            AvatarAnimationState.WAITING -> SardenaTheme.extended.amber
                            AvatarAnimationState.SUSPENDED,
                            AvatarAnimationState.PAUSED -> SardenaTheme.extended.crimson
                            else -> MaterialTheme.colorScheme.primary
                        }
                    )
                }
                Text(
                    "Reports to: ${manager?.let { "${it.name} (${it.jobTitle})" } ?: "Top Authority"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = SardenaTheme.extended.gold
                )
                Text(
                    "Zone: ${avatar?.zoneId ?: employee.currentZone} • Skills: ${employee.skillsCsv.ifBlank { "General" }}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "Activity: ${avatar?.activityLabel ?: employee.currentActivity}",
                    style = MaterialTheme.typography.bodyMedium
                )
                if (activeTask != null) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Current Task (${activeTask.status})", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            Text(activeTask.title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                            TextButton(
                                onClick = { onOpenTask(activeTask) },
                                contentPadding = PaddingValues(0.dp),
                                modifier = Modifier.testTag("office_open_task_btn")
                            ) {
                                Text("Open Task")
                            }
                        }
                    }
                }
                Text(
                    "Performance: ${employee.tasksCompleted} completed • ${employee.tasksFailed} failed",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "Model: ${employee.modelId}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // Direct navigation shortcuts back to authoritative native screens
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedButton(
                        onClick = onOpenProfile,
                        modifier = Modifier.weight(1f).testTag("office_open_profile_btn"),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Filled.Badge, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Profile", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onOpenDepartment,
                        modifier = Modifier.weight(1f).testTag("office_open_dept_btn"),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Filled.AccountTree, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Dept", maxLines = 1)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onMessage,
                modifier = Modifier.testTag("office_message_employee_btn")
            ) {
                Text("Message")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = onToggleFollow,
                    modifier = Modifier.testTag("office_follow_employee_btn")
                ) {
                    Text(if (isFollowing) "Unfollow" else "Follow")
                }
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        }
    )
}

@Composable
fun MeetingInspectionDialog(
    meeting: MeetingEntity,
    employees: List<EmployeeEntity>,
    onDismiss: () -> Unit,
    onEndMeeting: ((MeetingEntity) -> Unit)?
) {
    val participantIds = meeting.participantIdsCsv.split(",").map { it.trim() }.filter { it.isNotBlank() }
    val participants = employees.filter { it.id in participantIds }
    val organizer = employees.firstOrNull { it.id == meeting.organizerId }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("office_meeting_dialog"),
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(meeting.title, style = MaterialTheme.typography.titleLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusBadge(meeting.roomZone, SardenaTheme.extended.gold)
                    StatusBadgeForState(meeting.status)
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Agenda: ${meeting.agenda.ifBlank { "No agenda recorded." }}", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Organizer: ${organizer?.name ?: meeting.organizerId}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text("Participants (${participants.size}):", style = MaterialTheme.typography.labelMedium)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    participants.forEach { p ->
                        Text("• ${p.name} — ${p.jobTitle}", style = MaterialTheme.typography.bodySmall)
                    }
                }
                Text(
                    "Visualization reflects real persisted meeting records only. No synthetic dialogue or outcomes are generated.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            if (meeting.status == "ACTIVE" && onEndMeeting != null) {
                Button(
                    onClick = { onEndMeeting(meeting); onDismiss() },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("End Meeting")
                }
            } else {
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        },
        dismissButton = {
            if (meeting.status == "ACTIVE" && onEndMeeting != null) {
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        }
    )
}

@Composable
fun BridgeDiagnosticsDialog(
    diagnostics: GodotRuntimeDiagnostics?,
    stats: BridgeSyncStats,
    zoneCount: Int,
    avatarCount: Int,
    onResync: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("office_bridge_dialog"),
        title = { Text("Godot 4.x Bridge Diagnostics") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusBadge(
                    diagnostics?.availability?.name ?: "NOT_BUNDLED_IN_BUILD",
                    SardenaTheme.extended.gold
                )
                Text(
                    diagnostics?.detail ?: "Godot 4.x Android AAR and PCK are not bundled; native interactive HQ fallback is active.",
                    style = MaterialTheme.typography.bodySmall
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text("Schema version: v${diagnostics?.schemaVersion ?: 1}", style = MaterialTheme.typography.labelSmall)
                Text("Godot AAR class detected: ${diagnostics?.godotClassFound == true}", style = MaterialTheme.typography.labelSmall)
                Text("PCK asset bundled: ${diagnostics?.pckAssetFound == true}", style = MaterialTheme.typography.labelSmall)
                Text("Zones synced: $zoneCount • Avatars synced: $avatarCount", style = MaterialTheme.typography.labelSmall)
                Text("Last sequence: #${stats.lastSequenceDispatched} • Resyncs: ${stats.resyncCount}", style = MaterialTheme.typography.labelSmall)
                Text("Duplicates ignored: ${stats.duplicatesIgnored} • Unknown events: ${stats.unknownEventsSeen}", style = MaterialTheme.typography.labelSmall)
                Text("Blocked inbound actions: ${stats.inboundRejectedCount}", style = MaterialTheme.typography.labelSmall)
                Text("Lifecycle active: ${stats.isLifecycleActive}", style = MaterialTheme.typography.labelSmall)
                stats.lastError?.let { err ->
                    Text("Last notice: $err", style = MaterialTheme.typography.labelSmall, color = SardenaTheme.extended.amber)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onResync(); onDismiss() },
                modifier = Modifier.testTag("office_resync_button")
            ) {
                Text("Resync Now")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}
