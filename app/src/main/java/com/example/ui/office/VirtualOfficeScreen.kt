package com.example.ui.office

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import com.example.godot.GodotHQActivity

import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.data.db.*
import com.example.engine.godot.*
import com.example.ui.components.AvatarBadge
import com.example.ui.components.StatusBadge
import com.example.ui.components.parseHexColor
import com.example.ui.theme.SardenaTheme
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import org.json.JSONObject

@Composable
fun VirtualOfficeScreen(
    departments: List<DepartmentEntity>,
    employees: List<EmployeeEntity>,
    officeConfig: OfficeConfigurationEntity?,
    events: List<OfficeEvent>,
    isCompanyPaused: Boolean,
    onUpdateConfig: (renderMode: String, enable3D: Boolean, showLabels: Boolean) -> Unit,
    onMessageEmployee: (EmployeeEntity) -> Unit,
    onCallMeeting: (title: String, agenda: String, participantIds: List<String>) -> Unit,
    modifier: Modifier = Modifier,
    tasks: List<TaskEntity> = emptyList(),
    meetings: List<MeetingEntity> = emptyList(),
    deliverables: List<DeliverableEntity> = emptyList(),
    conversations: List<ConversationEntity> = emptyList(),
    recentMessages: List<MessageEntity> = emptyList(),
    snapshotOverride: OfficeWorldSnapshot? = null,
    bridgeStats: BridgeSyncStats = BridgeSyncStats(),
    bridgeDiagnostics: GodotRuntimeDiagnostics? = null,
    onOpenEmployeeProfile: (EmployeeEntity) -> Unit = {},
    onOpenDepartment: (DepartmentEntity) -> Unit = {},
    onOpenTask: (TaskEntity) -> Unit = {},
    onEndMeeting: ((MeetingEntity) -> Unit)? = null,
    onOfficeVisible: () -> Unit = {},
    onOfficeHidden: () -> Unit = {},
    onResyncOffice: () -> Unit = {},
    onFocusZone: (String) -> Unit = {},
    onFollowEmployee: (String?) -> Unit = {},
    onResetCamera: () -> Unit = {},
    workflows: List<WorkflowEntity> = emptyList(),
    onOpenWorkflow: (WorkflowEntity) -> Unit = {}
) {
    val renderMode = officeConfig?.renderMode ?: "BALANCED"
    val enable3D = officeConfig?.enable3D ?: true
    val showLabels = officeConfig?.showLabels ?: true

    var zoom by remember { mutableFloatStateOf(1.0f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    var yawDeg by remember { mutableFloatStateOf(30f) }
    var showHierarchy by remember { mutableStateOf(false) }
    var showMinimap by remember { mutableStateOf(true) }
    var selectedEmployeeId by remember { mutableStateOf<String?>(null) }
    var selectedZoneId by remember { mutableStateOf<String?>(null) }
    var followEmployeeId by remember { mutableStateOf<String?>(null) }
    var selectedMeetingId by remember { mutableStateOf<String?>(null) }
    var selectedWorkflowId by remember { mutableStateOf<String?>(null) }
    var showBridgeDialog by remember { mutableStateOf(false) }
    var isLifecycleResumed by remember { mutableStateOf(true) }

    // Lifecycle-aware pause/resume so rendering throttles immediately when hidden/backgrounded
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        onOfficeVisible()
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    isLifecycleResumed = true
                    onOfficeVisible()
                }
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    isLifecycleResumed = false
                    onOfficeHidden()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            onOfficeHidden()
        }
    }

    // Build authoritative world snapshot from real Room state (zero hardcoded zones/employees!)
    val snapshot = remember(snapshotOverride, departments, employees, tasks, meetings, deliverables, conversations, recentMessages, officeConfig, isCompanyPaused, zoom) {
        snapshotOverride ?: OfficeStateMapper.buildSnapshot(
            company = CompanyEntity("primary", "Sardena OPS", "", "", "", isPaused = isCompanyPaused),
            departments = departments,
            employees = employees,
            tasks = tasks,
            meetings = meetings,
            deliverables = deliverables,
            officeConfig = officeConfig,
            cameraZoom = zoom,
            conversations = conversations,
            recentMessages = recentMessages
        )
    }

    val officeContext = LocalContext.current
    LaunchedEffect(snapshot, events) {
        officeContext.sendBroadcast(
            Intent(GodotHQActivity.ACTION_SYNC_SNAPSHOT)
                .setPackage(officeContext.packageName)
                .putExtra(GodotHQActivity.EXTRA_SYNC_PAYLOAD, snapshot.toSnapshotJson())
        )
        events.takeLast(32).forEach { event ->
            officeContext.sendBroadcast(
                Intent(GodotHQActivity.ACTION_SYNC_EVENT)
                    .setPackage(officeContext.packageName)
                    .putExtra(GodotHQActivity.EXTRA_SYNC_PAYLOAD, event.toBridgeJson())
            )
        }
    }

    val currentWorkflows by rememberUpdatedState(workflows)
    val godotSelectionReceiver = remember(officeContext) {
        object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                val payload = intent?.getStringExtra(GodotHQActivity.EXTRA_SYNC_PAYLOAD) ?: return
                val action = runCatching { JSONObject(payload) }.getOrNull() ?: return
                when (action.optString("action").uppercase()) {
                    "SELECT_EMPLOYEE" -> {
                        val id = action.optString("employeeId")
                        if (employees.any { it.id == id }) selectedEmployeeId = id
                    }
                    "SELECT_MEETING" -> {
                        val id = action.optString("meetingId")
                        if (meetings.any { it.id == id }) selectedMeetingId = id
                    }
                    "SELECT_DEPARTMENT" -> {
                        val id = action.optString("departmentId")
                        departments.firstOrNull { it.id == id }?.let(onOpenDepartment)
                    }
                    "SELECT_WORKFLOW" -> {
                        val id = action.optString("workflowId")
                        if (currentWorkflows.any { it.id == id }) selectedWorkflowId = id
                    }
                    "RENDER_ERROR" -> showBridgeDialog = true
                }
            }
        }
    }
    DisposableEffect(officeContext, godotSelectionReceiver) {
        ContextCompat.registerReceiver(
            officeContext,
            godotSelectionReceiver,
            IntentFilter(GodotHQActivity.ACTION_GODOT_INTENT),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        onDispose { officeContext.unregisterReceiver(godotSelectionReceiver) }
    }

    val activeWorkingCount = remember(snapshot.avatars) {
        snapshot.avatars.count {
            it.animationState in setOf(AvatarAnimationState.TYPING, AvatarAnimationState.READING, AvatarAnimationState.THINKING)
        }
    }

    val pulseValue = if (enable3D && isLifecycleResumed) {
        val pulseTransition = rememberInfiniteTransition(label = "office_pulse")
        pulseTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(if (renderMode == "PERFORMANCE") 2200 else 1300, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "pulse_val"
        ).value
    } else {
        0f
    }

    val avatarScreenCache = remember { mutableStateMapOf<String, Offset>() }
    val zoneCenterCache = remember { mutableStateMapOf<String, Offset>() }

    fun sendGodotCameraCommand(command: String, targetId: String = "") {
        officeContext.sendBroadcast(
            Intent(GodotHQActivity.ACTION_CAMERA_COMMAND)
                .setPackage(officeContext.packageName)
                .putExtra(GodotHQActivity.EXTRA_SYNC_PAYLOAD, "{}")
                .putExtra("com.example.godot.CAMERA_ACTION", command)
                .putExtra("com.example.godot.CAMERA_TARGET", targetId)
        )
    }

    fun focusOnZone(zoneId: String) {
        sendGodotCameraCommand("FOCUS_ZONE", zoneId)
        selectedZoneId = zoneId
        followEmployeeId = null
        onFocusZone(zoneId)
        val z = snapshot.zones.firstOrNull { it.id == zoneId } ?: return
        zoom = 1.45f
        val worldCx = snapshot.worldWidth / 2f
        val worldCy = snapshot.worldHeight / 2f
        val dx = (z.gx + z.gw / 2f) - worldCx
        val dy = (z.gy + z.gh / 2f) - worldCy
        panOffset = Offset(-dx * 32f, -dy * 18f)
    }

    fun resetCameraView() {
        zoom = 1.0f
        yawDeg = 30f
        panOffset = Offset.Zero
        followEmployeeId = null
        selectedZoneId = null
        onFollowEmployee(null)
        onResetCamera()
        sendGodotCameraCommand("RESET")
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Honest Engine Status & Controls Header
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 1.dp,
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Virtual Headquarters", style = MaterialTheme.typography.titleLarge)
                        val availLabel = when (bridgeDiagnostics?.availability) {
                            GodotBridgeAvailability.ACTIVE -> "Godot 4.x Engine ACTIVE • Live sync"
                            GodotBridgeAvailability.READY_AAR_PRESENT -> "Godot 4.x runtime & HQ assets ready • Launch 3D"
                            GodotBridgeAvailability.FAILED_FALLBACK -> "Godot runtime fallback • Native HQ active"
                            else -> "Native Interactive HQ Fallback • Godot 4.x host available"
                        }
                        Text(
                            availLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (bridgeDiagnostics?.availability == GodotBridgeAvailability.ACTIVE) SardenaTheme.extended.emerald else SardenaTheme.extended.gold,
                            modifier = Modifier.clickable { showBridgeDialog = true }.testTag("office_engine_status")
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (isCompanyPaused) {
                            StatusBadge("STOPPED", SardenaTheme.extended.crimson)
                        } else {
                            StatusBadge("$activeWorkingCount WORKING", SardenaTheme.extended.emerald)
                        }
                        IconButton(
                            onClick = { showBridgeDialog = true },
                            modifier = Modifier.testTag("office_diagnostics_button")
                        ) {
                            Icon(Icons.Filled.Info, contentDescription = "Bridge diagnostics", tint = SardenaTheme.extended.gold)
                        }
                    }
                }

                // Controls Strip: Render presets, Labels, Hierarchy, Minimap, Mode, Reset
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf("PERFORMANCE", "BALANCED", "HIGH_QUALITY").forEach { mode ->
                        FilterChip(
                            selected = renderMode == mode,
                            onClick = { onUpdateConfig(mode, enable3D, showLabels) },
                            label = { Text(mode.replace("_", " ").lowercase().replaceFirstChar { it.uppercase() }) },
                            modifier = Modifier.testTag("office_mode_$mode")
                        )
                    }
                    FilterChip(
                        selected = showLabels,
                        onClick = { onUpdateConfig(renderMode, enable3D, !showLabels) },
                        label = { Text("Labels") },
                        leadingIcon = { Icon(Icons.Filled.Label, contentDescription = null, modifier = Modifier.size(16.dp)) }
                    )
                    FilterChip(
                        selected = showHierarchy,
                        onClick = { showHierarchy = !showHierarchy },
                        label = { Text("Hierarchy") },
                        leadingIcon = { Icon(Icons.Filled.AccountTree, contentDescription = null, modifier = Modifier.size(16.dp)) }
                    )
                    FilterChip(
                        selected = showMinimap,
                        onClick = { showMinimap = !showMinimap },
                        label = { Text("Minimap") }
                    )
                    FilterChip(
                        selected = enable3D,
                        onClick = { onUpdateConfig(renderMode, !enable3D, showLabels) },
                        label = { Text(if (enable3D) "HQ Map" else "List Fallback") },
                        modifier = Modifier.testTag("office_fallback_toggle")
                    )
                    OutlinedButton(
                        onClick = { resetCameraView() },
                        modifier = Modifier.testTag("office_reset_camera")
                    ) {
                        Icon(Icons.Filled.CenterFocusStrong, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Overview")
                    }
                    val hqContext = LocalContext.current
                    OutlinedButton(
                        onClick = {
                            val runtimeAvailable = bridgeDiagnostics?.availability in setOf(
                                GodotBridgeAvailability.READY_AAR_PRESENT,
                                GodotBridgeAvailability.ACTIVE
                            )
                            if (runtimeAvailable) {
                                val launch = Intent(hqContext, GodotHQActivity::class.java)
                                    .putExtra(GodotHQActivity.EXTRA_INITIAL_SNAPSHOT, snapshot.toSnapshotJson())
                                hqContext.startActivity(launch)
                            } else {
                                showBridgeDialog = true
                            }
                        },
                        modifier = Modifier.testTag("office_open_immersive_hq")
                    ) {
                        Icon(Icons.Filled.ViewInAr, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Immersive 3D HQ")
                    }
                }

                // Dynamic Department Quick-Focus Chips (zero hardcoded departments!)
                if (enable3D && snapshot.zones.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        snapshot.zones.filter { it.zoneType != "SHARED_ARCHITECTURAL" || it.id == "EXEC_SUITE" }.forEach { z ->
                            AssistChip(
                                onClick = { focusOnZone(z.id) },
                                label = {
                                    Text(
                                        z.title.take(14) + if (z.activeMeetingId != null) " •" else "",
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                },
                                leadingIcon = if (z.isPaused) {
                                    { Icon(Icons.Filled.Pause, contentDescription = null, modifier = Modifier.size(14.dp)) }
                                } else null
                            )
                        }
                    }
                }
            }
        }

        // Live HQ & Workflow Status Card Strip (visible before/without Godot AAR)
        val runningWorkflows = remember(workflows) {
            workflows.filter { it.status in setOf("RUNNING", "READY", "WAITING", "PAUSED", "BLOCKED") }
        }
        val bridgeReady = bridgeDiagnostics?.availability in setOf(
            GodotBridgeAvailability.READY_AAR_PRESENT,
            GodotBridgeAvailability.ACTIVE
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .testTag("office_live_status_strip"),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clickable(enabled = workflows.isNotEmpty()) {
                        selectedWorkflowId = runningWorkflows.firstOrNull()?.id ?: workflows.firstOrNull()?.id
                    }
                    .testTag("office_workflow_status_card"),
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(
                    1.dp,
                    if (runningWorkflows.isNotEmpty()) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                    else MaterialTheme.colorScheme.outlineVariant
                )
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Filled.AccountTree, contentDescription = null, modifier = Modifier.size(16.dp), tint = SardenaTheme.extended.gold)
                    Column {
                        Text(
                            "${runningWorkflows.size} active / ${workflows.size} workflows",
                            style = MaterialTheme.typography.labelMedium
                        )
                        val headline = runningWorkflows.firstOrNull()?.title?.take(22) ?: "Tap to inspect workflows"
                        Text(headline, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            Surface(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clickable { showBridgeDialog = true }
                    .testTag("office_bridge_status_card"),
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(
                    1.dp,
                    if (bridgeReady) SardenaTheme.extended.emerald.copy(alpha = 0.5f)
                    else MaterialTheme.colorScheme.outlineVariant
                )
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        if (bridgeReady) Icons.Filled.CheckCircle else Icons.Filled.Info,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = if (bridgeReady) SardenaTheme.extended.emerald else SardenaTheme.extended.amber
                    )
                    Column {
                        Text(
                            if (bridgeReady) "Godot HQ Ready" else "Compose Fallback Active",
                            style = MaterialTheme.typography.labelMedium
                        )
                        Text(
                            "seq #${snapshot.sequenceNumber} • ${events.size} event(s)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            OutlinedButton(
                onClick = {
                    officeContext.sendBroadcast(
                        Intent(GodotHQActivity.ACTION_QUERY_READY).setPackage(officeContext.packageName)
                    )
                    onResyncOffice()
                },
                modifier = Modifier.heightIn(min = 48.dp).testTag("office_query_ready_button")
            ) {
                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Query Ready", style = MaterialTheme.typography.labelSmall)
            }
        }

        if (!enable3D) {
            // Accessible Non-3D Operational Fallback List — always reflects real Room records
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth().testTag("office_list_fallback"),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    Text(
                        "Native List Fallback Active — ${snapshot.zones.size} zones • ${snapshot.avatars.size} staff",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                items(snapshot.zones, key = { it.id }) { zone ->
                    val occupants = snapshot.avatars.filter { it.zoneId == zone.id }
                    if (occupants.isNotEmpty() || zone.zoneType == "DEPARTMENT" || zone.activeMeetingId != null) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (zone.activeMeetingId != null) selectedMeetingId = zone.activeMeetingId
                                    else zone.departmentId?.let { did -> departments.firstOrNull { it.id == did }?.let(onOpenDepartment) }
                                },
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, if (zone.isPaused) SardenaTheme.extended.crimson.copy(0.45f) else MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(zone.title + if (zone.isPaused) " [PAUSED]" else "", style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            "${occupants.size} staff • ${occupants.count { it.animationState in setOf(AvatarAnimationState.TYPING, AvatarAnimationState.READING, AvatarAnimationState.THINKING) }} executing",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    if (zone.activeMeetingId != null) {
                                        StatusBadge("MEETING", SardenaTheme.extended.gold)
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                                    occupants.forEach { a ->
                                        AssistChip(
                                            onClick = { selectedEmployeeId = a.employeeId },
                                            label = { Text("${a.avatarInitials} • ${a.animationState.name.lowercase().replace('_', ' ')}", style = MaterialTheme.typography.labelSmall) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            // Interactive Native Isometric HQ Fallback Canvas
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Brush.radialGradient(listOf(Color(0xFF1A1530), Color(0xFF0A0812))))
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, gestureZoom, gestureRotation ->
                            zoom = (zoom * gestureZoom).coerceIn(0.45f, 4.0f)
                            panOffset += pan
                            yawDeg = (yawDeg + gestureRotation).coerceIn(-180f, 180f)
                        }
                    }
                    .pointerInput(snapshot.avatars, snapshot.activeMeetings) {
                        detectTapGestures { tap ->
                            val hitAvatar = avatarScreenCache.entries
                                .minByOrNull { hypot(it.value.x - tap.x, it.value.y - tap.y) }
                                ?.takeIf { hypot(it.value.x - tap.x, it.value.y - tap.y) < 54f }
                            if (hitAvatar != null) {
                                selectedEmployeeId = hitAvatar.key
                                return@detectTapGestures
                            }
                            val hitZone = zoneCenterCache.entries
                                .minByOrNull { hypot(it.value.x - tap.x, it.value.y - tap.y) }
                                ?.takeIf { hypot(it.value.x - tap.x, it.value.y - tap.y) < 92f }
                            if (hitZone != null) {
                                val z = snapshot.zones.firstOrNull { it.id == hitZone.key }
                                if (z?.activeMeetingId != null) {
                                    selectedMeetingId = z.activeMeetingId
                                } else if (z != null) {
                                    selectedZoneId = z.id
                                    onFocusZone(z.id)
                                }
                            }
                        }
                    }
                    .testTag("virtual_office_canvas")
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val worldCx = snapshot.worldWidth / 2f
                    val worldCy = snapshot.worldHeight / 2f
                    val baseSpan = maxOf(snapshot.worldWidth, snapshot.worldHeight).coerceAtLeast(8f)
                    val unit = (minOf(size.width, size.height) / (baseSpan * 1.15f)) * zoom
                    val rad = Math.toRadians(yawDeg.toDouble())
                    val cosA = cos(rad).toFloat()
                    val sinA = sin(rad).toFloat()

                    val followedAvatar = followEmployeeId?.let { fid -> snapshot.avatars.firstOrNull { it.employeeId == fid } }
                    val followShiftX = followedAvatar?.let { (it.gx - worldCx) * cosA - (it.gy - worldCy) * sinA } ?: 0f
                    val followShiftY = followedAvatar?.let { ((it.gx - worldCx) * sinA + (it.gy - worldCy) * cosA) * 0.56f } ?: 0f

                    val cx = size.width / 2f + panOffset.x - followShiftX * unit
                    val cy = size.height * 0.44f + panOffset.y - followShiftY * unit

                    fun project(gx: Float, gy: Float, gz: Float = 0f): Offset {
                        val px = gx - worldCx
                        val py = gy - worldCy
                        val rx = px * cosA - py * sinA
                        val ry = px * sinA + py * cosA
                        return Offset(cx + rx * unit, cy + (ry * 0.56f - gz) * unit)
                    }

                    // Architectural obsidian plinth
                    val plinth = Path().apply {
                        val a = project(-0.4f, -0.4f, -0.22f)
                        val b = project(snapshot.worldWidth + 0.4f, -0.4f, -0.22f)
                        val c = project(snapshot.worldWidth + 0.4f, snapshot.worldHeight + 0.4f, -0.22f)
                        val d = project(-0.4f, snapshot.worldHeight + 0.4f, -0.22f)
                        moveTo(a.x, a.y); lineTo(b.x, b.y); lineTo(c.x, c.y); lineTo(d.x, d.y); close()
                    }
                    drawPath(plinth, Color(0xFF100E1B))
                    drawPath(plinth, Color(0xFF2B2542), style = Stroke(width = 2f))

                    // Draw dynamic zones
                    zoneCenterCache.clear()
                    snapshot.zones.forEach { z ->
                        val accent = parseHexColor(z.accentHex)
                        val isSelected = selectedZoneId == z.id
                        val hasMeeting = z.activeMeetingId != null
                        val p0 = project(z.gx, z.gy, 0f)
                        val p1 = project(z.gx + z.gw, z.gy, 0f)
                        val p2 = project(z.gx + z.gw, z.gy + z.gh, 0f)
                        val p3 = project(z.gx, z.gy + z.gh, 0f)

                        val floor = Path().apply {
                            moveTo(p0.x, p0.y); lineTo(p1.x, p1.y); lineTo(p2.x, p2.y); lineTo(p3.x, p3.y); close()
                        }
                        val fillAlpha = when {
                            z.isPaused || snapshot.isCompanyPaused -> 0.06f
                            hasMeeting -> 0.22f
                            isSelected -> 0.24f
                            else -> 0.11f
                        }
                        drawPath(floor, accent.copy(alpha = fillAlpha))
                        drawPath(
                            floor,
                            (if (hasMeeting) Color(0xFFD4AF63) else accent).copy(alpha = if (isSelected || hasMeeting) 0.9f else 0.42f),
                            style = Stroke(width = if (isSelected || hasMeeting) 2.8f else 1.4f)
                        )

                        // Extruded glass walls on BALANCED / HIGH_QUALITY
                        if (renderMode != "PERFORMANCE" && (z.zoneType == "MEETING_ROOM" || z.id == "EXEC_SUITE")) {
                            val h = 0.34f
                            val w0 = project(z.gx, z.gy, h)
                            val w1 = project(z.gx + z.gw, z.gy, h)
                            val wall = Path().apply {
                                moveTo(p0.x, p0.y); lineTo(p1.x, p1.y); lineTo(w1.x, w1.y); lineTo(w0.x, w0.y); close()
                            }
                            drawPath(wall, accent.copy(alpha = 0.16f))
                            drawLine(accent.copy(alpha = 0.6f), w0, w1, strokeWidth = 1.6f)
                        }

                        // Desk / conference table silhouette
                        val center = project(z.gx + z.gw / 2f, z.gy + z.gh * 0.46f, 0.05f)
                        zoneCenterCache[z.id] = center
                        drawRoundRect(
                            color = Color(0xFF28223C),
                            topLeft = Offset(center.x - unit * 0.44f, center.y - unit * 0.13f),
                            size = Size(unit * 0.88f, unit * 0.24f),
                            cornerRadius = CornerRadius(5f, 5f)
                        )

                        // Native fallback room dressing: monitor, seating and indoor greenery.
                        val monitor = project(z.gx + z.gw * 0.50f, z.gy + z.gh * 0.34f, 0.22f)
                        drawRoundRect(
                            color = Color(0xFF111827),
                            topLeft = Offset(monitor.x - unit * 0.12f, monitor.y - unit * 0.09f),
                            size = Size(unit * 0.24f, unit * 0.16f),
                            cornerRadius = CornerRadius(3f)
                        )
                        drawRoundRect(
                            color = Color(0xFF347A9B).copy(alpha = 0.85f),
                            topLeft = Offset(monitor.x - unit * 0.095f, monitor.y - unit * 0.065f),
                            size = Size(unit * 0.19f, unit * 0.105f),
                            cornerRadius = CornerRadius(2f)
                        )
                        val chair = project(z.gx + z.gw * 0.50f, z.gy + z.gh * 0.70f, 0.02f)
                        drawCircle(Color(0xFF514765), radius = unit * 0.105f, center = chair)
                        listOf(
                            project(z.gx + 0.24f, z.gy + z.gh - 0.22f, 0.04f),
                            project(z.gx + z.gw - 0.24f, z.gy + 0.22f, 0.04f)
                        ).forEach { plant ->
                            drawCircle(Color(0xFF173F32), radius = unit * 0.13f, center = plant)
                            drawCircle(Color(0xFF43A47B), radius = unit * 0.075f, center = Offset(plant.x, plant.y - unit * 0.07f))
                        }

                        if (showLabels) {
                            val labelPt = project(z.gx + z.gw / 2f, z.gy + 0.24f, 0.38f)
                            val titleText = z.title.uppercase() + when {
                                z.isPaused -> " [PAUSED]"
                                hasMeeting -> " • LIVE"
                                else -> ""
                            }
                            drawContext.canvas.nativeCanvas.drawText(
                                titleText,
                                labelPt.x,
                                labelPt.y,
                                android.graphics.Paint().apply {
                                    color = if (z.isPaused) android.graphics.Color.argb(220, 237, 94, 116)
                                    else if (hasMeeting) android.graphics.Color.argb(245, 212, 175, 99)
                                    else android.graphics.Color.argb(215, 232, 226, 250)
                                    textSize = (unit * 0.22f).coerceIn(12f, 22f)
                                    textAlign = android.graphics.Paint.Align.CENTER
                                    isAntiAlias = true
                                    isFakeBoldText = true
                                }
                            )
                        }
                    }

                    // Hierarchy reporting lines (optional toggle)
                    if (showHierarchy) {
                        val avatarMap = snapshot.avatars.associateBy { it.employeeId }
                        val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
                        snapshot.hierarchyLinks.forEach { link ->
                            val emp = avatarMap[link.employeeId] ?: return@forEach
                            val mgr = avatarMap[link.managerId] ?: return@forEach
                            drawLine(
                                color = Color(0xFFD4AF63).copy(alpha = 0.35f),
                                start = project(emp.gx, emp.gy, 0.14f),
                                end = project(mgr.gx, mgr.gy, 0.14f),
                                strokeWidth = 1.5f,
                                pathEffect = dash
                            )
                        }
                    }

                    // Real collaboration lines for active meetings / shared project tasks
                    if (renderMode != "PERFORMANCE") {
                        val avatarMap = snapshot.avatars.associateBy { it.employeeId }
                        snapshot.collaborationLinks.forEach { c ->
                            val a = avatarMap[c.fromEmployeeId] ?: return@forEach
                            val b = avatarMap[c.toEmployeeId] ?: return@forEach
                            drawLine(
                                color = Color(0xFF8B6CFF).copy(alpha = if (c.meetingId != null) 0.55f else 0.28f),
                                start = project(a.gx, a.gy, 0.12f),
                                end = project(b.gx, b.gy, 0.12f),
                                strokeWidth = if (c.meetingId != null) 2.2f else 1.3f
                            )
                        }
                    }

                    // Render live employee avatars strictly from OfficeWorldSnapshot
                    avatarScreenCache.clear()
                    snapshot.avatars.forEachIndexed avatarLoop@{ avatarIndex, a ->
                        // Visual-only low-amplitude roaming for available staff in the native fallback.
                        // This does not change the authoritative employee state or assigned zone.
                        val ambient = enable3D && !snapshot.isCompanyPaused && a.animationState == AvatarAnimationState.IDLE
                        val roamPhase = pulseValue * (2f * Math.PI.toFloat()) + avatarIndex * 1.7f
                        val visualGx = if (ambient) a.gx + sin(roamPhase) * 0.28f else a.gx
                        val visualGy = if (ambient) a.gy + cos(roamPhase) * 0.18f else a.gy
                        val pt = project(visualGx, visualGy, 0.12f)
                        // Simple frustum culling
                        if (pt.x < -80f || pt.x > size.width + 80f || pt.y < -80f || pt.y > size.height + 80f) {
                            return@avatarLoop
                        }
                        avatarScreenCache[a.employeeId] = pt

                        val col = parseHexColor(a.avatarColorHex)
                        val stateColor = when (a.animationState) {
                            AvatarAnimationState.TYPING,
                            AvatarAnimationState.READING,
                            AvatarAnimationState.THINKING -> Color(0xFF8B6CFF)
                            AvatarAnimationState.ATTENDING_MEETING,
                            AvatarAnimationState.PRESENTING,
                            AvatarAnimationState.COLLABORATING,
                            AvatarAnimationState.TALKING -> Color(0xFFD4AF63)
                            AvatarAnimationState.CELEBRATING -> Color(0xFF43C9A3)
                            AvatarAnimationState.WAITING -> Color(0xFFE6A94C)
                            AvatarAnimationState.PAUSED,
                            AvatarAnimationState.SUSPENDED -> Color(0xFF6B657F)
                            else -> Color(0xFF43C9A3)
                        }

                        val isAnimated = a.animationState in setOf(
                            AvatarAnimationState.TYPING,
                            AvatarAnimationState.PRESENTING,
                            AvatarAnimationState.ATTENDING_MEETING,
                            AvatarAnimationState.CELEBRATING,
                            AvatarAnimationState.WAITING
                        )
                        val auraRadius = unit * (0.22f + if (isAnimated && a.lodTier != OfficeLodTier.MARKER) pulseValue * 0.12f else 0f)
                        drawCircle(stateColor.copy(alpha = 0.28f), radius = auraRadius, center = pt)
                        drawCircle(
                            if (followEmployeeId == a.employeeId) Color(0xFFD4AF63) else stateColor,
                            radius = unit * 0.16f,
                            center = pt,
                            style = Stroke(width = if (followEmployeeId == a.employeeId) 3.2f else 2f)
                        )

                        if (a.lodTier != OfficeLodTier.MARKER) {
                            val bob = if (a.animationState == AvatarAnimationState.CELEBRATING) pulseValue * unit * 0.14f else 0f
                            val bodyTop = Offset(pt.x, pt.y - unit * 0.26f - bob)
                            val headPt = Offset(pt.x, pt.y - unit * 0.42f - bob)
                            drawRoundRect(
                                color = col,
                                topLeft = Offset(bodyTop.x - unit * 0.10f, bodyTop.y),
                                size = Size(unit * 0.20f, unit * 0.26f),
                                cornerRadius = CornerRadius(6f, 6f)
                            )
                            drawCircle(Color(0xFFF3EBDF), radius = unit * 0.09f, center = headPt)
                            if (a.seniority in setOf("OWNER", "C_LEVEL")) {
                                drawCircle(Color(0xFFD4AF63), radius = unit * 0.036f, center = Offset(headPt.x, headPt.y - unit * 0.11f))
                            }
                        } else {
                            drawCircle(col, radius = unit * 0.10f, center = pt)
                        }

                        if (showLabels && zoom > 0.72f && a.lodTier != OfficeLodTier.MARKER) {
                            drawContext.canvas.nativeCanvas.drawText(
                                a.avatarInitials,
                                pt.x,
                                pt.y + unit * 0.29f,
                                android.graphics.Paint().apply {
                                    color = android.graphics.Color.WHITE
                                    textSize = (unit * 0.18f).coerceIn(10f, 19f)
                                    textAlign = android.graphics.Paint.Align.CENTER
                                    isAntiAlias = true
                                    isFakeBoldText = true
                                }
                            )
                        }
                    }
                }

                // Floating Interactive Minimap (top-right)
                if (showMinimap) {
                    OfficeMinimap(
                        snapshot = snapshot,
                        selectedZoneId = selectedZoneId,
                        onSelectZone = { focusOnZone(it) },
                        modifier = Modifier.align(Alignment.TopEnd).padding(12.dp)
                    )
                }

                // Camera movement is gesture-driven; the old Orbit slider bar is intentionally removed.
                // A compact zoom control stays available without covering the office floor.
                Surface(
                    modifier = Modifier.align(Alignment.BottomEnd).padding(14.dp),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.94f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { yawDeg -= 15f }) {
                            Icon(Icons.Filled.RotateLeft, contentDescription = "Rotate camera left")
                        }
                        IconButton(onClick = { zoom = (zoom - 0.2f).coerceAtLeast(0.45f) }) {
                            Icon(Icons.Filled.ZoomOut, contentDescription = "Zoom out")
                        }
                        Text(
                            "${(zoom * 100).toInt()}%",
                            style = MaterialTheme.typography.labelMedium,
                            color = SardenaTheme.extended.gold
                        )
                        IconButton(onClick = { zoom = (zoom + 0.2f).coerceAtMost(4.0f) }) {
                            Icon(Icons.Filled.ZoomIn, contentDescription = "Zoom in")
                        }
                        IconButton(onClick = { yawDeg += 15f }) {
                            Icon(Icons.Filled.RotateRight, contentDescription = "Rotate camera right")
                        }
                        IconButton(onClick = { resetCameraView() }) {
                            Icon(Icons.Filled.CenterFocusStrong, contentDescription = "Reset camera")
                        }
                    }
                }

            }
        }
    }

    // Selected Employee Rich Inspection Dialog
    selectedEmployeeId?.let { empId ->
        val emp = employees.firstOrNull { it.id == empId } ?: return@let
        val avatar = snapshot.avatars.firstOrNull { it.employeeId == empId }
        val dept = departments.firstOrNull { it.id == emp.departmentId }
        val mgr = employees.firstOrNull { it.id == emp.managerId }
        val activeTask = avatar?.activeTaskId?.let { tid -> tasks.firstOrNull { it.id == tid } }
        EmployeeInspectionDialog(
            employee = emp,
            avatar = avatar,
            department = dept,
            manager = mgr,
            activeTask = activeTask,
            isFollowing = followEmployeeId == emp.id,
            onDismiss = { selectedEmployeeId = null },
            onToggleFollow = {
                val next = if (followEmployeeId == emp.id) null else emp.id
                followEmployeeId = next
                onFollowEmployee(next)
                sendGodotCameraCommand("FOLLOW_EMPLOYEE", next.orEmpty())
                selectedEmployeeId = null
            },
            onMessage = {
                selectedEmployeeId = null
                onMessageEmployee(emp)
            },
            onOpenProfile = {
                selectedEmployeeId = null
                onOpenEmployeeProfile(emp)
            },
            onOpenDepartment = {
                selectedEmployeeId = null
                dept?.let(onOpenDepartment)
            },
            onOpenTask = { task ->
                selectedEmployeeId = null
                onOpenTask(task)
            }
        )
    }

    // Selected Meeting Inspection Dialog
    selectedMeetingId?.let { mtgId ->
        val mtg = meetings.firstOrNull { it.id == mtgId } ?: return@let
        MeetingInspectionDialog(
            meeting = mtg,
            employees = employees,
            onDismiss = { selectedMeetingId = null },
            onEndMeeting = onEndMeeting
        )
    }

    // Selected Workflow Inspection Dialog (from SELECT_WORKFLOW or live status card)
    selectedWorkflowId?.let { wfId ->
        val wf = workflows.firstOrNull { it.id == wfId } ?: return@let
        AlertDialog(
            onDismissRequest = { selectedWorkflowId = null },
            title = { Text(wf.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusBadge(wf.status, if (wf.status == "COMPLETED") SardenaTheme.extended.emerald else SardenaTheme.extended.gold)
                    Text(wf.objective, style = MaterialTheme.typography.bodySmall)
                    Text(
                        "Workflow ID: ${wf.id} • Priority: ${wf.priority}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        selectedWorkflowId = null
                        onOpenWorkflow(wf)
                    },
                    modifier = Modifier.testTag("workflow_dialog_open_ops_button")
                ) {
                    Text("Open Operations")
                }
            },
            dismissButton = {
                TextButton(onClick = { selectedWorkflowId = null }) { Text("Close") }
            }
        )
    }

    // Honest Bridge Diagnostics Dialog
    if (showBridgeDialog) {
        BridgeDiagnosticsDialog(
            diagnostics = bridgeDiagnostics,
            stats = bridgeStats,
            zoneCount = snapshot.zones.size,
            avatarCount = snapshot.avatars.size,
            onResync = onResyncOffice,
            onDismiss = { showBridgeDialog = false }
        )
    }
}
