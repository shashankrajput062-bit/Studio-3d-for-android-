package com.example.ui.components

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.engine.model.*
import com.example.ui.theme.*
import com.example.viewmodel.StudioUiState
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun ViewportOverlayHud(
    state: StudioUiState,
    isCompactWidth: Boolean,
    onSetMode: (ViewportMode) -> Unit,
    onSnapView: (String) -> Unit,
    onSculptRadiusChange: (Float) -> Unit,
    onSculptStrengthChange: (Float) -> Unit,
    onSetFrame: (Int) -> Unit,
    onInsertKeyframe: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier.fillMaxSize().padding(10.dp)) {
        // Top-Left: Dynamic 3D Axis Triad (X, Y, Z)
        AxisTriadOverlay(
            yawDeg = state.camera.yawDeg,
            pitchDeg = state.camera.pitchDeg,
            modifier = Modifier
                .align(Alignment.TopStart)
                .size(72.dp)
                .clickable { onSnapView("Iso") }
        )

        // Top-Center: Mode Switcher Pill (Object / Edit / Sculpt / Pose)
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .clip(RoundedCornerShape(14.dp))
                .background(StudioPanel.copy(alpha = 0.9f))
                .border(1.dp, StudioBorder, RoundedCornerShape(14.dp))
                .horizontalScroll(rememberScrollState())
                .padding(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ViewportMode.entries.forEach { mode ->
                val selected = state.viewportMode == mode
                val icon = when (mode) {
                    ViewportMode.OBJECT -> Icons.Filled.ViewInAr
                    ViewportMode.EDIT -> Icons.Filled.Build
                    ViewportMode.SCULPT -> Icons.Filled.Brush
                    ViewportMode.POSE -> Icons.Filled.Add
                }
                Row(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(11.dp))
                        .background(
                            if (selected) Brush.horizontalGradient(listOf(CobaltPrimary, CobaltBright))
                            else Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
                        )
                        .then(
                            if (selected) Modifier.border(1.dp, CyanGlow.copy(alpha = 0.6f), RoundedCornerShape(11.dp))
                            else Modifier
                        )
                        .clickable { onSetMode(mode) }
                        .padding(horizontal = if (isCompactWidth) 10.dp else 14.dp, vertical = 7.dp)
                        .testTag("mode_${mode.name.lowercase()}"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = mode.label,
                        tint = if (selected) Color.White else TextSecondary,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (isCompactWidth) mode.label.substringBefore(" ") else mode.label,
                        style = MaterialTheme.typography.titleSmall.copy(fontSize = 11.5.sp),
                        color = if (selected) Color.White else TextSecondary
                    )
                }
            }
        }

        // Top-Right: Interactive ViewCube (Top / Front / Right)
        ViewCubeWidget(
            onSnapView = onSnapView,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = if (isCompactWidth) 46.dp else 4.dp)
        )

        // Bottom-Left: FPS | Verts | Tris Telemetry Chip
        Row(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .clip(RoundedCornerShape(10.dp))
                .background(StudioPanel.copy(alpha = 0.85f))
                .border(1.dp, StudioBorder, RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .testTag("viewport_stats_hud"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("FPS: ${state.stats.fps}", style = MaterialTheme.typography.labelSmall, color = TextPrimary)
            Text("|", style = MaterialTheme.typography.labelSmall, color = StudioBorderBright)
            Text("Verts: ${state.stats.vertices}", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            Text("|", style = MaterialTheme.typography.labelSmall, color = StudioBorderBright)
            Text("Tris: ${state.stats.triangles}", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        }

        // Context-Sensitive Bottom-Right/Center Micro Controls (Sculpt sliders or Timeline)
        Column(
            modifier = Modifier.align(Alignment.BottomEnd),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (state.viewportMode == ViewportMode.SCULPT) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(StudioPanel.copy(alpha = 0.9f))
                        .border(1.dp, SculptAccent.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Radius", style = MaterialTheme.typography.labelSmall, color = SculptAccent)
                    Slider(
                        value = state.sculptRadius,
                        onValueChange = onSculptRadiusChange,
                        valueRange = 0.15f..1.8f,
                        modifier = Modifier.width(80.dp)
                    )
                    Text("Str", style = MaterialTheme.typography.labelSmall, color = SculptAccent)
                    Slider(
                        value = state.sculptStrength,
                        onValueChange = onSculptStrengthChange,
                        valueRange = 0.1f..1.0f,
                        modifier = Modifier.width(80.dp)
                    )
                }
            }

            if (state.showTimeline) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(StudioPanel.copy(alpha = 0.92f))
                        .border(1.dp, StudioBorderBright, RoundedCornerShape(12.dp))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "F ${state.currentFrame}/${state.maxFrame}",
                        style = MaterialTheme.typography.labelSmall,
                        color = CyanGlow
                    )
                    Slider(
                        value = state.currentFrame.toFloat(),
                        onValueChange = { onSetFrame(it.toInt()) },
                        valueRange = 1f..state.maxFrame.toFloat(),
                        modifier = Modifier.width(120.dp)
                    )
                    IconButton(onClick = onInsertKeyframe, modifier = Modifier.testTag("insert_keyframe_btn")) {
                        Icon(Icons.Filled.Key, contentDescription = "Insert Keyframe", tint = SculptAccent, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun AxisTriadOverlay(
    yawDeg: Float,
    pitchDeg: Float,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width * 0.45f
            val cy = size.height * 0.55f
            val len = size.minDimension * 0.34f
            val yaw = Math.toRadians(yawDeg.toDouble()).toFloat()
            val pitch = Math.toRadians(pitchDeg.toDouble()).toFloat()

            fun projectAxis(ax: Float, ay: Float, az: Float): Offset {
                // Rotate by -yaw around Y, then +pitch around X
                val rx = ax * cos(yaw) - az * sin(yaw)
                val rz = ax * sin(yaw) + az * cos(yaw)
                val ry = ay * cos(pitch) - rz * sin(pitch)
                return Offset(cx + rx * len, cy - ry * len)
            }

            val px = projectAxis(1f, 0f, 0f)
            val py = projectAxis(0f, 1f, 0f)
            val pz = projectAxis(0f, 0f, 1f)

            drawAxisArrow(Offset(cx, cy), px, AxisX)
            drawAxisArrow(Offset(cx, cy), py, AxisY)
            drawAxisArrow(Offset(cx, cy), pz, AxisZ)
            drawCircle(TextPrimary, radius = 3.dp.toPx(), center = Offset(cx, cy))
        }
    }
}

private fun DrawScope.drawAxisArrow(start: Offset, end: Offset, color: Color) {
    drawLine(color = color, start = start, end = end, strokeWidth = 2.4.dp.toPx(), cap = StrokeCap.Round)
    drawCircle(color = color, radius = 3.5.dp.toPx(), center = end)
}

@Composable
private fun ViewCubeWidget(
    onSnapView: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(StudioPanel.copy(alpha = 0.85f))
            .border(1.dp, StudioBorderBright, RoundedCornerShape(10.dp))
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "Top",
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold),
            color = TextPrimary,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .clickable { onSnapView("Top") }
                .padding(horizontal = 10.dp, vertical = 3.dp)
                .testTag("viewcube_top")
        )
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "Front",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                color = CyanGlow,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(StudioSurfaceHighlight)
                    .clickable { onSnapView("Front") }
                    .padding(horizontal = 6.dp, vertical = 5.dp)
                    .testTag("viewcube_front")
            )
            Text(
                text = "Right",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                color = TextSecondary,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(StudioPanelElevated)
                    .clickable { onSnapView("Right") }
                    .padding(horizontal = 6.dp, vertical = 5.dp)
                    .testTag("viewcube_right")
            )
        }
    }
}
