package com.example.ui.office

import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.db.DepartmentEntity
import com.example.data.db.EmployeeEntity
import com.example.data.db.OfficeConfigurationEntity
import com.example.engine.godot.OfficeEvent
import com.example.ui.components.AvatarBadge
import com.example.ui.components.StatusBadge
import com.example.ui.components.StatusBadgeForState
import com.example.ui.components.parseHexColor
import com.example.ui.theme.SardenaTheme
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private data class OfficeZoneSpec(
    val id: String,
    val title: String,
    val gx: Float,
    val gy: Float,
    val gw: Float,
    val gh: Float,
    val accentHex: String
)

private val HQ_ZONES = listOf(
    OfficeZoneSpec("EXEC_SUITE", "Executive Suite", 0.0f, 0.0f, 3.0f, 2.2f, "#D4AF63"),
    OfficeZoneSpec("CONFERENCE", "Conference Room", 3.3f, 0.0f, 2.7f, 2.2f, "#B5A0FF"),
    OfficeZoneSpec("PRESENTATION", "Presentation Hall", 6.3f, 0.0f, 2.7f, 2.2f, "#8B6CFF"),
    OfficeZoneSpec("OPERATIONS", "Operations", 0.0f, 2.5f, 2.8f, 2.1f, "#8B6CFF"),
    OfficeZoneSpec("FINANCE", "Finance", 3.1f, 2.5f, 2.8f, 2.1f, "#43C9A3"),
    OfficeZoneSpec("TECH", "Technology", 6.2f, 2.5f, 2.8f, 2.1f, "#66A6F5"),
    OfficeZoneSpec("MARKETING", "Marketing", 0.0f, 4.9f, 2.1f, 2.0f, "#E6A94C"),
    OfficeZoneSpec("SALES", "Sales", 2.3f, 4.9f, 2.1f, 2.0f, "#D47BFF"),
    OfficeZoneSpec("RESEARCH", "Research", 4.6f, 4.9f, 2.1f, 2.0f, "#A98CFF"),
    OfficeZoneSpec("LEGAL", "Legal", 6.9f, 4.9f, 2.1f, 2.0f, "#ED5E74"),
    OfficeZoneSpec("HR", "People & HR", 0.0f, 7.2f, 2.9f, 1.7f, "#5CCAD4"),
    OfficeZoneSpec("RECEPTION", "Reception", 3.2f, 7.2f, 2.6f, 1.7f, "#D4AF63"),
    OfficeZoneSpec("LOUNGE", "Exec Lounge", 6.1f, 7.2f, 2.9f, 1.7f, "#8B6CFF")
)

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
    modifier: Modifier = Modifier
) {
    val renderMode = officeConfig?.renderMode ?: "BALANCED"
    val enable3D = officeConfig?.enable3D ?: true
    val showLabels = officeConfig?.showLabels ?: true

    var zoom by remember { mutableFloatStateOf(1.0f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    var yawDeg by remember { mutableFloatStateOf(32f) }
    var selectedEmployee by remember { mutableStateOf<EmployeeEntity?>(null) }
    var selectedZoneId by remember { mutableStateOf<String?>(null) }
    var followEmployeeId by remember { mutableStateOf<String?>(null) }

    val pulseTransition = rememberInfiniteTransition(label = "office_pulse")
    val pulse by pulseTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(if (renderMode == "PERFORMANCE") 2200 else 1300, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_val"
    )

    // Map employees dynamically to room positions
    val avatarPositions = remember(employees) {
        val grouped = employees.groupBy { it.currentZone }
        val positions = mutableMapOf<String, Pair<Float, Float>>()
        grouped.forEach { (zoneId, group) ->
            val zone = HQ_ZONES.firstOrNull { it.id.equals(zoneId, ignoreCase = true) }
                ?: HQ_ZONES.first { it.id == "OPERATIONS" }
            val cols = 3
            group.forEachIndexed { idx, emp ->
                val r = idx / cols
                val c = idx % cols
                val px = zone.gx + 0.45f + (c * ((zone.gw - 0.9f) / (cols - 1).coerceAtLeast(1)))
                val py = zone.gy + 0.72f + (r * 0.58f).coerceAtMost(zone.gh - 0.9f)
                positions[emp.id] = px to py
            }
        }
        positions
    }

    val screenPosCache = remember { mutableStateMapOf<String, Offset>() }

    Column(modifier = modifier.fillMaxSize()) {
        // Honest Engine Status & Controls Strip
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 1.dp,
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Virtual Headquarters", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "Native Isometric Engine • Godot 4.x module ready (AAR not bundled)",
                            style = MaterialTheme.typography.labelSmall,
                            color = SardenaTheme.extended.gold
                        )
                    }
                    if (isCompanyPaused) {
                        StatusBadge("STOPPED", SardenaTheme.extended.crimson)
                    } else {
                        StatusBadge("${employees.count { it.status == "WORKING" }} WORKING", SardenaTheme.extended.emerald)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf("PERFORMANCE", "BALANCED", "HIGH_QUALITY").forEach { mode ->
                        FilterChip(
                            selected = renderMode == mode,
                            onClick = { onUpdateConfig(mode, enable3D, showLabels) },
                            label = { Text(mode.replace("_", " ").lowercase().replaceFirstChar { it.uppercase() }) }
                        )
                    }
                    FilterChip(
                        selected = showLabels,
                        onClick = { onUpdateConfig(renderMode, enable3D, !showLabels) },
                        label = { Text("Labels") },
                        leadingIcon = { Icon(Icons.Filled.Label, contentDescription = null, modifier = Modifier.size(16.dp)) }
                    )
                    FilterChip(
                        selected = enable3D,
                        onClick = { onUpdateConfig(renderMode, !enable3D, showLabels) },
                        label = { Text(if (enable3D) "3D On" else "List Fallback") }
                    )
                    OutlinedButton(
                        onClick = {
                            zoom = 1.0f
                            panOffset = Offset.Zero
                            yawDeg = 32f
                            followEmployeeId = null
                            selectedZoneId = null
                        },
                        modifier = Modifier.testTag("office_reset_camera")
                    ) {
                        Icon(Icons.Filled.CenterFocusStrong, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Overview")
                    }
                }
            }
        }

        if (!enable3D) {
            // Non-3D Accessible Operational Fallback View
            Column(
                modifier = Modifier.weight(1f).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "3D Rendering Disabled — Live Zone Status",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                HQ_ZONES.filter { z -> employees.any { it.currentZone.equals(z.id, true) } }.forEach { zone ->
                    val staff = employees.filter { it.currentZone.equals(zone.id, true) }
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column {
                                Text(zone.title, style = MaterialTheme.typography.titleSmall)
                                Text("${staff.size} staff • ${staff.count { it.status == "WORKING" }} working", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy((-6).dp)) {
                                staff.take(4).forEach { emp ->
                                    AvatarBadge(emp.avatarInitials, emp.avatarColorHex, size = 30.dp)
                                }
                            }
                        }
                    }
                }
            }
        } else {
            // Interactive Isometric 3D Canvas Headquarters
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(
                        Brush.radialGradient(
                            listOf(Color(0xFF1A1530), Color(0xFF0A0812))
                        )
                    )
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, gestureZoom, _ ->
                            zoom = (zoom * gestureZoom).coerceIn(0.65f, 2.6f)
                            panOffset += pan
                        }
                    }
                    .pointerInput(employees) {
                        detectTapGestures { tap ->
                            // Hit test closest avatar within 44px
                            val hitEmp = screenPosCache.entries
                                .minByOrNull { hypot(it.value.x - tap.x, it.value.y - tap.y) }
                                ?.takeIf { hypot(it.value.x - tap.x, it.value.y - tap.y) < 52f }
                                ?.let { entry -> employees.firstOrNull { it.id == entry.key } }
                            if (hitEmp != null) {
                                selectedEmployee = hitEmp
                            }
                        }
                    }
                    .testTag("virtual_office_canvas")
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val cx = size.width / 2f + panOffset.x
                    val cy = size.height * 0.2f + panOffset.y
                    val unit = (minOf(size.width, size.height) / 10.6f) * zoom
                    val rad = Math.toRadians(yawDeg.toDouble())
                    val cosA = cos(rad).toFloat()
                    val sinA = sin(rad).toFloat()

                    // Project grid (gx, gy, elevation z) into isometric screen coords
                    fun project(gx: Float, gy: Float, gz: Float = 0f): Offset {
                        val px = gx - 4.5f
                        val py = gy - 4.45f
                        val rx = px * cosA - py * sinA
                        val ry = px * sinA + py * cosA
                        val sx = cx + rx * unit
                        val sy = cy + (ry * 0.56f - gz) * unit + size.height * 0.28f
                        return Offset(sx, sy)
                    }

                    // Follow employee smooth centering adjustment
                    if (followEmployeeId != null) {
                        avatarPositions[followEmployeeId]?.let { (fx, fy) ->
                            val fPos = project(fx, fy)
                            drawCircle(
                                color = Color(0xFFD4AF63).copy(alpha = 0.25f),
                                radius = unit * 0.55f,
                                center = fPos,
                                style = Stroke(width = 2.5f)
                            )
                        }
                    }

                    // Base architectural plinth shadow
                    val plinthPath = Path().apply {
                        val a = project(-0.35f, -0.35f, -0.25f)
                        val b = project(9.35f, -0.35f, -0.25f)
                        val c = project(9.35f, 9.25f, -0.25f)
                        val d = project(-0.35f, 9.25f, -0.25f)
                        moveTo(a.x, a.y); lineTo(b.x, b.y); lineTo(c.x, c.y); lineTo(d.x, d.y); close()
                    }
                    drawPath(plinthPath, Color(0xFF100E1B))
                    drawPath(plinthPath, Color(0xFF2B2542), style = Stroke(width = 2f))

                    // Subtle grid lines in BALANCED / HIGH_QUALITY modes
                    if (renderMode != "PERFORMANCE") {
                        for (i in 0..9) {
                            drawLine(Color(0xFF1E1930), project(i.toFloat(), 0f), project(i.toFloat(), 8.9f), strokeWidth = 1f)
                            drawLine(Color(0xFF1E1930), project(0f, i.toFloat()), project(9f, i.toFloat()), strokeWidth = 1f)
                        }
                    }

                    // Draw Room Zones with extruded translucent glass walls
                    HQ_ZONES.forEach { z ->
                        val accent = parseHexColor(z.accentHex)
                        val isSelected = selectedZoneId == z.id
                        val p0 = project(z.gx, z.gy, 0f)
                        val p1 = project(z.gx + z.gw, z.gy, 0f)
                        val p2 = project(z.gx + z.gw, z.gy + z.gh, 0f)
                        val p3 = project(z.gx, z.gy + z.gh, 0f)

                        val floor = Path().apply {
                            moveTo(p0.x, p0.y); lineTo(p1.x, p1.y); lineTo(p2.x, p2.y); lineTo(p3.x, p3.y); close()
                        }
                        drawPath(floor, accent.copy(alpha = if (isSelected) 0.24f else 0.11f))
                        drawPath(floor, accent.copy(alpha = if (isSelected) 0.9f else 0.42f), style = Stroke(width = if (isSelected) 3f else 1.5f))

                        // Raised glass back wall on HIGH_QUALITY / BALANCED
                        if (renderMode != "PERFORMANCE") {
                            val h = 0.28f
                            val w0 = project(z.gx, z.gy, h)
                            val w1 = project(z.gx + z.gw, z.gy, h)
                            val backWall = Path().apply {
                                moveTo(p0.x, p0.y); lineTo(p1.x, p1.y); lineTo(w1.x, w1.y); lineTo(w0.x, w0.y); close()
                            }
                            drawPath(backWall, accent.copy(alpha = 0.16f))
                            drawLine(accent.copy(alpha = 0.55f), w0, w1, strokeWidth = 1.5f)
                        }

                        // Desk / Conference table silhouette inside room
                        val center = project(z.gx + z.gw / 2f, z.gy + z.gh * 0.48f, 0.06f)
                        drawRoundRect(
                            color = Color(0xFF28223C),
                            topLeft = Offset(center.x - unit * 0.45f, center.y - unit * 0.15f),
                            size = Size(unit * 0.9f, unit * 0.28f),
                            cornerRadius = CornerRadius(6f, 6f)
                        )

                        // Zone label
                        if (showLabels) {
                            val labelPt = project(z.gx + z.gw / 2f, z.gy + 0.22f, 0.34f)
                            drawContext.canvas.nativeCanvas.drawText(
                                z.title.uppercase(),
                                labelPt.x,
                                labelPt.y,
                                android.graphics.Paint().apply {
                                    color = android.graphics.Color.argb(210, 232, 226, 250)
                                    textSize = (unit * 0.22f).coerceIn(14f, 24f)
                                    textAlign = android.graphics.Paint.Align.CENTER
                                    isAntiAlias = true
                                    isFakeBoldText = true
                                }
                            )
                        }
                    }

                    // Draw live Employee Avatars positioned by real state
                    screenPosCache.clear()
                    employees.forEach { emp ->
                        val (gx, gy) = avatarPositions[emp.id] ?: (4.5f to 4.5f)
                        val pt = project(gx, gy, 0.12f)
                        screenPosCache[emp.id] = pt
                        val col = parseHexColor(emp.avatarColorHex)
                        val stateColor = when (emp.status) {
                            "WORKING" -> Color(0xFF8B6CFF)
                            "MEETING" -> Color(0xFFD4AF63)
                            "NEEDS_APPROVAL" -> Color(0xFFE6A94C)
                            "FAILED" -> Color(0xFFED5E74)
                            "SUSPENDED" -> Color(0xFF6B657F)
                            else -> Color(0xFF43C9A3)
                        }

                        // Ground activity aura ring
                        val auraRadius = unit * (0.24f + if (emp.status in listOf("WORKING", "MEETING", "NEEDS_APPROVAL")) pulse * 0.14f else 0f)
                        drawCircle(stateColor.copy(alpha = 0.28f), radius = auraRadius, center = pt)
                        drawCircle(stateColor, radius = unit * 0.16f, center = pt, style = Stroke(width = 2.2f))

                        // Stylized professional humanoid torso + head silhouette
                        val bodyTop = Offset(pt.x, pt.y - unit * 0.26f)
                        val headPt = Offset(pt.x, pt.y - unit * 0.42f)
                        drawRoundRect(
                            color = col,
                            topLeft = Offset(bodyTop.x - unit * 0.10f, bodyTop.y),
                            size = Size(unit * 0.20f, unit * 0.26f),
                            cornerRadius = CornerRadius(6f, 6f)
                        )
                        drawCircle(Color(0xFFF3EBDF), radius = unit * 0.09f, center = headPt)
                        // Gold crown marker for Owner / CEO
                        if (emp.seniority in listOf("OWNER", "C_LEVEL")) {
                            drawCircle(Color(0xFFD4AF63), radius = unit * 0.036f, center = Offset(headPt.x, headPt.y - unit * 0.11f))
                        }

                        if (showLabels && zoom > 0.8f) {
                            drawContext.canvas.nativeCanvas.drawText(
                                emp.avatarInitials,
                                pt.x,
                                pt.y + unit * 0.29f,
                                android.graphics.Paint().apply {
                                    color = android.graphics.Color.WHITE
                                    textSize = (unit * 0.18f).coerceIn(11f, 20f)
                                    textAlign = android.graphics.Paint.Align.CENTER
                                    isAntiAlias = true
                                    isFakeBoldText = true
                                }
                            )
                        }
                    }
                }

                // Floating Minimap / Zone Quick-Jump + Camera Rotation
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(12.dp),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.92f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Orbit", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Slider(
                                value = yawDeg,
                                onValueChange = { yawDeg = it },
                                valueRange = -20f..65f,
                                modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                            )
                            Text("${(zoom * 100).toInt()}%", style = MaterialTheme.typography.labelMedium, color = SardenaTheme.extended.gold)
                        }

                        // Real event ticker
                        val latestEvent = events.firstOrNull()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                                Box(Modifier.size(8.dp).clip(CircleShape).background(SardenaTheme.extended.emerald))
                                Text(
                                    latestEvent?.let { "${it.type.name.replace("EMPLOYEE_", "")}: ${it.label}" }
                                        ?: "Tap any avatar to inspect • Pinch & drag to navigate",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1
                                )
                            }
                            TextButton(
                                onClick = {
                                    val cSuite = employees.filter { it.seniority in listOf("C_LEVEL", "DIRECTOR") }.map { it.id }
                                    onCallMeeting("Executive Sync", "Align active priorities and blockers.", cSuite)
                                }
                            ) {
                                Text("Call Sync", color = SardenaTheme.extended.gold)
                            }
                        }
                    }
                }
            }
        }
    }

    // Selected Employee Quick Inspection Dialog
    selectedEmployee?.let { emp ->
        val deptName = departments.firstOrNull { it.id == emp.departmentId }?.name ?: "Department"
        AlertDialog(
            onDismissRequest = { selectedEmployee = null },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    AvatarBadge(emp.avatarInitials, emp.avatarColorHex, size = 44.dp)
                    Column {
                        Text(emp.name, style = MaterialTheme.typography.titleLarge)
                        Text("${emp.jobTitle} • $deptName", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusBadgeForState(emp.status)
                    Text("Zone: ${emp.currentZone}", style = MaterialTheme.typography.labelMedium)
                    Text("Activity: ${emp.currentActivity}", style = MaterialTheme.typography.bodyMedium)
                    Text("Completed: ${emp.tasksCompleted} • Failed: ${emp.tasksFailed}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Model: ${emp.modelId}", style = MaterialTheme.typography.labelSmall, color = SardenaTheme.extended.gold)
                }
            },
            confirmButton = {
                Button(onClick = {
                    selectedEmployee = null
                    onMessageEmployee(emp)
                }) {
                    Text("Message")
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = {
                        followEmployeeId = if (followEmployeeId == emp.id) null else emp.id
                        selectedEmployee = null
                    }) {
                        Text(if (followEmployeeId == emp.id) "Unfollow" else "Follow")
                    }
                    TextButton(onClick = { selectedEmployee = null }) { Text("Close") }
                }
            }
        )
    }
}
