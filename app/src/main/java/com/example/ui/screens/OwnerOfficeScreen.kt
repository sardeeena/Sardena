package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.db.ApprovalEntity
import com.example.data.db.MeetingEntity
import com.example.ui.SardenaUiState
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.StatusBadge
import com.example.ui.components.StatusBadgeForState
import com.example.ui.theme.SardenaTheme

@Composable
fun OwnerOfficeScreen(
    state: SardenaUiState,
    onSubmitDirective: (String) -> Unit,
    onDecideApproval: (ApprovalEntity, Boolean, String) -> Unit,
    onEmergencyStop: () -> Unit,
    onResumeOps: () -> Unit,
    onEndMeeting: (MeetingEntity) -> Unit,
    onLockSession: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ext = SardenaTheme.extended
    var directive by remember { mutableStateOf("") }
    val pendingApprovals = state.approvals.filter { it.status == "PENDING" }
    val activeMeetings = state.meetings.filter { it.status == "ACTIVE" }
    val isPaused = state.company?.isPaused == true

    LazyColumn(
        modifier = modifier.fillMaxSize().testTag("owner_office_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Owner Suite Hero
        item {
            Box(
                modifier = Modifier.fillMaxWidth().height(150.dp).clip(MaterialTheme.shapes.large)
            ) {
                Image(
                    painter = painterResource(R.drawable.img_owner_suite),
                    contentDescription = "Owner Command Suite",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
                Box(
                    modifier = Modifier.fillMaxSize().background(
                        Brush.verticalGradient(listOf(Color(0x2209080E), Color(0xDD09080E)))
                    )
                )
                Column(modifier = Modifier.align(Alignment.BottomStart).padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    StatusBadge("ULTIMATE AUTHORITY • OWNER", ext.gold)
                    Text("Owner Command Center", style = MaterialTheme.typography.headlineMedium, color = Color.White)
                }
            }
        }

        // CEO Directive Composer
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = ext.gold)
                        Text("Issue Directive to CEO", style = MaterialTheme.typography.titleLarge)
                    }
                    Text(
                        "The CEO will create a project, delegate tasks across relevant departments, generate MD/PDF/XLSX deliverables, and escalate sensitive items for your approval.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = directive,
                        onValueChange = { directive = it },
                        placeholder = { Text("Describe the objective or business opportunity...") },
                        modifier = Modifier.fillMaxWidth().testTag("owner_directive_input"),
                        minLines = 3
                    )
                    AssistChip(
                        onClick = {
                            directive = "Research a business opportunity in Hurghada and prepare a complete investment proposal."
                        },
                        label = { Text("Try: Hurghada investment proposal") },
                        leadingIcon = { Icon(Icons.Filled.Lightbulb, contentDescription = null, modifier = Modifier.size(16.dp)) }
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = {
                                if (directive.isNotBlank()) {
                                    onSubmitDirective(directive)
                                    directive = ""
                                }
                            },
                            enabled = !isPaused && directive.isNotBlank(),
                            modifier = Modifier.weight(1f).height(48.dp).testTag("owner_dispatch_button"),
                            shape = MaterialTheme.shapes.small
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Mobilize Workforce")
                        }
                        if (isPaused) {
                            Button(
                                onClick = onResumeOps,
                                colors = ButtonDefaults.buttonColors(containerColor = ext.emerald, contentColor = Color(0xFF042018)),
                                modifier = Modifier.height(48.dp),
                                shape = MaterialTheme.shapes.small
                            ) { Text("Resume") }
                        } else {
                            OutlinedButton(
                                onClick = onEmergencyStop,
                                border = BorderStroke(1.dp, ext.crimson),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = ext.crimson),
                                modifier = Modifier.height(48.dp),
                                shape = MaterialTheme.shapes.small
                            ) {
                                Icon(Icons.Filled.StopCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }

        // Pending Human Approvals Queue
        item {
            Text("Pending Approvals (${pendingApprovals.size})", style = MaterialTheme.typography.titleLarge)
        }
        if (pendingApprovals.isEmpty()) {
            item {
                EmptyStatePanel(
                    title = "Approval Queue Clear",
                    description = "Sensitive actions (financial transactions, external emails, content publishing, security changes) always pause here for your explicit sign-off.",
                    icon = Icons.Filled.VerifiedUser
                )
            }
        } else {
            items(pendingApprovals, key = { it.id }) { appr ->
                var note by remember { mutableStateOf("") }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, ext.amber.copy(alpha = 0.55f))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(appr.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                            StatusBadgeForState(appr.riskLevel)
                        }
                        Text(appr.justification, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedTextField(
                            value = note,
                            onValueChange = { note = it },
                            placeholder = { Text("Decision note (optional)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { onDecideApproval(appr, true, note.ifBlank { "Approved by Owner" }) },
                                colors = ButtonDefaults.buttonColors(containerColor = ext.emerald, contentColor = Color(0xFF042018)),
                                modifier = Modifier.weight(1f)
                            ) { Text("Approve") }
                            OutlinedButton(
                                onClick = { onDecideApproval(appr, false, note.ifBlank { "Rejected by Owner" }) },
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = ext.crimson),
                                border = BorderStroke(1.dp, ext.crimson.copy(alpha = 0.6f)),
                                modifier = Modifier.weight(1f)
                            ) { Text("Reject") }
                        }
                    }
                }
            }
        }

        // Active Meetings
        if (activeMeetings.isNotEmpty()) {
            item { Text("Active Meetings", style = MaterialTheme.typography.titleLarge) }
            items(activeMeetings, key = { it.id }) { mtg ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(mtg.title, style = MaterialTheme.typography.titleMedium)
                            Text("Zone: ${mtg.roomZone} • ${mtg.participantIdsCsv.split(",").count { it.isNotBlank() }} participants", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        OutlinedButton(onClick = { onEndMeeting(mtg) }) { Text("End") }
                    }
                }
            }
        }

        // Session Security Control
        item {
            OutlinedButton(
                onClick = onLockSession,
                modifier = Modifier.fillMaxWidth().height(48.dp)
            ) {
                Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Lock Owner Session")
            }
        }
    }
}
