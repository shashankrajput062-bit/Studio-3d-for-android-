package com.example.viewmodel

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.engine.io.ModelExporter
import com.example.engine.io.ModelImporter
import com.example.engine.io.ProjectSerializer
import com.example.engine.math.Mat4
import com.example.engine.math.Ray
import com.example.engine.math.Vec3
import com.example.engine.model.*
import com.example.engine.render.ViewportInteractionCallbacks
import com.example.engine.render.ViewportSceneSnapshot
import com.example.engine.scripting.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.abs

enum class ActiveModal {
    NONE,
    GRAPHICS_SETTINGS,
    PYTHON_CONSOLE,
    ADDON_MANAGER,
    MATERIAL_EDITOR,
    MODIFIERS_PANEL,
    RIGGING_PANEL,
    EXPORT_SHEET,
    ADD_MENU,
    RENDER_PREVIEW
}

data class StudioUiState(
    val objects: List<SceneObject> = emptyList(),
    val selectedObjectId: String? = null,
    val selectedVertexIndex: Int = 0,
    val selectedFaceIndex: Int = 0,
    val selectedBoneId: String? = null,
    val viewportMode: ViewportMode = ViewportMode.OBJECT,
    val activeTool: TransformTool = TransformTool.MOVE,
    val editSubMode: EditSubMode = EditSubMode.VERTEX,
    val sculptBrush: SculptBrush = SculptBrush.CLAY,
    val sculptRadius: Float = 0.65f,
    val sculptStrength: Float = 0.55f,
    val sculptCursorPos: Vec3? = null,
    val activeGizmoAxis: Int = -1,
    val camera: CameraState = CameraState(target = Vec3(0f, 0.1f, 0f), yawDeg = 38f, pitchDeg = 24f, distance = 5.6f),
    val graphics: GraphicsSettings = GraphicsSettings(),
    val stats: RenderStats = RenderStats(60, 8, 12, 3),
    val annotations: List<AnnotationStroke> = emptyList(),
    val measurements: List<MeasurementLine> = emptyList(),
    val keyframes: List<KeyframeData> = emptyList(),
    val currentFrame: Int = 1,
    val maxFrame: Int = 120,
    val isPlaying: Boolean = false,
    val showTimeline: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val activeModal: ActiveModal = ActiveModal.NONE,
    val showInspectorDrawer: Boolean = false,
    val pythonScript: String = BuiltinAddons.sampleConsoleScript,
    val pythonLogs: List<String> = listOf("Studio 3D Python (bpy 4.2 compat) ready."),
    val addons: List<BlenderAddon> = emptyList(),
    val registeredOperators: List<RegisteredBpyOperator> = emptyList(),
    val renderedPreviewBitmap: Bitmap? = null,
    val statusBanner: String? = null
) {
    val selectedObject: SceneObject?
        get() = objects.firstOrNull { it.id == selectedObjectId }

    fun toViewportSnapshot(): ViewportSceneSnapshot = ViewportSceneSnapshot(
        objects = objects,
        selectedObjectId = selectedObjectId,
        selectedVertexIndex = selectedVertexIndex,
        selectedFaceIndex = selectedFaceIndex,
        selectedBoneId = selectedBoneId,
        viewportMode = viewportMode,
        activeTool = activeTool,
        activeGizmoAxis = activeGizmoAxis,
        camera = camera,
        graphics = graphics,
        annotations = annotations,
        measurements = measurements,
        sculptCursorPos = sculptCursorPos,
        sculptRadius = sculptRadius
    )
}

class StudioViewModel : ViewModel(), ViewportInteractionCallbacks {

    private val _uiState = MutableStateFlow(StudioUiState())
    val uiState: StateFlow<StudioUiState> = _uiState.asStateFlow()

    private val undoStack = ArrayDeque<List<SceneObject>>()
    private val redoStack = ArrayDeque<List<SceneObject>>()
    private var gizmoSnapshotPushed = false
    private var playbackJob: Job? = null

    private val bpyBridge = object : BpySceneBridge {
        override fun getObjects(): List<SceneObject> = _uiState.value.objects
        override fun getActiveObject(): SceneObject? = _uiState.value.selectedObject
        override fun setActiveObject(id: String?) {
            _uiState.update { it.copy(selectedObjectId = id) }
        }
        override fun addObject(obj: SceneObject) {
            pushUndoState()
            _uiState.update { it.copy(objects = it.objects + obj, selectedObjectId = obj.id) }
        }
        override fun updateObject(obj: SceneObject) {
            _uiState.update { st ->
                st.copy(objects = st.objects.map { if (it.id == obj.id) obj else it })
            }
        }
        override fun removeObject(id: String) {
            pushUndoState()
            _uiState.update { st ->
                val remaining = st.objects.filterNot { it.id == id }
                st.copy(
                    objects = remaining,
                    selectedObjectId = if (st.selectedObjectId == id) remaining.firstOrNull()?.id else st.selectedObjectId
                )
            }
        }
        override fun registerOperator(op: RegisteredBpyOperator) {
            _uiState.update { st ->
                val filtered = st.registeredOperators.filterNot { it.idName == op.idName }
                st.copy(registeredOperators = filtered + op)
            }
        }
        override fun unregisterOperator(idName: String) {
            _uiState.update { st ->
                st.copy(registeredOperators = st.registeredOperators.filterNot { it.idName == idName })
            }
        }
    }

    private val pythonRuntime = PythonRuntime(bpyBridge)

    init {
        val defaultCube = SceneObject(
            id = "obj_cube_default",
            name = "Cube",
            type = SceneObjectType.MESH,
            mesh = MeshPrimitives.createCube(2f),
            material = MaterialData(
                name = "Studio Clay",
                baseColorArgb = 0xFF7B8CA6.toInt(),
                metallic = 0.22f,
                roughness = 0.34f
            )
        )
        val defaultCamera = SceneObject(
            id = "obj_camera_default",
            name = "Camera",
            type = SceneObjectType.CAMERA,
            location = Vec3(4.5f, 3.0f, 4.5f),
            rotationDeg = Vec3(-22f, 45f, 0f)
        )
        val defaultLight = SceneObject(
            id = "obj_light_default",
            name = "Light",
            type = SceneObjectType.LIGHT,
            location = Vec3(3.5f, 4.5f, 3.5f)
        )
        val initialAddons = BuiltinAddons.defaultAddons()
        _uiState.update {
            it.copy(
                objects = listOf(defaultCube, defaultCamera, defaultLight),
                selectedObjectId = defaultCube.id,
                addons = initialAddons
            )
        }
        // Register enabled default add-ons
        initialAddons.filter { it.enabled }.forEach { addon ->
            pythonRuntime.execute(addon.code, addonId = addon.id)
        }
    }

    private fun pushUndoState() {
        undoStack.addLast(_uiState.value.objects)
        if (undoStack.size > 30) undoStack.removeFirst()
        redoStack.clear()
        _uiState.update { it.copy(canUndo = undoStack.isNotEmpty(), canRedo = false) }
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        redoStack.addLast(_uiState.value.objects)
        val prev = undoStack.removeLast()
        _uiState.update {
            it.copy(
                objects = prev,
                selectedObjectId = prev.firstOrNull { o -> o.id == it.selectedObjectId }?.id ?: prev.firstOrNull()?.id,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        undoStack.addLast(_uiState.value.objects)
        val next = redoStack.removeLast()
        _uiState.update {
            it.copy(
                objects = next,
                selectedObjectId = next.firstOrNull { o -> o.id == it.selectedObjectId }?.id ?: next.firstOrNull()?.id,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
    }

    fun setViewportMode(mode: ViewportMode) {
        _uiState.update { st ->
            val sel = st.selectedObject
            val nextSel = if (mode == ViewportMode.POSE && sel?.type != SceneObjectType.ARMATURE) {
                st.objects.firstOrNull { it.type == SceneObjectType.ARMATURE }?.id ?: st.selectedObjectId
            } else st.selectedObjectId
            val arm = st.objects.firstOrNull { it.id == nextSel && it.type == SceneObjectType.ARMATURE }
            st.copy(
                viewportMode = mode,
                selectedObjectId = nextSel,
                selectedBoneId = arm?.bones?.firstOrNull()?.id ?: st.selectedBoneId,
                sculptCursorPos = null
            )
        }
    }

    fun setActiveTool(tool: TransformTool) = _uiState.update { it.copy(activeTool = tool) }
    fun setEditSubMode(sub: EditSubMode) = _uiState.update { it.copy(editSubMode = sub) }
    fun setSculptBrush(brush: SculptBrush) = _uiState.update { it.copy(sculptBrush = brush) }
    fun setSculptRadius(r: Float) = _uiState.update { it.copy(sculptRadius = r.coerceIn(0.15f, 2.0f)) }
    fun setSculptStrength(s: Float) = _uiState.update { it.copy(sculptStrength = s.coerceIn(0.05f, 1.0f)) }
    fun setActiveModal(modal: ActiveModal) = _uiState.update { it.copy(activeModal = modal) }
    fun toggleInspectorDrawer(open: Boolean? = null) = _uiState.update { it.copy(showInspectorDrawer = open ?: !it.showInspectorDrawer) }
    fun clearStatusBanner() = _uiState.update { it.copy(statusBanner = null) }
    fun showBanner(msg: String) = _uiState.update { it.copy(statusBanner = msg) }
    fun updateRenderStats(stats: RenderStats) = _uiState.update { it.copy(stats = stats) }

    fun selectObject(id: String?) = _uiState.update { st ->
        val obj = st.objects.firstOrNull { it.id == id }
        st.copy(
            selectedObjectId = id,
            selectedVertexIndex = 0,
            selectedFaceIndex = 0,
            selectedBoneId = obj?.bones?.firstOrNull()?.id
        )
    }

    fun toggleVisibility(id: String) {
        _uiState.update { st ->
            st.copy(objects = st.objects.map { if (it.id == id) it.copy(visible = !it.visible) else it })
        }
    }

    fun duplicateObject(id: String) {
        val src = _uiState.value.objects.firstOrNull { it.id == id } ?: return
        pushUndoState()
        val copy = src.copy(
            id = UUID.randomUUID().toString(),
            name = "${src.name}.001",
            location = src.location + Vec3(1.6f, 0f, 0f)
        )
        _uiState.update { it.copy(objects = it.objects + copy, selectedObjectId = copy.id) }
    }

    fun deleteObject(id: String) {
        pushUndoState()
        _uiState.update { st ->
            val rem = st.objects.filterNot { it.id == id }
            st.copy(
                objects = rem,
                selectedObjectId = if (st.selectedObjectId == id) rem.firstOrNull()?.id else st.selectedObjectId
            )
        }
    }

    fun addPrimitive(kind: String) {
        pushUndoState()
        val existingCount = _uiState.value.objects.count { it.name.startsWith(kind) }
        val name = if (existingCount == 0) kind else "$kind.${existingCount.toString().padStart(3, '0')}"
        val offset = if (_uiState.value.objects.any { it.location.length() < 0.5f && it.type == SceneObjectType.MESH }) {
            Vec3((existingCount % 3 - 1) * 1.8f, 0f, ((existingCount / 3) % 2) * 1.8f)
        } else Vec3.ZERO

        val obj = when (kind) {
            "Cube" -> SceneObject(UUID.randomUUID().toString(), name, SceneObjectType.MESH, location = offset, mesh = MeshPrimitives.createCube())
            "Sphere" -> SceneObject(UUID.randomUUID().toString(), name, SceneObjectType.MESH, location = offset, mesh = MeshPrimitives.createUvSphere(), material = MaterialData(smoothShading = true))
            "Icosphere" -> SceneObject(UUID.randomUUID().toString(), name, SceneObjectType.MESH, location = offset, mesh = MeshPrimitives.createIcosphere())
            "Cylinder" -> SceneObject(UUID.randomUUID().toString(), name, SceneObjectType.MESH, location = offset, mesh = MeshPrimitives.createCylinder())
            "Cone" -> SceneObject(UUID.randomUUID().toString(), name, SceneObjectType.MESH, location = offset, mesh = MeshPrimitives.createCone())
            "Plane" -> SceneObject(UUID.randomUUID().toString(), name, SceneObjectType.MESH, location = offset.copy(y = -1f), mesh = MeshPrimitives.createPlane())
            "Torus" -> SceneObject(UUID.randomUUID().toString(), name, SceneObjectType.MESH, location = offset, mesh = MeshPrimitives.createTorus(), material = MaterialData(smoothShading = true))
            "Gear" -> SceneObject(UUID.randomUUID().toString(), name, SceneObjectType.MESH, location = offset, mesh = MeshPrimitives.createGear())
            "Suzanne" -> SceneObject(UUID.randomUUID().toString(), name, SceneObjectType.MESH, location = offset, mesh = MeshPrimitives.createSuzanne(), material = MaterialData(smoothShading = true))
            "Armature" -> SceneObject(UUID.randomUUID().toString(), name, SceneObjectType.ARMATURE, location = Vec3.ZERO, bones = MeshPrimitives.createHumanoidRig())
            "Light" -> SceneObject(UUID.randomUUID().toString(), name, SceneObjectType.LIGHT, location = Vec3(2.5f, 3.8f, 2.5f))
            "Camera" -> SceneObject(UUID.randomUUID().toString(), name, SceneObjectType.CAMERA, location = Vec3(-3.5f, 2.6f, 4.0f))
            else -> SceneObject(UUID.randomUUID().toString(), name, SceneObjectType.MESH, location = offset, mesh = MeshPrimitives.createCube())
        }
        _uiState.update { it.copy(objects = it.objects + obj, selectedObjectId = obj.id, activeModal = ActiveModal.NONE) }
    }

    fun updateSelectedObject(transform: (SceneObject) -> SceneObject) {
        val selId = _uiState.value.selectedObjectId ?: return
        _uiState.update { st ->
            st.copy(objects = st.objects.map { if (it.id == selId) transform(it) else it })
        }
    }

    fun updateSelectedMaterial(transform: (MaterialData) -> MaterialData) {
        updateSelectedObject { it.copy(material = transform(it.material)) }
    }

    // --- Modifiers ---
    fun addModifier(type: ModifierType) {
        pushUndoState()
        val mod = SceneModifier(id = UUID.randomUUID().toString(), type = type)
        updateSelectedObject { it.copy(modifiers = it.modifiers + mod) }
    }

    fun toggleModifier(modId: String) {
        updateSelectedObject { obj ->
            obj.copy(modifiers = obj.modifiers.map { if (it.id == modId) it.copy(enabled = !it.enabled) else it })
        }
    }

    fun updateModifier(modId: String, updater: (SceneModifier) -> SceneModifier) {
        updateSelectedObject { obj ->
            obj.copy(modifiers = obj.modifiers.map { if (it.id == modId) updater(it) else it })
        }
    }

    fun removeModifier(modId: String) {
        pushUndoState()
        updateSelectedObject { obj ->
            obj.copy(modifiers = obj.modifiers.filterNot { it.id == modId })
        }
    }

    // --- Edit Mode Actions ---
    fun editExtrudeFace() {
        val sel = _uiState.value.selectedObject ?: return
        val mesh = sel.mesh ?: return
        pushUndoState()
        val updated = MeshOperations.extrudeSelectedFace(mesh, _uiState.value.selectedFaceIndex, 0.45f)
        updateSelectedObject { it.copy(mesh = updated) }
        showBanner("Extruded face #${_uiState.value.selectedFaceIndex}")
    }

    fun editInsetFace() {
        val sel = _uiState.value.selectedObject ?: return
        val mesh = sel.mesh ?: return
        pushUndoState()
        val updated = MeshOperations.insetSelectedFace(mesh, _uiState.value.selectedFaceIndex, 0.3f)
        updateSelectedObject { it.copy(mesh = updated) }
        showBanner("Inset face #${_uiState.value.selectedFaceIndex}")
    }

    fun editSubdivideMesh() {
        val sel = _uiState.value.selectedObject ?: return
        val mesh = sel.mesh ?: return
        pushUndoState()
        val updated = MeshOperations.subdivideMesh(mesh, 1, smooth = false)
        updateSelectedObject { it.copy(mesh = updated) }
        showBanner("Subdivided mesh (${updated.vertexCount} verts)")
    }

    // --- Rigging & Armature Actions ---
    fun addBoneToSelectedArmature() {
        val sel = _uiState.value.selectedObject ?: return
        if (sel.type != SceneObjectType.ARMATURE) return
        pushUndoState()
        val parentBone = sel.bones.firstOrNull { it.id == _uiState.value.selectedBoneId } ?: sel.bones.lastOrNull()
        val head = parentBone?.tailLocal ?: Vec3.ZERO
        val newBone = BoneData(
            id = "bone_${UUID.randomUUID().toString().take(6)}",
            name = "Bone.${sel.bones.size.toString().padStart(2, '0')}",
            parentId = parentBone?.id,
            headLocal = head,
            tailLocal = head + Vec3(0f, 0.65f, 0f)
        )
        updateSelectedObject { it.copy(bones = it.bones + newBone) }
        _uiState.update { it.copy(selectedBoneId = newBone.id) }
    }

    fun selectBone(boneId: String) {
        _uiState.update { it.copy(selectedBoneId = boneId) }
    }

    fun updateSelectedBonePose(rotDeg: Vec3? = null, offset: Vec3? = null) {
        val sel = _uiState.value.selectedObject ?: return
        val bId = _uiState.value.selectedBoneId ?: return
        if (sel.type != SceneObjectType.ARMATURE) return
        updateSelectedObject { obj ->
            obj.copy(bones = obj.bones.map { b ->
                if (b.id == bId) b.copy(
                    poseRotationDeg = rotDeg ?: b.poseRotationDeg,
                    poseOffset = offset ?: b.poseOffset
                ) else b
            })
        }
    }

    fun resetArmaturePose() {
        updateSelectedObject { obj ->
            obj.copy(bones = obj.bones.map { it.copy(poseOffset = Vec3.ZERO, poseRotationDeg = Vec3.ZERO) })
        }
    }

    fun bindSelectedMeshToArmature(armatureId: String) {
        val sel = _uiState.value.selectedObject ?: return
        val mesh = sel.mesh ?: return
        val arm = _uiState.value.objects.firstOrNull { it.id == armatureId && it.type == SceneObjectType.ARMATURE } ?: return
        pushUndoState()
        val boundMesh = MeshOperations.autoBindMeshToArmature(mesh, sel, arm)
        updateSelectedObject { it.copy(mesh = boundMesh, boundArmatureId = arm.id) }
        showBanner("Bound '${sel.name}' to '${arm.name}' with automatic weights")
    }

    // --- Graphics & Camera Presets ---
    fun updateGraphics(updater: (GraphicsSettings) -> GraphicsSettings) {
        _uiState.update { it.copy(graphics = updater(it.graphics)) }
    }

    fun applyGraphicsPreset(preset: GraphicsPreset) {
        _uiState.update { st ->
            val updated = when (preset) {
                GraphicsPreset.PERFORMANCE -> st.graphics.copy(
                    preset = preset, msaaSamples = 0, shadowsEnabled = false,
                    ambientOcclusion = false, bloomHighlight = false, rimLighting = false,
                    renderScale = 0.75f, targetFps = 60
                )
                GraphicsPreset.BALANCED -> st.graphics.copy(
                    preset = preset, msaaSamples = 4, shadowsEnabled = true,
                    ambientOcclusion = true, bloomHighlight = true, rimLighting = true,
                    renderScale = 1.0f, targetFps = 60
                )
                GraphicsPreset.ULTRA -> st.graphics.copy(
                    preset = preset, shadingMode = ShadingMode.RENDERED,
                    msaaSamples = 8, shadowsEnabled = true,
                    ambientOcclusion = true, bloomHighlight = true, rimLighting = true,
                    renderScale = 1.25f, targetFps = 60
                )
            }
            st.copy(graphics = updated)
        }
    }

    fun snapCameraView(face: String) {
        _uiState.update { st ->
            val cam = st.camera
            val next = when (face) {
                "Front" -> cam.copy(yawDeg = 0f, pitchDeg = 6f)
                "Right" -> cam.copy(yawDeg = 90f, pitchDeg = 6f)
                "Top" -> cam.copy(yawDeg = 0f, pitchDeg = 84f)
                "Iso" -> cam.copy(yawDeg = 38f, pitchDeg = 24f, target = Vec3(0f, 0.1f, 0f), distance = 5.6f)
                else -> cam
            }
            st.copy(camera = next)
        }
    }

    fun clearAnnotationsAndMeasurements() {
        _uiState.update { it.copy(annotations = emptyList(), measurements = emptyList()) }
    }

    // --- Animation & Keyframes ---
    fun toggleTimeline() = _uiState.update { it.copy(showTimeline = !it.showTimeline) }

    fun insertKeyframe() {
        val sel = _uiState.value.selectedObject ?: return
        val frame = _uiState.value.currentFrame
        val kf = KeyframeData(
            frame = frame,
            objectId = sel.id,
            location = sel.location,
            rotationDeg = sel.rotationDeg,
            scale = sel.scale
        )
        _uiState.update { st ->
            val filtered = st.keyframes.filterNot { it.frame == frame && it.objectId == sel.id }
            st.copy(keyframes = (filtered + kf).sortedBy { it.frame })
        }
        showBanner("Inserted keyframe at frame $frame")
    }

    fun setFrame(frame: Int) {
        val f = frame.coerceIn(1, _uiState.value.maxFrame)
        _uiState.update { st ->
            val updatedObjs = interpolateKeyframes(st.objects, st.keyframes, f)
            st.copy(currentFrame = f, objects = updatedObjs)
        }
    }

    fun togglePlayback() {
        val nextPlay = !_uiState.value.isPlaying
        _uiState.update { it.copy(isPlaying = nextPlay) }
        playbackJob?.cancel()
        if (nextPlay) {
            playbackJob = viewModelScope.launch {
                while (true) {
                    delay(33L)
                    val cur = _uiState.value
                    val nextF = if (cur.currentFrame >= cur.maxFrame) 1 else cur.currentFrame + 1
                    setFrame(nextF)
                }
            }
        }
    }

    private fun interpolateKeyframes(objects: List<SceneObject>, keyframes: List<KeyframeData>, frame: Int): List<SceneObject> {
        if (keyframes.isEmpty()) return objects
        return objects.map { obj ->
            val objKfs = keyframes.filter { it.objectId == obj.id }.sortedBy { it.frame }
            if (objKfs.isEmpty()) obj
            else {
                val prev = objKfs.lastOrNull { it.frame <= frame } ?: objKfs.first()
                val next = objKfs.firstOrNull { it.frame >= frame } ?: objKfs.last()
                if (prev.frame == next.frame) {
                    obj.copy(location = prev.location, rotationDeg = prev.rotationDeg, scale = prev.scale)
                } else {
                    val t = (frame - prev.frame).toFloat() / (next.frame - prev.frame).toFloat()
                    obj.copy(
                        location = prev.location.lerp(next.location, t),
                        rotationDeg = prev.rotationDeg.lerp(next.rotationDeg, t),
                        scale = prev.scale.lerp(next.scale, t)
                    )
                }
            }
        }
    }

    // --- Python & Add-ons ---
    fun updatePythonScript(code: String) = _uiState.update { it.copy(pythonScript = code) }

    fun runPythonScript() {
        val code = _uiState.value.pythonScript
        val res = pythonRuntime.execute(code)
        _uiState.update { st ->
            val newLogs = buildList {
                add(">>> Running script...")
                addAll(res.output)
                if (res.error != null) add("ERROR: ${res.error}")
                else if (res.output.isEmpty()) add("Script finished successfully.")
            }
            st.copy(pythonLogs = (st.pythonLogs + newLogs).takeLast(60))
        }
    }

    fun toggleAddon(addonId: String) {
        val target = _uiState.value.addons.firstOrNull { it.id == addonId } ?: return
        val nextEnabled = !target.enabled
        if (nextEnabled) {
            pythonRuntime.execute(target.code, addonId = target.id)
        } else {
            _uiState.update { st ->
                st.copy(registeredOperators = st.registeredOperators.filterNot { it.sourceAddonId == target.id })
            }
        }
        _uiState.update { st ->
            st.copy(addons = st.addons.map { if (it.id == addonId) it.copy(enabled = nextEnabled) else it })
        }
    }

    fun runRegisteredOperator(op: RegisteredBpyOperator) {
        pushUndoState()
        val res = pythonRuntime.invokeOperator(op)
        showBanner(
            if (res.success) "Executed ${op.label}"
            else "Operator error: ${res.error}"
        )
    }

    fun installPythonAddon(fileName: String, code: String) {
        val addon = BuiltinAddons.parseAddonMetadata(
            id = "user_${UUID.randomUUID().toString().take(8)}",
            code = code,
            fallbackName = fileName.substringBeforeLast('.'),
            enabled = true
        )
        val res = pythonRuntime.execute(addon.code, addonId = addon.id)
        _uiState.update { st ->
            st.copy(
                addons = listOf(addon) + st.addons,
                statusBanner = if (res.success) "Installed & enabled add-on: ${addon.name}" else "Add-on error: ${res.error}"
            )
        }
    }

    // --- File Import / Export / Save / Render ---
    fun importModelFromUri(context: Context, uri: Uri, displayName: String) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: error("Could not open selected file.")
                if (displayName.endsWith(".py", ignoreCase = true)) {
                    return@withContext "PY:${bytes.decodeToString()}"
                }
                if (displayName.endsWith(".s3d", ignoreCase = true) || displayName.endsWith(".json", ignoreCase = true)) {
                    return@withContext "S3D:${bytes.decodeToString()}"
                }
                ModelImporter.importBytes(displayName, bytes).getOrThrow()
            }
            when (result) {
                is String -> {
                    if (result.startsWith("PY:")) {
                        installPythonAddon(displayName, result.removePrefix("PY:"))
                    } else if (result.startsWith("S3D:")) {
                        val parsed = ProjectSerializer.deserialize(result.removePrefix("S3D:")).getOrNull()
                        if (parsed != null) {
                            pushUndoState()
                            _uiState.update {
                                it.copy(
                                    objects = parsed.first,
                                    keyframes = parsed.second,
                                    graphics = it.graphics.copy(shadingMode = parsed.third),
                                    selectedObjectId = parsed.first.firstOrNull()?.id,
                                    statusBanner = "Opened project $displayName"
                                )
                            }
                        } else showBanner("Invalid .s3d project file.")
                    }
                }
                is List<*> -> {
                    @Suppress("UNCHECKED_CAST")
                    val imported = result as List<SceneObject>
                    pushUndoState()
                    _uiState.update { st ->
                        st.copy(
                            objects = st.objects + imported,
                            selectedObjectId = imported.lastOrNull()?.id ?: st.selectedObjectId,
                            statusBanner = "Imported ${imported.size} object(s) from $displayName"
                        )
                    }
                }
            }
        }.invokeOnCompletion { err ->
            if (err != null) showBanner("Import failed: ${err.message}")
        }
    }

    fun exportModelToUri(context: Context, uri: Uri, format: ExportFormat) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val data = ModelExporter.export(format, _uiState.value.objects)
                    context.contentResolver.openOutputStream(uri)?.use { it.write(data) }
                        ?: error("Unable to open destination file.")
                    data.size
                }
            }
            res.onSuccess { bytes ->
                showBanner("Exported ${format.extension.uppercase()} (${bytes / 1024 + 1} KB)")
            }.onFailure { err ->
                showBanner("Export failed: ${err.message}")
            }
        }
    }

    fun saveProjectToUri(context: Context, uri: Uri) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val json = ProjectSerializer.serialize(
                        _uiState.value.objects,
                        _uiState.value.keyframes,
                        _uiState.value.graphics
                    )
                    context.contentResolver.openOutputStream(uri)?.use { it.write(json.encodeToByteArray()) }
                }
            }
            res.onSuccess { showBanner("Project saved (.s3d)") }
                .onFailure { showBanner("Save failed: ${it.message}") }
        }
    }

    fun setRenderPreviewBitmap(bmp: Bitmap) {
        _uiState.update { it.copy(renderedPreviewBitmap = bmp, activeModal = ActiveModal.RENDER_PREVIEW) }
    }

    fun saveRenderToGallery(context: Context, bmp: Bitmap) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val name = "Studio3D_Render_${System.currentTimeMillis()}.png"
                    val values = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, name)
                        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Studio3D")
                        }
                    }
                    val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                        ?: error("Failed to create gallery entry")
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                    }
                    name
                }
            }
            res.onSuccess { showBanner("Saved render to Pictures/Studio3D/$it") }
                .onFailure { showBanner("Could not save image: ${it.message}") }
        }
    }

    // --- Viewport Touch Callbacks ---
    override fun onCameraChange(camera: CameraState) {
        _uiState.update { it.copy(camera = camera) }
    }

    override fun onTapSelect(ray: Ray) {
        val st = _uiState.value
        val sel = st.selectedObject

        // Edit Mode: pick nearest vertex or face on selected mesh
        if (st.viewportMode == ViewportMode.EDIT && sel?.mesh != null) {
            val m = sel.mesh
            val mat = Mat4.trs(sel.location, sel.rotationDeg, sel.scale)
            var bestVert = -1
            var bestVertDist = Float.MAX_VALUE
            for (i in 0 until m.vertexCount) {
                val wp = mat.transformPoint(Vec3(m.vertices[i * 3], m.vertices[i * 3 + 1], m.vertices[i * 3 + 2]))
                val d = ray.distanceToSegment(wp, wp + Vec3(0.001f, 0f, 0f)).first
                if (d < st.camera.distance * 0.08f && d < bestVertDist) {
                    bestVertDist = d
                    bestVert = i
                }
            }
            var bestFace = -1
            var bestT = Float.MAX_VALUE
            var f = 0
            while (f * 3 + 2 < m.indices.size) {
                val i0 = m.indices[f * 3] * 3; val i1 = m.indices[f * 3 + 1] * 3; val i2 = m.indices[f * 3 + 2] * 3
                val p0 = mat.transformPoint(Vec3(m.vertices[i0], m.vertices[i0 + 1], m.vertices[i0 + 2]))
                val p1 = mat.transformPoint(Vec3(m.vertices[i1], m.vertices[i1 + 1], m.vertices[i1 + 2]))
                val p2 = mat.transformPoint(Vec3(m.vertices[i2], m.vertices[i2 + 1], m.vertices[i2 + 2]))
                val t = ray.intersectTriangle(p0, p1, p2)
                if (t != null && t < bestT) {
                    bestT = t
                    bestFace = f
                }
                f++
            }
            if (bestVert >= 0 || bestFace >= 0) {
                _uiState.update {
                    it.copy(
                        selectedVertexIndex = if (bestVert >= 0) bestVert else it.selectedVertexIndex,
                        selectedFaceIndex = if (bestFace >= 0) bestFace else it.selectedFaceIndex
                    )
                }
                return
            }
        }

        // Pose Mode: pick nearest bone
        if (st.viewportMode == ViewportMode.POSE && sel?.type == SceneObjectType.ARMATURE) {
            val mat = Mat4.trs(sel.location, sel.rotationDeg, sel.scale)
            val deltas = MeshOperations.computeBonePoseMatrices(sel.bones)
            var bestBone: String? = null
            var bestDist = Float.MAX_VALUE
            for (b in sel.bones) {
                val dMat = deltas[b.id] ?: Mat4.identity()
                val h = mat.transformPoint(dMat.transformPoint(b.headLocal))
                val t = mat.transformPoint(dMat.transformPoint(b.tailLocal))
                val dist = ray.distanceToSegment(h, t).first
                if (dist < st.camera.distance * 0.08f && dist < bestDist) {
                    bestDist = dist
                    bestBone = b.id
                }
            }
            if (bestBone != null) {
                _uiState.update { it.copy(selectedBoneId = bestBone) }
                return
            }
        }

        // Object Mode selection
        var hitId: String? = null
        var bestT = Float.MAX_VALUE
        val armatures = st.objects.filter { it.type == SceneObjectType.ARMATURE }.associateBy { it.id }
        for (obj in st.objects) {
            if (!obj.visible) continue
            val mat = Mat4.trs(obj.location, obj.rotationDeg, obj.scale)
            if (obj.type == SceneObjectType.MESH) {
                val eval = MeshOperations.evaluateDisplayMesh(obj, obj.boundArmatureId?.let { armatures[it] }) ?: continue
                var i = 0
                while (i + 2 < eval.indices.size) {
                    val i0 = eval.indices[i] * 3; val i1 = eval.indices[i + 1] * 3; val i2 = eval.indices[i + 2] * 3
                    val p0 = mat.transformPoint(Vec3(eval.vertices[i0], eval.vertices[i0 + 1], eval.vertices[i0 + 2]))
                    val p1 = mat.transformPoint(Vec3(eval.vertices[i1], eval.vertices[i1 + 1], eval.vertices[i1 + 2]))
                    val p2 = mat.transformPoint(Vec3(eval.vertices[i2], eval.vertices[i2 + 1], eval.vertices[i2 + 2]))
                    val t = ray.intersectTriangle(p0, p1, p2)
                    if (t != null && t < bestT) {
                        bestT = t
                        hitId = obj.id
                    }
                    i += 3
                }
            } else {
                val t = ray.intersectSphere(obj.location, 0.55f)
                if (t != null && t < bestT) {
                    bestT = t
                    hitId = obj.id
                }
            }
        }
        if (hitId != null) selectObject(hitId)
    }

    override fun onGizmoAxisDragStart(axis: Int) {
        gizmoSnapshotPushed = false
        _uiState.update { it.copy(activeGizmoAxis = axis) }
    }

    override fun onGizmoDragDelta(axis: Int, deltaWorld: Vec3, screenDx: Float, screenDy: Float) {
        if (!gizmoSnapshotPushed) {
            pushUndoState()
            gizmoSnapshotPushed = true
        }
        val st = _uiState.value
        val sel = st.selectedObject ?: return

        if (st.viewportMode == ViewportMode.POSE && sel.type == SceneObjectType.ARMATURE && st.selectedBoneId != null) {
            val deltaDeg = (screenDx - screenDy) * 0.45f
            val curBone = sel.bones.firstOrNull { it.id == st.selectedBoneId } ?: return
            val nextRot = when (axis) {
                0 -> curBone.poseRotationDeg.copy(x = curBone.poseRotationDeg.x + deltaDeg)
                1 -> curBone.poseRotationDeg.copy(y = curBone.poseRotationDeg.y + deltaDeg)
                else -> curBone.poseRotationDeg.copy(z = curBone.poseRotationDeg.z + deltaDeg)
            }
            updateSelectedBonePose(rotDeg = nextRot)
            return
        }

        when (st.activeTool) {
            TransformTool.ROTATE -> {
                val deltaDeg = (screenDx - screenDy) * 0.45f
                updateSelectedObject { o ->
                    val r = o.rotationDeg
                    o.copy(
                        rotationDeg = when (axis) {
                            0 -> r.copy(x = r.x + deltaDeg)
                            1 -> r.copy(y = r.y + deltaDeg)
                            else -> r.copy(z = r.z + deltaDeg)
                        }
                    )
                }
            }
            TransformTool.SCALE -> {
                val deltaS = (screenDx - screenDy) * 0.006f
                updateSelectedObject { o ->
                    val s = o.scale
                    o.copy(
                        scale = when (axis) {
                            0 -> s.copy(x = (s.x + deltaS).coerceAtLeast(0.05f))
                            1 -> s.copy(y = (s.y + deltaS).coerceAtLeast(0.05f))
                            else -> s.copy(z = (s.z + deltaS).coerceAtLeast(0.05f))
                        }
                    )
                }
            }
            else -> {
                updateSelectedObject { o -> o.copy(location = o.location + deltaWorld) }
            }
        }
    }

    override fun onGizmoDragEnd() {
        gizmoSnapshotPushed = false
        _uiState.update { it.copy(activeGizmoAxis = -1) }
    }

    override fun onSculptStroke(ray: Ray, grabDeltaWorld: Vec3) {
        val st = _uiState.value
        val sel = st.selectedObject ?: return
        val mesh = sel.mesh ?: return
        val mat = Mat4.trs(sel.location, sel.rotationDeg, sel.scale)
        val invMat = mat.inverse()

        var bestT = Float.MAX_VALUE
        var hitWorld: Vec3? = null
        var i = 0
        while (i + 2 < mesh.indices.size) {
            val i0 = mesh.indices[i] * 3; val i1 = mesh.indices[i + 1] * 3; val i2 = mesh.indices[i + 2] * 3
            val p0 = mat.transformPoint(Vec3(mesh.vertices[i0], mesh.vertices[i0 + 1], mesh.vertices[i0 + 2]))
            val p1 = mat.transformPoint(Vec3(mesh.vertices[i1], mesh.vertices[i1 + 1], mesh.vertices[i1 + 2]))
            val p2 = mat.transformPoint(Vec3(mesh.vertices[i2], mesh.vertices[i2 + 1], mesh.vertices[i2 + 2]))
            val t = ray.intersectTriangle(p0, p1, p2)
            if (t != null && t < bestT) {
                bestT = t
                hitWorld = ray.origin + ray.direction * t
            }
            i += 3
        }
        val hit = hitWorld ?: return
        val hitLocal = invMat.transformPoint(hit)
        val grabLocal = invMat.transformDirection(grabDeltaWorld)
        val sculpted = MeshOperations.applySculptBrush(
            mesh = mesh,
            hitLocal = hitLocal,
            brush = st.sculptBrush,
            radius = st.sculptRadius,
            strength = st.sculptStrength,
            grabDeltaLocal = grabLocal
        )
        _uiState.update { state ->
            state.copy(
                sculptCursorPos = hit,
                objects = state.objects.map { if (it.id == sel.id) it.copy(mesh = sculpted) else it }
            )
        }
    }

    override fun onEditVertexDrag(deltaWorld: Vec3) {
        val st = _uiState.value
        val sel = st.selectedObject ?: return
        val mesh = sel.mesh ?: return
        val invMat = Mat4.trs(sel.location, sel.rotationDeg, sel.scale).inverse()
        val deltaLocal = invMat.transformDirection(deltaWorld)
        val moved = MeshOperations.moveVertex(mesh, st.selectedVertexIndex, deltaLocal)
        updateSelectedObject { it.copy(mesh = moved) }
    }

    override fun onAnnotatePoint(worldPoint: Vec3, isStart: Boolean) {
        _uiState.update { st ->
            if (isStart || st.annotations.isEmpty()) {
                val stroke = AnnotationStroke(UUID.randomUUID().toString(), listOf(worldPoint))
                st.copy(annotations = st.annotations + stroke)
            } else {
                val last = st.annotations.last()
                val updated = last.copy(points = last.points + worldPoint)
                st.copy(annotations = st.annotations.dropLast(1) + updated)
            }
        }
    }

    override fun onMeasureDrag(worldPoint: Vec3, isStart: Boolean, isEnd: Boolean) {
        _uiState.update { st ->
            if (isStart || st.measurements.isEmpty()) {
                val line = MeasurementLine(UUID.randomUUID().toString(), worldPoint, worldPoint)
                st.copy(measurements = st.measurements + line)
            } else {
                val last = st.measurements.last()
                val updated = last.copy(end = worldPoint)
                st.copy(
                    measurements = st.measurements.dropLast(1) + updated,
                    statusBanner = if (isEnd) String.format("Measured Distance: %.2f m", updated.distance) else st.statusBanner
                )
            }
        }
    }
}
