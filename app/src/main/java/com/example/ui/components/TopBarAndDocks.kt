package com.example.ui.components

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.engine.model.*
import com.example.ui.theme.*
import com.example.viewmodel.ActiveModal
import com.example.viewmodel.StudioUiState

@Composable
fun StudioTopBar(
    state: StudioUiState,
    isCompactWidth: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onTogglePlay: () -> Unit,
    onCycleShading: () -> Unit,
    onSaveProject: () -> Unit,
    onOpenOrImport: () -> Unit,
    onOpenSettings: () -> Unit,
    onRenderCapture: () -> Unit,
    onOpenPython: () -> Unit,
    onOpenAddons: () -> Unit,
    onToggleTimeline: () -> Unit,
    onResetCamera: () -> Unit,
    onClearAnnotations: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        // Left Brand Logo
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(end = 6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(Brush.linearGradient(listOf(CobaltPrimary, CyanGlow))),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.ViewInAr,
                    contentDescription = "Studio 3D Logo",
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = "Studio 3D",
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold),
                color = TextPrimary,
                maxLines = 1
            )
            if (!isCompactWidth) {
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "v0.2",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary
                )
            }
        }

        // Center Undo / Redo + Play + Shading Pill
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(StudioPanel.copy(alpha = 0.92f))
                .border(1.dp, StudioBorder, RoundedCornerShape(12.dp))
                .padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onUndo,
                enabled = state.canUndo,
                modifier = Modifier.testTag("undo_button")
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.Undo,
                    contentDescription = "Undo",
                    tint = if (state.canUndo) TextPrimary else TextMuted,
                    modifier = Modifier.size(19.dp)
                )
            }
            IconButton(
                onClick = onRedo,
                enabled = state.canRedo,
                modifier = Modifier.testTag("redo_button")
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.Redo,
                    contentDescription = "Redo",
                    tint = if (state.canRedo) TextPrimary else TextMuted,
                    modifier = Modifier.size(19.dp)
                )
            }
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(20.dp)
                    .background(StudioBorder)
            )
            IconButton(
                onClick = onTogglePlay,
                modifier = Modifier.testTag("play_animation_button")
            ) {
                Icon(
                    if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = if (state.isPlaying) "Pause Animation" else "Play Animation",
                    tint = if (state.isPlaying) CyanGlow else TextPrimary,
                    modifier = Modifier.size(21.dp)
                )
            }
            if (!isCompactWidth) {
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(20.dp)
                        .background(StudioBorder)
                )
                Row(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clickable(onClick = onCycleShading)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                        .testTag("shading_cycle_button"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = when (state.graphics.shadingMode) {
                            ShadingMode.WIREFRAME -> Icons.Outlined.GridOn
                            ShadingMode.SOLID -> Icons.Outlined.Interests
                            ShadingMode.MATERIAL -> Icons.Filled.Contrast
                            ShadingMode.RENDERED -> Icons.Filled.AutoAwesome
                        },
                        contentDescription = "Shading Mode",
                        tint = CyanGlow,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = state.graphics.shadingMode.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = TextPrimary
                    )
                }
            }
        }

        // Right Action Cluster
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (!isCompactWidth) {
                TopIconBox(
                    icon = Icons.Outlined.Save,
                    desc = "Save Project",
                    tag = "save_project_button",
                    onClick = onSaveProject
                )
                TopIconBox(
                    icon = Icons.Outlined.FolderOpen,
                    desc = "Open / Import File",
                    tag = "open_file_button",
                    onClick = onOpenOrImport
                )
            }
            TopIconBox(
                icon = Icons.Outlined.Settings,
                desc = "Graphics & Render Settings",
                tag = "graphics_settings_button",
                onClick = onOpenSettings
            )
            Box {
                TopIconBox(
                    icon = Icons.Filled.MoreVert,
                    desc = "More Tools",
                    tag = "more_menu_button",
                    onClick = { menuExpanded = true }
                )
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    containerColor = StudioPanelElevated
                ) {
                    if (isCompactWidth) {
                        DropdownMenuItem(
                            text = { Text("Shading: ${state.graphics.shadingMode.label}") },
                            leadingIcon = { Icon(Icons.Filled.AutoAwesome, null) },
                            onClick = { onCycleShading(); menuExpanded = false }
                        )
                        DropdownMenuItem(
                            text = { Text("Save Project (.s3d)") },
                            leadingIcon = { Icon(Icons.Outlined.Save, null) },
                            onClick = { onSaveProject(); menuExpanded = false }
                        )
                        DropdownMenuItem(
                            text = { Text("Open / Import File") },
                            leadingIcon = { Icon(Icons.Outlined.FolderOpen, null) },
                            onClick = { onOpenOrImport(); menuExpanded = false }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Render Image (PNG)") },
                        leadingIcon = { Icon(Icons.Outlined.CameraAlt, null, tint = CyanGlow) },
                        onClick = { onRenderCapture(); menuExpanded = false }
                    )
                    DropdownMenuItem(
                        text = { Text("Python (bpy) Console") },
                        leadingIcon = { Icon(Icons.Outlined.Code, null, tint = SculptAccent) },
                        onClick = { onOpenPython(); menuExpanded = false }
                    )
                    DropdownMenuItem(
                        text = { Text("Blender Add-ons (.py)") },
                        leadingIcon = { Icon(Icons.Outlined.Extension, null, tint = RigAccent) },
                        onClick = { onOpenAddons(); menuExpanded = false }
                    )
                    DropdownMenuItem(
                        text = { Text(if (state.showTimeline) "Hide Timeline" else "Show Timeline") },
                        leadingIcon = { Icon(Icons.Outlined.Movie, null) },
                        onClick = { onToggleTimeline(); menuExpanded = false }
                    )
                    DropdownMenuItem(
                        text = { Text("Reset Camera View") },
                        leadingIcon = { Icon(Icons.Outlined.CenterFocusStrong, null) },
                        onClick = { onResetCamera(); menuExpanded = false }
                    )
                    DropdownMenuItem(
                        text = { Text("Clear Annotations / Measures") },
                        leadingIcon = { Icon(Icons.Outlined.CleaningServices, null) },
                        onClick = { onClearAnnotations(); menuExpanded = false }
                    )
                }
            }
        }
    }
}

@Composable
private fun TopIconBox(
    icon: ImageVector,
    desc: String,
    tag: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        color = StudioPanel.copy(alpha = 0.9f),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, StudioBorder),
        modifier = Modifier.testTag(tag)
    ) {
        Box(
            modifier = Modifier.size(48.dp, 40.dp),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = desc,
                tint = TextPrimary,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
fun LeftToolDock(
    state: StudioUiState,
    onSelectTool: (TransformTool) -> Unit,
    onSelectBrush: (SculptBrush) -> Unit,
    onExtrude: () -> Unit,
    onInset: () -> Unit,
    onSubdivide: () -> Unit,
    onAddBone: () -> Unit,
    onResetPose: () -> Unit,
    onToggleOutliner: () -> Unit
) {
    Column(
        modifier = Modifier.padding(start = 10.dp, top = 4.dp, bottom = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier
                .width(66.dp)
                .weight(1f, fill = false)
                .clip(RoundedCornerShape(14.dp))
                .background(StudioPanel.copy(alpha = 0.92f))
                .border(1.dp, StudioBorder, RoundedCornerShape(14.dp))
                .verticalScroll(rememberScrollState())
                .padding(vertical = 6.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            when (state.viewportMode) {
                ViewportMode.SCULPT -> {
                    SculptBrush.entries.forEach { brush ->
                        val icon = when (brush) {
                            SculptBrush.GRAB -> Icons.Filled.PanTool
                            SculptBrush.CLAY -> Icons.Filled.Brush
                            SculptBrush.INFLATE -> Icons.Filled.BubbleChart
                            SculptBrush.SMOOTH -> Icons.Filled.WaterDrop
                            SculptBrush.CREASE -> Icons.Filled.Edit
                        }
                        DockToolItem(
                            icon = icon,
                            label = brush.label,
                            selected = state.sculptBrush == brush,
                            accent = SculptAccent,
                            tag = "brush_${brush.name.lowercase()}",
                            onClick = { onSelectBrush(brush) }
                        )
                    }
                }
                ViewportMode.EDIT -> {
                    DockToolItem(Icons.Filled.CallMade, "Extrude", false, EditAccent, "edit_extrude", onExtrude)
                    DockToolItem(Icons.Filled.CropSquare, "Inset", false, EditAccent, "edit_inset", onInset)
                    DockToolItem(Icons.Filled.Grid4x4, "Subdiv", false, EditAccent, "edit_subdivide", onSubdivide)
                    DockToolItem(Icons.Filled.OpenWith, "Move", state.activeTool == TransformTool.MOVE, CobaltPrimary, "tool_move") {
                        onSelectTool(TransformTool.MOVE)
                    }
                    DockToolItem(Icons.Outlined.NearMe, "Select", state.activeTool == TransformTool.SELECT, CobaltPrimary, "tool_select") {
                        onSelectTool(TransformTool.SELECT)
                    }
                }
                ViewportMode.POSE -> {
                    DockToolItem(Icons.Filled.Sync, "Rotate", state.activeTool == TransformTool.ROTATE, RigAccent, "tool_rotate") {
                        onSelectTool(TransformTool.ROTATE)
                    }
                    DockToolItem(Icons.Filled.OpenWith, "Move", state.activeTool == TransformTool.MOVE, RigAccent, "tool_move") {
                        onSelectTool(TransformTool.MOVE)
                    }
                    DockToolItem(Icons.Filled.AddLink, "+ Bone", false, RigAccent, "rig_add_bone", onAddBone)
                    DockToolItem(Icons.Filled.RestartAlt, "Rest Pose", false, RigAccent, "rig_reset_pose", onResetPose)
                }
                ViewportMode.OBJECT -> {
                    val tools = listOf(
                        Triple(TransformTool.SELECT, Icons.Outlined.NearMe, "Select"),
                        Triple(TransformTool.MOVE, Icons.Filled.OpenWith, "Move"),
                        Triple(TransformTool.ROTATE, Icons.Filled.Sync, "Rotate"),
                        Triple(TransformTool.SCALE, Icons.Filled.ZoomOutMap, "Scale"),
                        Triple(TransformTool.ANNOTATE, Icons.Outlined.Edit, "Annotate"),
                        Triple(TransformTool.MEASURE, Icons.Outlined.Straighten, "Measure")
                    )
                    tools.forEach { (tool, icon, label) ->
                        DockToolItem(
                            icon = icon,
                            label = label,
                            selected = state.activeTool == tool,
                            accent = CobaltPrimary,
                            tag = "tool_${tool.name.lowercase()}",
                            onClick = { onSelectTool(tool) }
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        // Bottom-left menu/outliner button matching reference screenshot
        Surface(
            onClick = onToggleOutliner,
            shape = CircleShape,
            color = StudioPanel.copy(alpha = 0.94f),
            border = BorderStroke(1.dp, StudioBorderBright),
            modifier = Modifier
                .size(48.dp)
                .testTag("toggle_inspector_button")
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Filled.Menu,
                    contentDescription = "Toggle Scene & Properties Panel",
                    tint = TextPrimary,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

@Composable
private fun DockToolItem(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    accent: Color,
    tag: String,
    onClick: () -> Unit
) {
    val bgBrush = if (selected) {
        Brush.verticalGradient(listOf(accent, accent.copy(alpha = 0.72f)))
    } else {
        Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent))
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(10.dp))
            .background(bgBrush)
            .then(
                if (selected) Modifier.border(1.dp, CyanGlow.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
                else Modifier
            )
            .clickable(onClick = onClick)
            .padding(vertical = 7.dp, horizontal = 2.dp)
            .testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (selected) Color.White else TextSecondary,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
            color = if (selected) Color.White else TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun BottomShelf(
    onAddClick: () -> Unit,
    onQuickPrimitive: (String) -> Unit,
    onOpenMaterial: () -> Unit,
    onOpenImport: () -> Unit,
    onOpenExport: () -> Unit,
    onOpenPython: () -> Unit,
    onOpenAddons: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(StudioPanel.copy(alpha = 0.94f))
            .border(1.dp, StudioBorder, RoundedCornerShape(16.dp))
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        // Highlighted + Add Button
        Column(
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(11.dp))
                .background(Brush.verticalGradient(listOf(CobaltBright, CobaltPrimary)))
                .border(1.dp, CyanGlow.copy(alpha = 0.6f), RoundedCornerShape(11.dp))
                .clickable(onClick = onAddClick)
                .padding(horizontal = 13.dp, vertical = 6.dp)
                .testTag("shelf_add_button"),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(Icons.Filled.Add, contentDescription = "Add Object", tint = Color.White, modifier = Modifier.size(22.dp))
            Text("Add", style = MaterialTheme.typography.labelSmall, color = Color.White)
        }

        ShelfItem(Icons.Filled.ViewInAr, "Cube", "shelf_cube") { onQuickPrimitive("Cube") }
        ShelfItem(Icons.Filled.Circle, "Sphere", "shelf_sphere") { onQuickPrimitive("Sphere") }
        ShelfItem(Icons.Filled.BatteryFull, "Cylinder", "shelf_cylinder") { onQuickPrimitive("Cylinder") }
        ShelfItem(Icons.Filled.ChangeHistory, "Cone", "shelf_cone") { onQuickPrimitive("Cone") }
        ShelfItem(Icons.Filled.CropLandscape, "Plane", "shelf_plane") { onQuickPrimitive("Plane") }

        Box(
            modifier = Modifier
                .padding(horizontal = 4.dp)
                .width(1.dp)
                .height(34.dp)
                .background(StudioBorder)
        )

        ShelfItem(Icons.Filled.Tonality, "Material", "shelf_material", onOpenMaterial)
        ShelfItem(Icons.Outlined.Image, "Texture", "shelf_texture", onOpenMaterial)
        ShelfItem(Icons.Outlined.FileDownload, "Import", "shelf_import", onOpenImport)
        ShelfItem(Icons.Outlined.FileUpload, "Export", "shelf_export", onOpenExport)
        ShelfItem(Icons.Outlined.Code, "Python", "shelf_python", onOpenPython)
        ShelfItem(Icons.Outlined.Extension, "Add-ons", "shelf_addons", onOpenAddons)
    }
}

@Composable
private fun ShelfItem(
    icon: ImageVector,
    label: String,
    tag: String,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, contentDescription = label, tint = TextPrimary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.height(3.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = TextSecondary, maxLines = 1)
    }
}
