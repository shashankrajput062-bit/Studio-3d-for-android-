package com.example.ui.components

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.engine.math.Vec3
import com.example.engine.model.*
import com.example.engine.scripting.BlenderAddon
import com.example.engine.scripting.RegisteredBpyOperator
import com.example.ui.theme.*
import com.example.viewmodel.ActiveModal
import com.example.viewmodel.StudioUiState
import com.example.viewmodel.StudioViewModel

@Composable
fun StudioModalsHost(
    state: StudioUiState,
    viewModel: StudioViewModel,
    onImportAddonFile: () -> Unit,
    onExportFormat: (ExportFormat) -> Unit,
    onRenderCapture: () -> Unit,
    onSaveRenderToGallery: () -> Unit
) {
    when (state.activeModal) {
        ActiveModal.NONE -> Unit
        ActiveModal.ADD_MENU -> AddObjectDialog(
            operators = state.registeredOperators,
            onDismiss = { viewModel.setActiveModal(ActiveModal.NONE) },
            onAddPrimitive = { viewModel.addPrimitive(it) },
            onRunOperator = {
                viewModel.runRegisteredOperator(it)
                viewModel.setActiveModal(ActiveModal.NONE)
            }
        )
        ActiveModal.GRAPHICS_SETTINGS -> GraphicsSettingsDialog(
            settings = state.graphics,
            onDismiss = { viewModel.setActiveModal(ActiveModal.NONE) },
            onApplyPreset = { viewModel.applyGraphicsPreset(it) },
            onUpdate = { viewModel.updateGraphics(it) },
            onRenderImage = onRenderCapture
        )
        ActiveModal.MATERIAL_EDITOR -> MaterialEditorDialog(
            obj = state.selectedObject,
            onDismiss = { viewModel.setActiveModal(ActiveModal.NONE) },
            onUpdateMaterial = { viewModel.updateSelectedMaterial(it) }
        )
        ActiveModal.MODIFIERS_PANEL -> ModifiersDialog(
            obj = state.selectedObject,
            onDismiss = { viewModel.setActiveModal(ActiveModal.NONE) },
            onAddModifier = { viewModel.addModifier(it) },
            onToggleModifier = { viewModel.toggleModifier(it) },
            onUpdateModifier = { id, fn -> viewModel.updateModifier(id, fn) },
            onRemoveModifier = { viewModel.removeModifier(it) }
        )
        ActiveModal.RIGGING_PANEL -> RiggingDialog(
            state = state,
            onDismiss = { viewModel.setActiveModal(ActiveModal.NONE) },
            onSpawnArmature = { viewModel.addPrimitive("Armature") },
            onAddBone = { viewModel.addBoneToSelectedArmature() },
            onSelectBone = { viewModel.selectBone(it) },
            onUpdateBoneRot = { viewModel.updateSelectedBonePose(rotDeg = it) },
            onResetPose = { viewModel.resetArmaturePose() },
            onBindMesh = { viewModel.bindSelectedMeshToArmature(it) },
            onEnterPoseMode = {
                viewModel.setViewportMode(ViewportMode.POSE)
                viewModel.setActiveModal(ActiveModal.NONE)
            }
        )
        ActiveModal.PYTHON_CONSOLE -> PythonConsoleDialog(
            script = state.pythonScript,
            logs = state.pythonLogs,
            onScriptChange = { viewModel.updatePythonScript(it) },
            onRun = { viewModel.runPythonScript() },
            onDismiss = { viewModel.setActiveModal(ActiveModal.NONE) }
        )
        ActiveModal.ADDON_MANAGER -> AddonManagerDialog(
            addons = state.addons,
            operators = state.registeredOperators,
            onToggleAddon = { viewModel.toggleAddon(it) },
            onRunOperator = { viewModel.runRegisteredOperator(it) },
            onImportPyAddon = onImportAddonFile,
            onDismiss = { viewModel.setActiveModal(ActiveModal.NONE) }
        )
        ActiveModal.EXPORT_SHEET -> ExportFormatDialog(
            onDismiss = { viewModel.setActiveModal(ActiveModal.NONE) },
            onSelectFormat = {
                viewModel.setActiveModal(ActiveModal.NONE)
                onExportFormat(it)
            }
        )
        ActiveModal.RENDER_PREVIEW -> RenderPreviewDialog(
            bitmap = state.renderedPreviewBitmap,
            onSave = onSaveRenderToGallery,
            onDismiss = { viewModel.setActiveModal(ActiveModal.NONE) }
        )
    }
}

@Composable
private fun StudioModalCard(
    title: String,
    subtitle: String? = null,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 560.dp)
                .heightIn(max = 640.dp),
            shape = RoundedCornerShape(18.dp),
            color = StudioPanel,
            border = BorderStroke(1.dp, StudioBorderBright)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(title, style = MaterialTheme.typography.titleLarge.copy(fontSize = 17.sp), color = TextPrimary)
                        if (subtitle != null) {
                            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = "Close", tint = TextSecondary)
                    }
                }
                HorizontalDivider(color = StudioBorder, modifier = Modifier.padding(vertical = 8.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    content = content
                )
            }
        }
    }
}

@Composable
private fun AddObjectDialog(
    operators: List<RegisteredBpyOperator>,
    onDismiss: () -> Unit,
    onAddPrimitive: (String) -> Unit,
    onRunOperator: (RegisteredBpyOperator) -> Unit
) {
    StudioModalCard(title = "Add to Scene", subtitle = "Meshes, Rigging, Lighting & Add-ons", onDismiss = onDismiss) {
        val items = listOf(
            "Cube", "Sphere", "Icosphere", "Cylinder", "Cone",
            "Plane", "Torus", "Gear", "Suzanne", "Armature", "Light", "Camera"
        )
        items.chunked(3).forEach { row ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { name ->
                    OutlinedButton(
                        onClick = { onAddPrimitive(name) },
                        modifier = Modifier.weight(1f).testTag("add_item_$name"),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, StudioBorderBright)
                    ) {
                        Text(name, style = MaterialTheme.typography.labelMedium, color = TextPrimary, maxLines = 1)
                    }
                }
            }
        }
        if (operators.isNotEmpty()) {
            HorizontalDivider(color = StudioBorder)
            Text("Blender Add-on Operators", style = MaterialTheme.typography.titleSmall, color = CyanGlow)
            operators.forEach { op ->
                Button(
                    onClick = { onRunOperator(op) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = CobaltContainer)
                ) {
                    Icon(Icons.Outlined.Extension, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(op.label, color = CyanGlow)
                }
            }
        }
    }
}

@Composable
private fun GraphicsSettingsDialog(
    settings: GraphicsSettings,
    onDismiss: () -> Unit,
    onApplyPreset: (GraphicsPreset) -> Unit,
    onUpdate: ((GraphicsSettings) -> GraphicsSettings) -> Unit,
    onRenderImage: () -> Unit
) {
    StudioModalCard(title = "Advanced Graphics & Render", subtitle = "OpenGL ES 3.0 PBR Pipeline", onDismiss = onDismiss) {
        Text("Performance Profile", style = MaterialTheme.typography.titleSmall, color = CyanGlow)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GraphicsPreset.entries.forEach { p ->
                FilterChip(
                    selected = settings.preset == p,
                    onClick = { onApplyPreset(p) },
                    label = { Text(p.label, style = MaterialTheme.typography.labelMedium) },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Text("Viewport Shading", style = MaterialTheme.typography.titleSmall, color = CyanGlow)
        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ShadingMode.entries.forEach { mode ->
                FilterChip(
                    selected = settings.shadingMode == mode,
                    onClick = { onUpdate { it.copy(shadingMode = mode) } },
                    label = { Text(mode.label, style = MaterialTheme.typography.labelMedium) }
                )
            }
        }

        Text("Environment HDRI Lighting", style = MaterialTheme.typography.titleSmall, color = CyanGlow)
        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            HdriPreset.entries.forEach { hdri ->
                FilterChip(
                    selected = settings.hdriPreset == hdri,
                    onClick = { onUpdate { it.copy(hdriPreset = hdri) } },
                    label = { Text(hdri.label, style = MaterialTheme.typography.labelMedium) }
                )
            }
        }

        SettingSwitchRow("Planar Ground Shadows", settings.shadowsEnabled) { v -> onUpdate { it.copy(shadowsEnabled = v) } }
        SettingSwitchRow("Ambient Occlusion (AO)", settings.ambientOcclusion) { v -> onUpdate { it.copy(ambientOcclusion = v) } }
        SettingSwitchRow("Fresnel Rim & Selection Glow", settings.rimLighting) { v -> onUpdate { it.copy(rimLighting = v, bloomHighlight = v) } }
        SettingSwitchRow("Wireframe Overlay", settings.wireframeOverlay) { v -> onUpdate { it.copy(wireframeOverlay = v) } }
        SettingSwitchRow("Backface Culling", settings.backfaceCulling) { v -> onUpdate { it.copy(backfaceCulling = v) } }
        SettingSwitchRow("Show Floor Grid", settings.showGrid) { v -> onUpdate { it.copy(showGrid = v) } }
        SettingSwitchRow("Show Transform Gizmo", settings.showGizmo) { v -> onUpdate { it.copy(showGizmo = v) } }
        SettingSwitchRow("Show Armature Bones", settings.showBones) { v -> onUpdate { it.copy(showBones = v) } }

        Button(
            onClick = {
                onDismiss()
                onRenderImage()
            },
            modifier = Modifier.fillMaxWidth().testTag("render_png_button"),
            colors = ButtonDefaults.buttonColors(containerColor = CobaltPrimary)
        ) {
            Icon(Icons.Outlined.CameraAlt, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Render Frame to PNG")
        }
    }
}

@Composable
private fun SettingSwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun MaterialEditorDialog(
    obj: SceneObject?,
    onDismiss: () -> Unit,
    onUpdateMaterial: ((MaterialData) -> MaterialData) -> Unit
) {
    StudioModalCard(title = "Material & Texture Shader", subtitle = obj?.name ?: "No object selected", onDismiss = onDismiss) {
        if (obj == null) {
            Text("Select a mesh object first.", color = TextMuted)
            return@StudioModalCard
        }
        val mat = obj.material
        val swatches = listOf(
            0xFF7B8CA6.toInt(), 0xFF38BDF8.toInt(), 0xFF2D6BFF.toInt(), 0xFF10B981.toInt(),
            0xFFF59E0B.toInt(), 0xFFEF4444.toInt(), 0xFFA855F7.toInt(), 0xFFE2E8F0.toInt()
        )
        Text("Base Color", style = MaterialTheme.typography.titleSmall, color = TextSecondary)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            swatches.forEach { argb ->
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color(argb))
                        .border(
                            width = if (mat.baseColorArgb == argb) 2.5.dp else 1.dp,
                            color = if (mat.baseColorArgb == argb) Color.White else StudioBorder,
                            shape = CircleShape
                        )
                        .clickable { onUpdateMaterial { it.copy(baseColorArgb = argb) } }
                )
            }
        }

        LabeledSlider("Metallic", mat.metallic, 0f..1f) { v -> onUpdateMaterial { it.copy(metallic = v) } }
        LabeledSlider("Roughness", mat.roughness, 0.04f..1f) { v -> onUpdateMaterial { it.copy(roughness = v) } }
        LabeledSlider("Emission Glow", mat.emissionStrength, 0f..2.5f) { v -> onUpdateMaterial { it.copy(emissionStrength = v) } }

        SettingSwitchRow("Smooth Shading", mat.smoothShading) { s -> onUpdateMaterial { it.copy(smoothShading = s) } }

        Text("Procedural Texture Map", style = MaterialTheme.typography.titleSmall, color = CyanGlow)
        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TexturePattern.entries.forEach { pat ->
                FilterChip(
                    selected = mat.texturePattern == pat,
                    onClick = { onUpdateMaterial { it.copy(texturePattern = pat) } },
                    label = { Text(pat.label, style = MaterialTheme.typography.labelMedium) }
                )
            }
        }
        if (mat.texturePattern != TexturePattern.NONE) {
            LabeledSlider("Texture Tiling Scale", mat.textureScale, 1f..16f) { v -> onUpdateMaterial { it.copy(textureScale = v) } }
        }
    }
}

@Composable
private fun ModifiersDialog(
    obj: SceneObject?,
    onDismiss: () -> Unit,
    onAddModifier: (ModifierType) -> Unit,
    onToggleModifier: (String) -> Unit,
    onUpdateModifier: (String, (SceneModifier) -> SceneModifier) -> Unit,
    onRemoveModifier: (String) -> Unit
) {
    StudioModalCard(title = "Modifier Stack", subtitle = obj?.name ?: "No object selected", onDismiss = onDismiss) {
        if (obj == null) {
            Text("Select a mesh object first.", color = TextMuted)
            return@StudioModalCard
        }
        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ModifierType.entries.forEach { type ->
                AssistChip(
                    onClick = { onAddModifier(type) },
                    label = { Text("+ ${type.label.substringBefore(' ')}", style = MaterialTheme.typography.labelMedium) }
                )
            }
        }
        if (obj.modifiers.isEmpty()) {
            Text("No modifiers attached. Add Subdivision, Mirror, Array, Solidify, or Bevel above.", style = MaterialTheme.typography.bodySmall, color = TextMuted)
        }
        obj.modifiers.forEach { mod ->
            Surface(
                color = StudioPanelElevated,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, StudioBorder)
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text(mod.type.label, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                        Row {
                            IconButton(onClick = { onToggleModifier(mod.id) }) {
                                Icon(
                                    if (mod.enabled) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                                    contentDescription = "Toggle Modifier",
                                    tint = if (mod.enabled) CyanGlow else TextMuted,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(onClick = { onRemoveModifier(mod.id) }) {
                                Icon(Icons.Outlined.Delete, contentDescription = "Delete Modifier", tint = ErrorRed, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                    when (mod.type) {
                        ModifierType.SUBDIVISION -> LabeledSlider("Levels (${mod.levels})", mod.levels.toFloat(), 1f..3f) { v ->
                            onUpdateModifier(mod.id) { it.copy(levels = v.toInt().coerceIn(1, 3)) }
                        }
                        ModifierType.ARRAY -> LabeledSlider("Count (${mod.arrayCount})", mod.arrayCount.toFloat(), 1f..10f) { v ->
                            onUpdateModifier(mod.id) { it.copy(arrayCount = v.toInt().coerceIn(1, 10)) }
                        }
                        ModifierType.SOLIDIFY, ModifierType.BEVEL -> LabeledSlider("Thickness", mod.thickness, 0.02f..0.4f) { v ->
                            onUpdateModifier(mod.id) { it.copy(thickness = v) }
                        }
                        ModifierType.MIRROR -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = mod.mirrorX, onClick = { onUpdateModifier(mod.id) { it.copy(mirrorX = !it.mirrorX) } }, label = { Text("X") })
                            FilterChip(selected = mod.mirrorY, onClick = { onUpdateModifier(mod.id) { it.copy(mirrorY = !it.mirrorY) } }, label = { Text("Y") })
                            FilterChip(selected = mod.mirrorZ, onClick = { onUpdateModifier(mod.id) { it.copy(mirrorZ = !it.mirrorZ) } }, label = { Text("Z") })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RiggingDialog(
    state: StudioUiState,
    onDismiss: () -> Unit,
    onSpawnArmature: () -> Unit,
    onAddBone: () -> Unit,
    onSelectBone: (String) -> Unit,
    onUpdateBoneRot: (Vec3) -> Unit,
    onResetPose: () -> Unit,
    onBindMesh: (String) -> Unit,
    onEnterPoseMode: () -> Unit
) {
    val armatures = state.objects.filter { it.type == SceneObjectType.ARMATURE }
    val sel = state.selectedObject
    StudioModalCard(title = "Rigging & Skeletal Skinning", subtitle = "Armatures, Bones & Linear Blend Weights", onDismiss = onDismiss) {
        if (armatures.isEmpty()) {
            Text("No Armature skeleton in the scene yet.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            Button(onClick = onSpawnArmature, colors = ButtonDefaults.buttonColors(containerColor = RigAccent)) {
                Icon(Icons.Filled.AccountTree, null)
                Spacer(Modifier.width(8.dp))
                Text("Spawn Humanoid Armature Rig", color = Color.Black, fontWeight = FontWeight.SemiBold)
            }
        } else {
            if (sel?.type == SceneObjectType.MESH) {
                Text("Bind '${sel.name}' to Armature", style = MaterialTheme.typography.titleSmall, color = CyanGlow)
                armatures.forEach { arm ->
                    Button(
                        onClick = { onBindMesh(arm.id) },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = CobaltContainer)
                    ) {
                        Text(
                            if (sel.boundArmatureId == arm.id) "Re-compute Automatic Weights (${arm.name})"
                            else "Bind with Automatic Weights -> ${arm.name}",
                            color = CyanGlow
                        )
                    }
                }
            }

            val activeArm = if (sel?.type == SceneObjectType.ARMATURE) sel else armatures.first()
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("${activeArm.name} Bones (${activeArm.bones.size})", style = MaterialTheme.typography.titleSmall, color = RigAccent)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = onAddBone) { Text("+ Bone") }
                    OutlinedButton(onClick = onResetPose) { Text("Reset") }
                }
            }

            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                activeArm.bones.forEach { b ->
                    FilterChip(
                        selected = b.id == state.selectedBoneId,
                        onClick = { onSelectBone(b.id) },
                        label = { Text(b.name, style = MaterialTheme.typography.labelMedium) }
                    )
                }
            }

            val activeBone = activeArm.bones.firstOrNull { it.id == state.selectedBoneId } ?: activeArm.bones.firstOrNull()
            if (activeBone != null) {
                Text("Pose Rotation: ${activeBone.name}", style = MaterialTheme.typography.labelMedium, color = TextPrimary)
                LabeledSlider("Rotate X (${activeBone.poseRotationDeg.x.toInt()}°)", activeBone.poseRotationDeg.x, -90f..90f) {
                    onUpdateBoneRot(activeBone.poseRotationDeg.copy(x = it))
                }
                LabeledSlider("Rotate Y (${activeBone.poseRotationDeg.y.toInt()}°)", activeBone.poseRotationDeg.y, -90f..90f) {
                    onUpdateBoneRot(activeBone.poseRotationDeg.copy(y = it))
                }
                LabeledSlider("Rotate Z (${activeBone.poseRotationDeg.z.toInt()}°)", activeBone.poseRotationDeg.z, -90f..90f) {
                    onUpdateBoneRot(activeBone.poseRotationDeg.copy(z = it))
                }
            }

            Button(
                onClick = onEnterPoseMode,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = CobaltPrimary)
            ) {
                Text("Switch Viewport to Pose / Rig Mode")
            }
        }
    }
}

@Composable
private fun PythonConsoleDialog(
    script: String,
    logs: List<String>,
    onScriptChange: (String) -> Unit,
    onRun: () -> Unit,
    onDismiss: () -> Unit
) {
    StudioModalCard(title = "Python (bpy) Scripting Console", subtitle = "Blender API compatible runtime", onDismiss = onDismiss) {
        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AssistChip(
                onClick = {
                    onScriptChange(
                        """
                        import bpy, math
                        for i in range(6):
                            a = (i / 6.0) * 2.0 * math.pi
                            bpy.ops.mesh.primitive_cube_add(size=0.6, location=(math.cos(a)*2.2, 0.3, math.sin(a)*2.2))
                        print("Spawned 6-cube ring!")
                        """.trimIndent()
                    )
                },
                label = { Text("Ring Script") }
            )
            AssistChip(
                onClick = {
                    onScriptChange(
                        """
                        import bpy
                        bpy.ops.mesh.primitive_gear_add(teeth=14, radius=1.2, location=(0.0, 0.0, 0.0))
                        bpy.ops.object.modifier_add(type='SUBSURF')
                        print("Gear + Subsurf added")
                        """.trimIndent()
                    )
                },
                label = { Text("Gear + Subsurf") }
            )
            AssistChip(
                onClick = {
                    onScriptChange(
                        """
                        import bpy
                        bpy.ops.mesh.primitive_monkey_add(location=(0.0, 0.8, 0.0))
                        bpy.ops.object.armature_add(location=(0.0, 0.0, 0.0))
                        print("Rigged Suzanne ready")
                        """.trimIndent()
                    )
                },
                label = { Text("Rigged Suzanne") }
            )
        }

        OutlinedTextField(
            value = script,
            onValueChange = onScriptChange,
            textStyle = MaterialTheme.typography.bodySmall.copy(
                fontFamily = JetBrainsMonoFontFamily,
                color = TextPrimary,
                lineHeight = 17.sp
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(170.dp)
                .testTag("python_script_input"),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = StudioBg,
                unfocusedContainerColor = StudioBg,
                focusedBorderColor = CyanGlow,
                unfocusedBorderColor = StudioBorder
            )
        )

        Button(
            onClick = onRun,
            modifier = Modifier.fillMaxWidth().testTag("run_python_button"),
            colors = ButtonDefaults.buttonColors(containerColor = CobaltPrimary)
        ) {
            Icon(Icons.Filled.PlayArrow, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("Execute Python Script")
        }

        Text("Console Output", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
        Surface(
            color = StudioBg,
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, StudioBorder),
            modifier = Modifier.fillMaxWidth().heightIn(min = 70.dp, max = 140.dp)
        ) {
            Column(modifier = Modifier.padding(8.dp).verticalScroll(rememberScrollState())) {
                logs.forEach { line ->
                    Text(
                        text = line,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (line.startsWith("ERROR")) ErrorRed else CyanGlow
                    )
                }
            }
        }
    }
}

@Composable
private fun AddonManagerDialog(
    addons: List<BlenderAddon>,
    operators: List<RegisteredBpyOperator>,
    onToggleAddon: (String) -> Unit,
    onRunOperator: (RegisteredBpyOperator) -> Unit,
    onImportPyAddon: () -> Unit,
    onDismiss: () -> Unit
) {
    StudioModalCard(
        title = "Blender Add-ons (.py)",
        subtitle = "bl_info & bpy.types.Operator Manager",
        onDismiss = onDismiss
    ) {
        OutlinedButton(
            onClick = onImportPyAddon,
            modifier = Modifier.fillMaxWidth().testTag("install_py_addon_btn"),
            border = BorderStroke(1.dp, CyanGlow)
        ) {
            Icon(Icons.Outlined.FileOpen, contentDescription = null, tint = CyanGlow)
            Spacer(Modifier.width(8.dp))
            Text("Install Blender Add-on (.py file)", color = CyanGlow)
        }

        if (operators.isNotEmpty()) {
            Text("Active Add-on Operators (Tap to Execute)", style = MaterialTheme.typography.titleSmall, color = RigAccent)
            operators.forEach { op ->
                Button(
                    onClick = { onRunOperator(op) },
                    modifier = Modifier.fillMaxWidth().testTag("run_op_${op.idName}"),
                    colors = ButtonDefaults.buttonColors(containerColor = CobaltContainer)
                ) {
                    Icon(Icons.Filled.PlayArrow, null, tint = CyanGlow, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("${op.label} (${op.idName})", color = CyanGlow, style = MaterialTheme.typography.labelMedium)
                }
            }
        }

        HorizontalDivider(color = StudioBorder)
        addons.forEach { addon ->
            var showCode by remember { mutableStateOf(false) }
            Surface(
                color = StudioPanelElevated,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, if (addon.enabled) CobaltPrimary else StudioBorder)
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(addon.name, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                            Text("${addon.category} • v${addon.version} • ${addon.author}", style = MaterialTheme.typography.labelSmall, color = TextMuted)
                            Text(addon.description, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        }
                        Switch(
                            checked = addon.enabled,
                            onCheckedChange = { onToggleAddon(addon.id) }
                        )
                    }
                    TextButton(onClick = { showCode = !showCode }) {
                        Text(if (showCode) "Hide Source" else "View .py Source", color = CyanGlow, style = MaterialTheme.typography.labelSmall)
                    }
                    if (showCode) {
                        Text(
                            text = addon.code,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = TextSecondary,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .background(StudioBg)
                                .padding(8.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ExportFormatDialog(
    onDismiss: () -> Unit,
    onSelectFormat: (ExportFormat) -> Unit
) {
    StudioModalCard(title = "Export 3D Scene", subtitle = "Applies active modifiers & skeletal rig poses", onDismiss = onDismiss) {
        ExportFormat.entries.forEach { fmt ->
            Surface(
                onClick = { onSelectFormat(fmt) },
                color = StudioPanelElevated,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, StudioBorderBright),
                modifier = Modifier.fillMaxWidth().testTag("export_fmt_${fmt.extension}")
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(fmt.label, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                        Text(".${fmt.extension} mesh, materials & transforms", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    }
                    Icon(Icons.Outlined.FileUpload, contentDescription = null, tint = CyanGlow)
                }
            }
        }
    }
}

@Composable
private fun RenderPreviewDialog(
    bitmap: android.graphics.Bitmap?,
    onSave: () -> Unit,
    onDismiss: () -> Unit
) {
    StudioModalCard(title = "Rendered Output", subtitle = "OpenGL ES 3.0 Studio Frame", onDismiss = onDismiss) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = "Rendered 3D Image",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .border(1.dp, StudioBorderBright, RoundedCornerShape(10.dp))
            )
            Button(
                onClick = onSave,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = CobaltPrimary)
            ) {
                Icon(Icons.Outlined.SaveAlt, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Save PNG to Pictures/Studio3D")
            }
        }
    }
}

@Composable
private fun LabeledSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit
) {
    Column {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            Text(String.format(java.util.Locale.US, "%.2f", value), style = MaterialTheme.typography.labelSmall, color = TextPrimary)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range)
    }
}
