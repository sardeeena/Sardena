package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.db.CompanySeeder
import com.example.data.db.ConversationEntity
import com.example.data.db.MessageEntity
import com.example.data.db.EmployeeEntity
import com.example.ui.components.StatusBadge
import com.example.ui.components.formatTimeShort
import com.example.ui.theme.SardenaTheme
import kotlinx.coroutines.flow.Flow

@Composable
fun MessagesScreen(
    conversations: List<ConversationEntity>,
    initialConversationId: String?,
    observeMessages: (String) -> Flow<List<MessageEntity>>,
    onSendMessage: (ConversationEntity, String) -> Unit,
    employees: List<EmployeeEntity> = emptyList(),
    onCreateGroup: (String, List<String>, (String) -> Unit) -> Unit = { _, _, _ -> },
    onMarkRead: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    var activeConvId by remember(initialConversationId) { mutableStateOf(initialConversationId) }
    var search by remember { mutableStateOf("") }
    var showCreateGroup by remember { mutableStateOf(false) }
    var groupTitle by remember { mutableStateOf("") }
    var selectedEmployeeIds by remember { mutableStateOf(setOf<String>()) }

    val activeConv = conversations.firstOrNull { it.id == activeConvId }
    if (activeConv != null) {
        LaunchedEffect(activeConv.id) { onMarkRead(activeConv.id) }
        val messages by observeMessages(activeConv.id).collectAsStateWithLifecycle(initialValue = emptyList())
        var draft by remember { mutableStateOf("") }

        Column(modifier = modifier.fillMaxSize()) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { activeConvId = null }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to channels")
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(activeConv.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(activeConv.conversationType.replace("_", " "), style = MaterialTheme.typography.labelSmall, color = SardenaTheme.extended.gold)
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
                contentPadding = PaddingValues(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(messages, key = { it.id }) { msg ->
                    val isOwner = msg.senderId == CompanySeeder.OWNER_ID
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = if (isOwner) Alignment.End else Alignment.Start
                    ) {
                        Surface(
                            modifier = Modifier.widthIn(max = 320.dp),
                            shape = RoundedCornerShape(14.dp),
                            color = if (isOwner) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, if (isOwner) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = if (msg.senderRole.isNotBlank()) "${msg.senderName} · ${msg.senderRole}" else msg.senderName,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (isOwner) SardenaTheme.extended.gold else MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    val badgeLabel = if (msg.threadType != "CHAT") msg.threadType else msg.messageType
                                    if (badgeLabel != "TEXT") {
                                        StatusBadge(badgeLabel, SardenaTheme.extended.info)
                                    }
                                }
                                Text(msg.body, style = MaterialTheme.typography.bodyMedium)
                                Text(formatTimeShort(msg.timestamp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        placeholder = { Text("Write a message or instruction...") },
                        singleLine = false,
                        maxLines = 3,
                        modifier = Modifier.weight(1f).testTag("chat_draft_input")
                    )
                    IconButton(
                        onClick = {
                            if (draft.isNotBlank()) {
                                onSendMessage(activeConv, draft)
                                draft = ""
                            }
                        },
                        modifier = Modifier.testTag("chat_send_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send message", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    } else {
        val filtered = conversations.filter {
            search.isBlank() || it.title.contains(search, true) || it.lastMessagePreview.contains(search, true)
        }
        LazyColumn(
            modifier = modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("Internal Messaging", style = MaterialTheme.typography.headlineMedium)
                        Button(onClick = { showCreateGroup = true }) { Text("New group") }
                    }
                    OutlinedTextField(
                        value = search,
                        onValueChange = { search = it },
                        placeholder = { Text("Search channels & messages...") },
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            items(filtered, key = { it.id }) { conv ->
                Surface(
                    modifier = Modifier.fillMaxWidth().clickable { activeConvId = conv.id },
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(conv.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            StatusBadge(conv.conversationType, SardenaTheme.extended.gold)
                        }
                        Text(conv.lastMessagePreview.ifBlank { "No messages yet" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(formatTimeShort(conv.lastMessageAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    
    if (showCreateGroup) {
        AlertDialog(
            onDismissRequest = { showCreateGroup = false },
            title = { Text("Create group conversation") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = groupTitle,
                        onValueChange = { groupTitle = it },
                        label = { Text("Group name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("Choose active AI employees", style = MaterialTheme.typography.labelLarge)
                    if (employees.none { it.status == "ACTIVE" }) {
                        Text("No active employees available.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        LazyColumn(modifier = Modifier.heightIn(max = 260.dp)) {
                            items(employees.filter { it.status == "ACTIVE" }, key = { it.id }) { employee ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().clickable {
                                        selectedEmployeeIds = if (employee.id in selectedEmployeeIds)
                                            selectedEmployeeIds - employee.id else selectedEmployeeIds + employee.id
                                    }.padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(
                                        checked = employee.id in selectedEmployeeIds,
                                        onCheckedChange = { checked ->
                                            selectedEmployeeIds = if (checked) selectedEmployeeIds + employee.id else selectedEmployeeIds - employee.id
                                        }
                                    )
                                    Column {
                                        Text(employee.name, style = MaterialTheme.typography.bodyMedium)
                                        Text(employee.jobTitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = groupTitle.isNotBlank() && selectedEmployeeIds.isNotEmpty(),
                    onClick = {
                        onCreateGroup(groupTitle.trim(), selectedEmployeeIds.toList()) { conversationId ->
                            activeConvId = conversationId
                            groupTitle = ""
                            selectedEmployeeIds = emptySet()
                            showCreateGroup = false
                        }
                    }
                ) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateGroup = false }) { Text("Cancel") }
            }
        )
    }
}
