package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.net.Uri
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
import com.example.data.db.ConversationMemberEntity
import com.example.data.db.MessageReactionEntity
import com.example.ui.components.StatusBadge
import com.example.ui.components.formatTimeShort
import com.example.ui.theme.SardenaTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

@Composable
fun MessagesScreen(
    conversations: List<ConversationEntity>,
    initialConversationId: String?,
    observeMessages: (String) -> Flow<List<MessageEntity>>,
    searchMessages: (String) -> Flow<List<MessageEntity>> = { flowOf(emptyList()) },
    onSendMessage: (ConversationEntity, String, String?) -> Unit,
    employees: List<EmployeeEntity> = emptyList(),
    onCreateGroup: (String, List<String>, (String) -> Unit) -> Unit = { _, _, _ -> },
    onMarkRead: (String) -> Unit = {},
    observeUnreadCount: (String) -> Flow<Int> = { flowOf(0) },
    observeMembers: (String) -> Flow<List<ConversationMemberEntity>> = { flowOf(emptyList()) },
    onAddMember: (String, String) -> Unit = { _, _ -> },
    onRemoveMember: (String, String) -> Unit = { _, _ -> },
    onRenameConversation: (String, String) -> Unit = { _, _ -> },
    onToggleMute: (String, Boolean) -> Unit = { _, _ -> },
    onToggleArchive: (String, Boolean) -> Unit = { _, _ -> },
    onEditMessage: (String, String) -> Unit = { _, _ -> },
    onDeleteMessage: (String) -> Unit = {},
    onPinMessage: (String, Boolean) -> Unit = { _, _ -> },
    onReact: (String, String) -> Unit = { _, _ -> },
    observeReactions: (String) -> Flow<List<MessageReactionEntity>> = { flowOf(emptyList()) },
    onAttachFile: (ConversationEntity, Uri) -> Unit = { _, _ -> },
    onOpenAttachment: (String) -> Unit = {},
    onRequestNotificationPermission: () -> Unit = {},
    onRequestAgentCollaboration: (String, String, String, String) -> Unit = { _, _, _, _ -> },
    onRequestTeamCollaboration: (String, List<String>, String) -> Unit = { _, _, _ -> },
    modifier: Modifier = Modifier
) {
    var activeConvId by remember(initialConversationId) { mutableStateOf(initialConversationId) }
    var search by remember { mutableStateOf("") }
    var showArchived by remember { mutableStateOf(false) }
    var showCreateGroup by remember { mutableStateOf(false) }
    var groupTitle by remember { mutableStateOf("") }
    var selectedEmployeeIds by remember { mutableStateOf(setOf<String>()) }
    var attachmentConversationId by remember { mutableStateOf<String?>(null) }
    val attachmentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val target = conversations.firstOrNull { it.id == attachmentConversationId }
        if (uri != null && target != null) onAttachFile(target, uri)
        attachmentConversationId = null
    }
    val searchMessageResults by searchMessages(search).collectAsStateWithLifecycle(initialValue = emptyList())

    val activeConv = conversations.firstOrNull { it.id == activeConvId }
    if (activeConv != null) {
        LaunchedEffect(activeConv.id) { onMarkRead(activeConv.id) }
        val messages by observeMessages(activeConv.id).collectAsStateWithLifecycle(initialValue = emptyList())
        var draft by remember { mutableStateOf("") }
        var replyToMessage by remember(activeConv.id) { mutableStateOf<MessageEntity?>(null) }
        var editingMessage by remember { mutableStateOf<MessageEntity?>(null) }
        var editDraft by remember { mutableStateOf("") }
        var deletingMessage by remember { mutableStateOf<MessageEntity?>(null) }
        var showMentionMenu by remember { mutableStateOf(false) }
        var showMembers by remember { mutableStateOf(false) }
        var showAddMemberMenu by remember { mutableStateOf(false) }
        var renameDraft by remember(activeConv.id) { mutableStateOf(activeConv.title) }
        var showCollaborate by remember { mutableStateOf(false) }
        var collaborationSenderId by remember(activeConv.id) { mutableStateOf("") }
        var collaborationRecipientId by remember(activeConv.id) { mutableStateOf("") }
        var collaborationObjective by remember(activeConv.id) { mutableStateOf("") }
        var showTeamReview by remember { mutableStateOf(false) }
        var teamReviewObjective by remember(activeConv.id) { mutableStateOf("") }
        var selectedTeamIds by remember(activeConv.id) { mutableStateOf(emptySet<String>()) }
        var senderMenuOpen by remember { mutableStateOf(false) }
        var recipientMenuOpen by remember { mutableStateOf(false) }
        val members by observeMembers(activeConv.id).collectAsStateWithLifecycle(initialValue = emptyList())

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
                    if (activeConv.conversationType in setOf("GROUP", "DEPARTMENT", "PROJECT", "TASK", "MEETING")) {
                        TextButton(onClick = { showMembers = true }) { Text("Members") }
                        TextButton(
                            onClick = {
                                val eligible = members.filter { it.participantType == "EMPLOYEE" && it.membershipStatus == "ACTIVE" }
                                    .mapNotNull { member -> employees.firstOrNull { it.id == member.participantId && it.status == "ACTIVE" && it.toolsCsv.split(",").map { it.trim() }.contains("MSG_SEND") } }
                                collaborationSenderId = eligible.firstOrNull()?.id.orEmpty()
                                collaborationRecipientId = eligible.getOrNull(1)?.id.orEmpty()
                                showCollaborate = true
                            }
                        ) { Text("Collaborate") }
                        TextButton(onClick = {
                            selectedTeamIds = members.filter { it.participantType == "EMPLOYEE" && it.membershipStatus == "ACTIVE" }
                                .mapNotNull { member -> employees.firstOrNull { it.id == member.participantId && it.status == "ACTIVE" && it.toolsCsv.split(",").map { it.trim() }.contains("MSG_SEND") } }
                                .map { it.id }.toSet()
                            showTeamReview = true
                        }) { Text("Team review") }
                    }
                    TextButton(onClick = onRequestNotificationPermission) { Text("Enable alerts") }
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
                contentPadding = PaddingValues(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(messages, key = { it.id }) { msg ->
                    val reactions by observeReactions(msg.id).collectAsStateWithLifecycle(initialValue = emptyList())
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
                                if (msg.replyToMessageId != null) {
                                    val parent = messages.firstOrNull { it.id == msg.replyToMessageId }
                                    Text("Replying to ${parent?.senderName ?: "message"}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                }
                                Text(
                                    if (msg.deletedAt != null) "This message was deleted." else msg.body,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (msg.deletedAt != null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
                                )
                                msg.attachmentDeliverableId?.takeIf { msg.deletedAt == null }?.let { attachmentId ->
                                    TextButton(onClick = { onOpenAttachment(attachmentId) }) { Text("Open attachment") }
                                }
                                if (reactions.isNotEmpty()) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                                        reactions.groupBy { it.reaction }.forEach { (reaction, entries) ->
                                            TextButton(
                                                onClick = { onReact(msg.id, reaction) },
                                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                                            ) { Text("$reaction ${entries.size}") }
                                        }
                                    }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(formatTimeShort(msg.timestamp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    if (msg.editedAt != null) Text("Edited", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    if (msg.isPinned) StatusBadge("PINNED", SardenaTheme.extended.gold)
                                }
                            }
                        }
                        if (msg.deletedAt == null) {
                            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                TextButton(onClick = { replyToMessage = msg }, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) { Text("Reply") }
                                TextButton(onClick = { onPinMessage(msg.id, !msg.isPinned) }, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) { Text(if (msg.isPinned) "Unpin" else "Pin") }
                                listOf("👍", "❤️", "🎉", "👀").forEach { reaction ->
                                    TextButton(onClick = { onReact(msg.id, reaction) }, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) { Text(reaction) }
                                }
                                if (isOwner) {
                                    TextButton(onClick = { editingMessage = msg; editDraft = msg.body }, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) { Text("Edit") }
                                    TextButton(onClick = { deletingMessage = msg }, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) { Text("Delete") }
                                }
                            }
                        }
                    }
                }
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (activeConv.conversationType in setOf("GROUP", "DEPARTMENT", "PROJECT", "TASK")) {
                        Text("Mention an active employee with @Name to request an AI reply.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (replyToMessage != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Replying to ${replyToMessage?.senderName}: ${replyToMessage?.body?.take(70)}", modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelSmall)
                            TextButton(onClick = { replyToMessage = null }) { Text("Cancel") }
                        }
                    }
                    Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(
                        onClick = {
                            attachmentConversationId = activeConv.id
                            attachmentPicker.launch(arrayOf(
                                "image/jpeg", "image/png", "image/webp", "application/pdf",
                                "text/plain", "text/csv",
                                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                "application/vnd.openxmlformats-officedocument.presentationml.presentation"
                            ))
                        }
                    ) { Text("＋", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary) }
                    if (activeConv.conversationType in setOf("GROUP", "DEPARTMENT", "PROJECT", "TASK")) {
                        Box {
                            TextButton(onClick = { showMentionMenu = true }, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("@") }
                            DropdownMenu(expanded = showMentionMenu, onDismissRequest = { showMentionMenu = false }) {
                                employees.filter { it.status == "ACTIVE" }.forEach { employee ->
                                    DropdownMenuItem(
                                        text = { Text(employee.name) },
                                        onClick = {
                                            val prefix = if (draft.isBlank() || draft.last().isWhitespace()) "" else " "
                                            draft += prefix + "@${employee.name} "
                                            showMentionMenu = false
                                        }
                                    )
                                }
                            }
                        }
                    }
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
                                onSendMessage(activeConv, draft, replyToMessage?.id)
                                draft = ""
                                replyToMessage = null
                            }
                        },
                        modifier = Modifier.testTag("chat_send_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send message", tint = MaterialTheme.colorScheme.primary)
                    }
                    }
                }
            }
            if (showTeamReview) {
                val eligibleTeam = members.filter { it.participantType == "EMPLOYEE" && it.membershipStatus == "ACTIVE" }
                    .mapNotNull { member -> employees.firstOrNull { it.id == member.participantId && it.status == "ACTIVE" && it.toolsCsv.split(",").map { it.trim() }.contains("MSG_SEND") } }
                AlertDialog(
                    onDismissRequest = { showTeamReview = false },
                    title = { Text("All-agent quality review") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Selected agents each review the objective independently, then cross-review the team's findings in a second round. Provider usage depends on the number of selected agents.")
                            Text("${selectedTeamIds.size} of ${eligibleTeam.size} eligible agents selected (up to 24 per review)")
                            Column(
                                modifier = Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                eligibleTeam.forEach { employee ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth().clickable {
                                            selectedTeamIds = if (employee.id in selectedTeamIds) selectedTeamIds - employee.id
                                                else if (selectedTeamIds.size < 24) selectedTeamIds + employee.id else selectedTeamIds
                                        }.padding(vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Checkbox(
                                            checked = employee.id in selectedTeamIds,
                                            onCheckedChange = { checked ->
                                                selectedTeamIds = if (checked && selectedTeamIds.size < 12) selectedTeamIds + employee.id
                                                    else selectedTeamIds - employee.id
                                            }
                                        )
                                        Column {
                                            Text(employee.name, style = MaterialTheme.typography.bodyMedium)
                                            Text(employee.jobTitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                            OutlinedTextField(
                                value = teamReviewObjective,
                                onValueChange = { teamReviewObjective = it.take(4_000) },
                                label = { Text("What must the team verify?") },
                                minLines = 3,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text("The review reports disagreements and unverified assumptions. It cannot guarantee perfection or authorize external actions.", style = MaterialTheme.typography.bodySmall)
                        }
                    },
                    confirmButton = {
                        TextButton(
                            enabled = selectedTeamIds.size in 2..24 && teamReviewObjective.isNotBlank(),
                            onClick = {
                                onRequestTeamCollaboration(activeConv.id, selectedTeamIds.toList(), teamReviewObjective)
                                showTeamReview = false
                            }
                        ) { Text("Run two-round review") }
                    },
                    dismissButton = { TextButton(onClick = { showTeamReview = false }) { Text("Cancel") } }
                )
            }
            if (showCollaborate) {
                val eligibleCollaborators = members.filter { it.participantType == "EMPLOYEE" && it.membershipStatus == "ACTIVE" }
                    .mapNotNull { member -> employees.firstOrNull { it.id == member.participantId && it.status == "ACTIVE" && it.toolsCsv.split(",").map { it.trim() }.contains("MSG_SEND") } }
                AlertDialog(
                    onDismissRequest = { showCollaborate = false },
                    title = { Text("AI employee collaboration") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Both employees will generate their own response through their configured AI providers. This does not authorize external actions.")
                            Box {
                                OutlinedButton(onClick = { senderMenuOpen = true }, modifier = Modifier.fillMaxWidth()) {
                                    Text("From: ${eligibleCollaborators.firstOrNull { it.id == collaborationSenderId }?.name ?: "Choose employee"}")
                                }
                                DropdownMenu(expanded = senderMenuOpen, onDismissRequest = { senderMenuOpen = false }) {
                                    eligibleCollaborators.forEach { employee ->
                                        DropdownMenuItem(text = { Text(employee.name) }, onClick = {
                                            collaborationSenderId = employee.id
                                            if (collaborationRecipientId == employee.id) collaborationRecipientId = eligibleCollaborators.firstOrNull { it.id != employee.id }?.id.orEmpty()
                                            senderMenuOpen = false
                                        })
                                    }
                                }
                            }
                            Box {
                                OutlinedButton(onClick = { recipientMenuOpen = true }, modifier = Modifier.fillMaxWidth()) {
                                    Text("To: ${eligibleCollaborators.firstOrNull { it.id == collaborationRecipientId }?.name ?: "Choose colleague"}")
                                }
                                DropdownMenu(expanded = recipientMenuOpen, onDismissRequest = { recipientMenuOpen = false }) {
                                    eligibleCollaborators.filter { it.id != collaborationSenderId }.forEach { employee ->
                                        DropdownMenuItem(text = { Text(employee.name) }, onClick = {
                                            collaborationRecipientId = employee.id
                                            recipientMenuOpen = false
                                        })
                                    }
                                }
                            }
                            OutlinedTextField(
                                value = collaborationObjective,
                                onValueChange = { collaborationObjective = it.take(4_000) },
                                label = { Text("What should they collaborate on?") },
                                minLines = 3,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    },
                    confirmButton = {
                        TextButton(
                            enabled = collaborationSenderId.isNotBlank() && collaborationRecipientId.isNotBlank() &&
                                collaborationSenderId != collaborationRecipientId && collaborationObjective.isNotBlank(),
                            onClick = {
                                onRequestAgentCollaboration(activeConv.id, collaborationSenderId, collaborationRecipientId, collaborationObjective)
                                showCollaborate = false
                            }
                        ) { Text("Start handoff") }
                    },
                    dismissButton = { TextButton(onClick = { showCollaborate = false }) { Text("Cancel") } }
                )
            }
            if (showMembers) {
                AlertDialog(
                    onDismissRequest = { showMembers = false },
                    title = { Text("${activeConv.title} · Members") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (activeConv.conversationType in setOf("GROUP", "DEPARTMENT", "PROJECT", "TASK")) {
                                OutlinedTextField(
                                    value = renameDraft,
                                    onValueChange = { renameDraft = it },
                                    label = { Text("Conversation name") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                TextButton(
                                    onClick = { onRenameConversation(activeConv.id, renameDraft) },
                                    enabled = renameDraft.isNotBlank() && renameDraft != activeConv.title
                                ) { Text("Save name") }
                            }
                            val ownerMembership = members.firstOrNull { it.participantId == CompanySeeder.OWNER_ID }
                            TextButton(
                                onClick = { onToggleMute(activeConv.id, ownerMembership?.isMuted != true) }
                            ) { Text(if (ownerMembership?.isMuted == true) "Unmute notifications" else "Mute notifications") }
                            members.filter { it.membershipStatus == "ACTIVE" }.forEach { member ->
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            if (member.participantType == "OWNER") "Owner" else employees.firstOrNull { it.id == member.participantId }?.name ?: member.participantId,
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                        Text(member.memberRole, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    if (member.participantId != CompanySeeder.OWNER_ID && activeConv.conversationType != "MEETING") {
                                        TextButton(onClick = { onRemoveMember(activeConv.id, member.participantId) }) { Text("Remove") }
                                    }
                                }
                            }
                            if (activeConv.conversationType != "MEETING") {
                                Box {
                                    TextButton(onClick = { showAddMemberMenu = true }) { Text("Add employee") }
                                    DropdownMenu(expanded = showAddMemberMenu, onDismissRequest = { showAddMemberMenu = false }) {
                                        employees.filter { employee ->
                                            employee.status == "ACTIVE" && members.none { it.participantId == employee.id && it.membershipStatus == "ACTIVE" }
                                        }.forEach { employee ->
                                            DropdownMenuItem(
                                                text = { Text(employee.name) },
                                                onClick = {
                                                    onAddMember(activeConv.id, employee.id)
                                                    showAddMemberMenu = false
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    },
                    confirmButton = { TextButton(onClick = { showMembers = false }) { Text("Done") } }
                )
            }
            if (editingMessage != null) {
                AlertDialog(
                    onDismissRequest = { editingMessage = null },
                    title = { Text("Edit message") },
                    text = {
                        OutlinedTextField(value = editDraft, onValueChange = { editDraft = it }, modifier = Modifier.fillMaxWidth(), minLines = 2)
                    },
                    confirmButton = {
                        Button(onClick = {
                            editingMessage?.let { onEditMessage(it.id, editDraft) }
                            editingMessage = null
                        }, enabled = editDraft.isNotBlank()) { Text("Save") }
                    },
                    dismissButton = { TextButton(onClick = { editingMessage = null }) { Text("Cancel") } }
                )
            }
            if (deletingMessage != null) {
                AlertDialog(
                    onDismissRequest = { deletingMessage = null },
                    title = { Text("Delete message?") },
                    text = { Text("The message content will be removed from the conversation view.") },
                    confirmButton = {
                        Button(onClick = {
                            deletingMessage?.let { onDeleteMessage(it.id) }
                            deletingMessage = null
                        }) { Text("Delete") }
                    },
                    dismissButton = { TextButton(onClick = { deletingMessage = null }) { Text("Cancel") } }
                )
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
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { showArchived = !showArchived }) { Text(if (showArchived) "Active" else "Archived") }
                            Button(onClick = { showCreateGroup = true }) { Text("New group") }
                        }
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
            if (search.isNotBlank()) {
                item { Text("Matching messages (${searchMessageResults.size})", style = MaterialTheme.typography.titleSmall) }
                if (searchMessageResults.isEmpty()) {
                    item { Text("No matching messages found.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                } else {
                    items(searchMessageResults, key = { "message-search-${it.id}" }) { message ->
                        Surface(
                            modifier = Modifier.fillMaxWidth().clickable { activeConvId = message.conversationId },
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text("${message.senderName} · ${formatTimeShort(message.timestamp)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                Text(message.body.take(220), style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
            items(filtered, key = { it.id }) { conv ->
                val unreadCount by observeUnreadCount(conv.id).collectAsStateWithLifecycle(initialValue = 0)
                val channelMembers by observeMembers(conv.id).collectAsStateWithLifecycle(initialValue = emptyList())
                val ownerArchived = channelMembers.firstOrNull { it.participantId == CompanySeeder.OWNER_ID }?.isArchived == true
                if (ownerArchived == showArchived) {
                    Surface(
                        modifier = Modifier.fillMaxWidth().clickable { activeConvId = conv.id },
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(conv.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    StatusBadge(conv.conversationType, SardenaTheme.extended.gold)
                                    if (unreadCount > 0 && !ownerArchived) Badge { Text(unreadCount.coerceAtMost(99).toString()) }
                                }
                            }
                            Text(conv.lastMessagePreview.ifBlank { "No messages yet" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                Text(formatTimeShort(conv.lastMessageAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                TextButton(onClick = { onToggleArchive(conv.id, !ownerArchived) }) {
                                    Text(if (ownerArchived) "Unarchive" else "Archive")
                                }
                            }
                        }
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TextButton(onClick = {
                            selectedEmployeeIds = employees.filter { employee ->
                                employee.status == "ACTIVE" &&
                                    employee.toolsCsv.split(",").map { it.trim() }.contains("MSG_SEND")
                            }.map { it.id }.toSet()
                        }) { Text("Select all active agents") }
                        TextButton(onClick = { selectedEmployeeIds = emptySet() }) { Text("Clear") }
                    }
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
