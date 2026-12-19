package com.example.ui.office

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.engine.godot.AvatarAnimationState
import com.example.engine.godot.OfficeWorldSnapshot
import com.example.ui.components.parseHexColor

/**
 * Interactive minimap / floor overview rendered from the live OfficeWorldSnapshot.
 * Tapping any zone focuses the camera on that zone immediately.
 */
@Composable
fun OfficeMinimap(
    snapshot: OfficeWorldSnapshot,
    selectedZoneId: String?,
    onSelectZone: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.size(width = 132.dp, height = 96.dp).testTag("office_minimap"),
        shape = RoundedCornerShape(10.dp),
        color = Color(0xFF0E0B18).copy(alpha = 0.90f),
        border = BorderStroke(1.dp, Color(0xFF3E355C))
    ) {
        Column(modifier = Modifier.padding(6.dp)) {
            Text(
                "MINIMAP",
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFFD4AF63)
            )
            Spacer(Modifier.height(2.dp))
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(snapshot.zones) {
                        detectTapGestures { tap ->
                            val sx = size.width / snapshot.worldWidth.coerceAtLeast(1f)
                            val sy = size.height / snapshot.worldHeight.coerceAtLeast(1f)
                            val gx = tap.x / sx
                            val gy = tap.y / sy
                            snapshot.zones.firstOrNull { z ->
                                gx >= z.gx && gx <= z.gx + z.gw && gy >= z.gy && gy <= z.gy + z.gh
                            }?.let { onSelectZone(it.id) }
                        }
                    }
            ) {
                val sx = size.width / snapshot.worldWidth.coerceAtLeast(1f)
                val sy = size.height / snapshot.worldHeight.coerceAtLeast(1f)
                snapshot.zones.forEach { z ->
                    val accent = parseHexColor(z.accentHex)
                    val isSel = z.id == selectedZoneId
                    drawRoundRect(
                        color = accent.copy(alpha = if (isSel) 0.45f else if (z.isPaused) 0.08f else 0.18f),
                        topLeft = Offset(z.gx * sx, z.gy * sy),
                        size = Size((z.gw * sx).coerceAtLeast(2f), (z.gh * sy).coerceAtLeast(2f)),
                        cornerRadius = CornerRadius(2f, 2f)
                    )
                    if (isSel || z.activeMeetingId != null) {
                        drawRoundRect(
                            color = if (z.activeMeetingId != null) Color(0xFFD4AF63) else accent,
                            topLeft = Offset(z.gx * sx, z.gy * sy),
                            size = Size((z.gw * sx).coerceAtLeast(2f), (z.gh * sy).coerceAtLeast(2f)),
                            cornerRadius = CornerRadius(2f, 2f),
                            style = Stroke(width = 1.5f)
                        )
                    }
                }
                snapshot.avatars.forEach { a ->
                    val dotColor = when (a.animationState) {
                        AvatarAnimationState.TYPING,
                        AvatarAnimationState.READING,
                        AvatarAnimationState.THINKING -> Color(0xFF8B6CFF)
                        AvatarAnimationState.ATTENDING_MEETING,
                        AvatarAnimationState.PRESENTING,
                        AvatarAnimationState.COLLABORATING -> Color(0xFFD4AF63)
                        AvatarAnimationState.CELEBRATING -> Color(0xFF43C9A3)
                        AvatarAnimationState.WAITING -> Color(0xFFE6A94C)
                        AvatarAnimationState.PAUSED,
                        AvatarAnimationState.SUSPENDED -> Color(0xFF6B657F)
                        else -> Color(0xFF9DE5CE)
                    }
                    drawCircle(
                        color = dotColor,
                        radius = 2.6f,
                        center = Offset(a.gx * sx, a.gy * sy)
                    )
                }
            }
        }
    }
}
