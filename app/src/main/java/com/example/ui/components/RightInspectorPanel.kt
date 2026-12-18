package com.example.ui.components

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.engine.math.Vec3
import com.example.engine.model.*
import com.example.ui.theme.*
import com.example.viewmodel.ActiveModal
import com.example.viewmodel.StudioUiState
import java.util.Locale

@Composable
fun RightInspectorPanel(
    state: StudioUiState,
    onSelectObject: (String) -> Unit,
    onToggleVisibility: (String) -> Unit,
    onDuplicateObject: (String) -> Unit,
    onDeleteObject: (String) -> Unit,
    onAddClick: () -> Unit,
    onRenameSelected: (String) -> Unit,
    onUpdateTransform: (Vec3, Vec3, Vec3) -> Unit,
    onOpenModal: (ActiveModal) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxHeight()
            .padding(end = 10.dp, top = 4.dp, bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // 1. Scene Collection Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.42f)
                .clip(RoundedCornerShape(14.dp))
                .background(StudioPanel.copy(alpha = 0.94f))
                .border(1.dp, StudioBorder, RoundedCornerShape(14.dp))
                .padding(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Scene Collection",
                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 13.sp),
                        color = TextPrimary
                    )
                    Spacer(Modifier.width(4.dp))
                    Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(16.dp))
                }
                IconButton(
                    onClick = onAddClick,
                    modifier = Modifier.testTag("outliner_add_btn")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = "Add to Scene", tint = TextPrimary, modifier = Modifier.size(18.dp))
                }
            }

            HorizontalDivider(color = StudioBorder, modifier = Modifier.padding(vertical = 4.dp))

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                state.objects.forEach { obj ->
                    OutlinerRow(
                        obj = obj,
                        selected = obj.id == state.selectedObjectId,
                        onSelect = { onSelectObject(obj.id) },
                        onToggleVisibility = { onToggleVisibility(obj.id) },
                        onDuplicate = { onDuplicateObject(obj.id) },
                        onDelete = { onDeleteObject(obj.id) }
                    )
                }
            }
        }

        // 2. Object Properties Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.58f)
                .clip(RoundedCornerShape(14.dp))
                .background(StudioPanel.copy(alpha = 0.94f))
                .border(1.dp, StudioBorder, RoundedCornerShape(14.dp))
                .padding(10.dp)
                .verticalScroll(rememberScrollState())
        ) {
            val sel = state.selectedObject
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.ViewInAr, contentDescription = null, tint = CyanGlow, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "Object Properties",
                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 13.sp),
                        color = TextPrimary
                    )
                }
                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(16.dp))
            }

            Spacer(Modifier.height(8.dp))

            if (sel == null) {
                Box(modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                    Text("Tap an object in the viewport or outliner.", style = MaterialTheme.typography.bodySmall, color = TextMuted)
                }
            } else {
                var editingName by remember(sel.id) { mutableStateOf(false) }
                var draftName by remember(sel.id, sel.name) { mutableStateOf(sel.name) }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Name", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    if (editingName) {
                        OutlinedTextField(
                            value = draftName,
                            onValueChange = { draftName = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall.copy(color = TextPrimary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = {
                                if (draftName.isNotBlank()) onRenameSelected(draftName.trim())
                                editingName = false
                            }),
                            modifier = Modifier.width(132.dp)
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .width(132.dp)
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(8.dp))
                                .background(StudioBg)
                                .border(1.dp, StudioBorder, RoundedCornerShape(8.dp))
                                .clickable { editingName = true }
                                .padding(horizontal = 10.dp, vertical = 7.dp)
                        ) {
                            Text(sel.name, style = MaterialTheme.typography.bodySmall, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))

                var transformExpanded by remember { mutableStateOf(true) }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .clickable { transformExpanded = !transformExpanded }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            if (transformExpanded) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = TextSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Transform", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                    }
                    Text("Drag or Tap", style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp), color = TextMuted)
                }

                if (transformExpanded) {
                    TransformAxisGroup(
                        title = "Location",
                        vec = sel.location,
                        suffix = "",
                        step = 0.03f,
                        onVecChange = { onUpdateTransform(it, sel.rotationDeg, sel.scale) }
                    )
                    Spacer(Modifier.height(6.dp))
                    TransformAxisGroup(
                        title = "Rotation",
                        vec = sel.rotationDeg,
                        suffix = "°",
                        step = 0.8f,
                        onVecChange = { onUpdateTransform(sel.location, it, sel.scale) }
                    )
                    Spacer(Modifier.height(6.dp))
                    TransformAxisGroup(
                        title = "Scale",
                        vec = sel.scale,
                        suffix = "",
                        step = 0.02f,
                        minVal = 0.05f,
                        onVecChange = { onUpdateTransform(sel.location, sel.rotationDeg, it) }
                    )
                }

                Spacer(Modifier.height(8.dp))
                HorizontalDivider(color = StudioBorder)
                Spacer(Modifier.height(4.dp))

                // Material Row
                InspectorActionRow(
                    icon = Icons.Filled.Circle,
                    iconTint = Color(sel.material.baseColorArgb),
                    label = "Material",
                    badge = sel.material.texturePattern.label,
                    tag = "inspector_material_row",
                    onClick = { onOpenModal(ActiveModal.MATERIAL_EDITOR) }
                )

                // Modifiers Row
                InspectorActionRow(
                    icon = Icons.Filled.Build,
                    iconTint = CyanGlow,
                    label = "Modifiers",
                    badge = if (sel.modifiers.isEmpty()) "None" else "${sel.modifiers.size} active",
                    tag = "inspector_modifiers_row",
                    onClick = { onOpenModal(ActiveModal.MODIFIERS_PANEL) }
                )

                // Rigging Row
                InspectorActionRow(
                    icon = Icons.Filled.AccountTree,
                    iconTint = RigAccent,
                    label = "Rigging / Bones",
                    badge = when {
                        sel.type == SceneObjectType.ARMATURE -> "${sel.bones.size} bones"
                        sel.boundArmatureId != null -> "Skinned"
                        else -> "Unbound"
                    },
                    tag = "inspector_rigging_row",
                    onClick = { onOpenModal(ActiveModal.RIGGING_PANEL) }
                )
            }
        }
    }
}

@Composable
private fun OutlinerRow(
    obj: SceneObject,
    selected: Boolean,
    onSelect: () -> Unit,
    onToggleVisibility: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }
    val bg = if (selected) CobaltPrimary else Color.Transparent

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .clickable(onClick = onSelect)
            .padding(horizontal = 4.dp, vertical = 2.dp)
            .testTag("outliner_item_${obj.name}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onToggleVisibility) {
            Icon(
                imageVector = if (obj.visible) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                contentDescription = "Toggle Visibility",
                tint = if (selected) Color.White else if (obj.visible) TextSecondary else TextMuted,
                modifier = Modifier.size(16.dp)
            )
        }
        Icon(
            imageVector = when (obj.type) {
                SceneObjectType.MESH -> Icons.Filled.ViewInAr
                SceneObjectType.CAMERA -> Icons.Outlined.Videocam
                SceneObjectType.LIGHT -> Icons.Outlined.WbSunny
                SceneObjectType.ARMATURE -> Icons.Filled.AccountTree
            },
            contentDescription = null,
            tint = when {
                selected -> Color.White
                obj.type == SceneObjectType.LIGHT -> SculptAccent
                obj.type == SceneObjectType.ARMATURE -> RigAccent
                else -> TextSecondary
            },
            modifier = Modifier.size(15.dp)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = obj.name,
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
            color = if (selected) Color.White else TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Box {
            IconButton(onClick = { menuOpen = true }) {
                Icon(
                    Icons.Filled.MoreVert,
                    contentDescription = "Object Options",
                    tint = if (selected) Color.White else TextMuted,
                    modifier = Modifier.size(15.dp)
                )
            }
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                containerColor = StudioPanelElevated
            ) {
                DropdownMenuItem(
                    text = { Text("Duplicate") },
                    leadingIcon = { Icon(Icons.Outlined.ContentCopy, null) },
                    onClick = { onDuplicate(); menuOpen = false }
                )
                DropdownMenuItem(
                    text = { Text("Delete", color = ErrorRed) },
                    leadingIcon = { Icon(Icons.Outlined.Delete, null, tint = ErrorRed) },
                    onClick = { onDelete(); menuOpen = false }
                )
            }
        }
    }
}

@Composable
private fun TransformAxisGroup(
    title: String,
    vec: Vec3,
    suffix: String,
    step: Float,
    minVal: Float = -9999f,
    onVecChange: (Vec3) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        AxisNumberRow(title, "X", AxisX, vec.x, suffix, step, minVal) { onVecChange(vec.copy(x = it)) }
        AxisNumberRow("", "Y", AxisY, vec.y, suffix, step, minVal) { onVecChange(vec.copy(y = it)) }
        AxisNumberRow("", "Z", AxisZ, vec.z, suffix, step, minVal) { onVecChange(vec.copy(z = it)) }
    }
}

@Composable
private fun AxisNumberRow(
    groupLabel: String,
    axisLabel: String,
    axisColor: Color,
    value: Float,
    suffix: String,
    step: Float,
    minVal: Float,
    onValueChange: (Float) -> Unit
) {
    var showEditDialog by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = groupLabel,
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = axisLabel,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = axisColor,
            modifier = Modifier.width(16.dp)
        )
        Box(
            modifier = Modifier
                .width(86.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(StudioBg)
                .border(1.dp, StudioBorder, RoundedCornerShape(7.dp))
                .pointerInput(value) {
                    detectHorizontalDragGestures { _, dragAmount ->
                        onValueChange((value + dragAmount * step).coerceAtLeast(minVal))
                    }
                }
                .clickable { showEditDialog = true }
                .padding(horizontal = 8.dp, vertical = 5.dp),
            contentAlignment = Alignment.CenterEnd
        ) {
            Text(
                text = String.format(Locale.US, "%.2f%s", value, suffix),
                style = MaterialTheme.typography.labelSmall,
                color = TextPrimary
            )
        }
    }

    if (showEditDialog) {
        var text by remember { mutableStateOf(String.format(Locale.US, "%.2f", value)) }
        AlertDialog(
            onDismissRequest = { showEditDialog = false },
            containerColor = StudioPanelElevated,
            title = { Text("Set $axisLabel Value", style = MaterialTheme.typography.titleMedium) },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily)
                )
            },
            confirmButton = {
                Button(onClick = {
                    text.toFloatOrNull()?.let { onValueChange(it.coerceAtLeast(minVal)) }
                    showEditDialog = false
                }) { Text("Apply") }
            },
            dismissButton = {
                TextButton(onClick = { showEditDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun InspectorActionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconTint: Color,
    label: String,
    badge: String,
    tag: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 6.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.bodySmall, color = TextPrimary, modifier = Modifier.weight(1f))
        Text(badge, style = MaterialTheme.typography.labelSmall, color = TextMuted)
        Spacer(Modifier.width(4.dp))
        Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(16.dp))
    }
}
