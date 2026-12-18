package com.example.engine.render

import android.graphics.Bitmap
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.os.SystemClock
import com.example.engine.math.Mat4
import com.example.engine.math.Vec3
import com.example.engine.model.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.IntBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.*

data class ViewportSceneSnapshot(
    val objects: List<SceneObject>,
    val selectedObjectId: String?,
    val selectedVertexIndex: Int,
    val selectedFaceIndex: Int,
    val selectedBoneId: String?,
    val viewportMode: ViewportMode,
    val activeTool: TransformTool,
    val activeGizmoAxis: Int, // -1 none, 0 X, 1 Y, 2 Z
    val camera: CameraState,
    val graphics: GraphicsSettings,
    val annotations: List<AnnotationStroke>,
    val measurements: List<MeasurementLine>,
    val sculptCursorPos: Vec3?,
    val sculptRadius: Float
)

class GlViewportRenderer(
    private val onStatsUpdated: (RenderStats) -> Unit
) : GLSurfaceView.Renderer {

    @Volatile
    var snapshot: ViewportSceneSnapshot? = null

    @Volatile
    private var pendingCaptureCallback: ((Bitmap) -> Unit)? = null

    var viewportWidth: Int = 1
        private set
    var viewportHeight: Int = 1
        private set

    var lastViewMatrix: Mat4 = Mat4.identity()
        private set
    var lastProjMatrix: Mat4 = Mat4.identity()
        private set

    private var pbrProgram = 0
    private var lineProgram = 0
    private var gridVbo = 0
    private var gridVertexCount = 0

    // Reusable buffers
    private var frameCounter = 0
    private var lastFpsTime = SystemClock.elapsedRealtime()
    private var currentFps = 60

    fun requestRenderCapture(callback: (Bitmap) -> Unit) {
        pendingCaptureCallback = callback
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)

        pbrProgram = buildProgram(PBR_VERTEX_SHADER, PBR_FRAGMENT_SHADER)
        lineProgram = buildProgram(LINE_VERTEX_SHADER, LINE_FRAGMENT_SHADER)
        buildGridGeometry()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewportWidth = width.coerceAtLeast(1)
        viewportHeight = height.coerceAtLeast(1)
        GLES30.glViewport(0, 0, viewportWidth, viewportHeight)
    }

    override fun onDrawFrame(gl: GL10?) {
        val state = snapshot ?: return
        val gfx = state.graphics
        val hdri = gfx.hdriPreset

        val bg = hdri.skyBottomArgb
        val bgR = ((bg ushr 16) and 0xFF) / 255f
        val bgG = ((bg ushr 8) and 0xFF) / 255f
        val bgB = (bg and 0xFF) / 255f
        GLES30.glClearColor(bgR, bgG, bgB, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)

        if (gfx.backfaceCulling) GLES30.glEnable(GLES30.GL_CULL_FACE) else GLES30.glDisable(GLES30.GL_CULL_FACE)

        val aspect = viewportWidth.toFloat() / viewportHeight.toFloat()
        val proj = Mat4.perspective(state.camera.fovDeg, aspect, 0.08f, 180f)
        val eye = state.camera.eyePosition()
        val view = Mat4.lookAt(eye, state.camera.target, Vec3.UNIT_Y)
        lastViewMatrix = view
        lastProjMatrix = proj

        // 1. Draw Floor Grid & Axes
        if (gfx.showGrid) {
            drawGrid(view, proj)
        }

        val armatures = state.objects.filter { it.type == SceneObjectType.ARMATURE }.associateBy { it.id }
        val lights = state.objects.filter { it.type == SceneObjectType.LIGHT && it.visible }
        val primaryLight = lights.firstOrNull()

        var totalVerts = 0
        var totalTris = 0

        // 2. Draw Scene Meshes
        for (obj in state.objects) {
            if (!obj.visible) continue
            val isSelected = obj.id == state.selectedObjectId
            val model = Mat4.trs(obj.location, obj.rotationDeg, obj.scale)

            when (obj.type) {
                SceneObjectType.MESH -> {
                    val evalMesh = MeshOperations.evaluateDisplayMesh(obj, obj.boundArmatureId?.let { armatures[it] }) ?: continue
                    totalVerts += evalMesh.vertexCount
                    totalTris += evalMesh.triangleCount

                    // Soft ground shadow pass when shadows enabled
                    if (gfx.shadowsEnabled && gfx.shadingMode != ShadingMode.WIREFRAME) {
                        drawGroundShadow(evalMesh, model, view, proj, hdri.sunDir)
                    }

                    if (gfx.shadingMode != ShadingMode.WIREFRAME) {
                        drawMeshShaded(evalMesh, obj, model, view, proj, eye, gfx, primaryLight, isSelected)
                    }

                    if (gfx.shadingMode == ShadingMode.WIREFRAME || gfx.wireframeOverlay ||
                        (state.viewportMode == ViewportMode.EDIT && isSelected)
                    ) {
                        val wireColor = when {
                            gfx.shadingMode == ShadingMode.WIREFRAME && isSelected -> floatArrayOf(0.22f, 0.74f, 0.98f, 1f)
                            state.viewportMode == ViewportMode.EDIT && isSelected -> floatArrayOf(0.58f, 0.78f, 1f, 0.65f)
                            else -> floatArrayOf(0.45f, 0.55f, 0.72f, 0.4f)
                        }
                        drawMeshWireframe(evalMesh, model, view, proj, wireColor)
                    } else if (isSelected && gfx.bloomHighlight) {
                        // Sleek glowing cyan silhouette edge matching reference screenshot
                        drawSelectionOutline(evalMesh, model, view, proj)
                    }

                    // Edit mode vertex & face highlight
                    if (state.viewportMode == ViewportMode.EDIT && isSelected) {
                        drawEditModeHighlights(evalMesh, model, view, proj, state.selectedVertexIndex, state.selectedFaceIndex)
                    }
                }
                SceneObjectType.LIGHT -> {
                    drawLightMarker(obj.location, view, proj, isSelected, obj.lightColorArgb)
                }
                SceneObjectType.CAMERA -> {
                    drawCameraMarker(model, view, proj, isSelected)
                }
                SceneObjectType.ARMATURE -> {
                    if (gfx.showBones || isSelected || state.viewportMode == ViewportMode.POSE) {
                        drawArmature(obj, model, view, proj, state.selectedBoneId, isSelected)
                    }
                }
            }
        }

        // 3. Draw Annotations & Measurements
        drawAnnotations(state.annotations, view, proj)
        drawMeasurements(state.measurements, view, proj)

        // 4. Sculpt Brush Cursor
        if (state.viewportMode == ViewportMode.SCULPT && state.sculptCursorPos != null) {
            drawSculptRing(state.sculptCursorPos, state.sculptRadius, view, proj)
        }

        // 5. Transform Gizmo (always rendered on top of scene)
        val selObj = state.objects.firstOrNull { it.id == state.selectedObjectId }
        if (gfx.showGizmo && selObj != null && state.viewportMode != ViewportMode.SCULPT) {
            val gizmoOrigin = if (state.viewportMode == ViewportMode.POSE && selObj.type == SceneObjectType.ARMATURE && state.selectedBoneId != null) {
                val bone = selObj.bones.firstOrNull { it.id == state.selectedBoneId }
                if (bone != null) Mat4.trs(selObj.location, selObj.rotationDeg, selObj.scale).transformPoint(bone.headLocal) else selObj.location
            } else selObj.location
            drawTransformGizmo(gizmoOrigin, state.activeTool, state.activeGizmoAxis, state.camera.distance, view, proj)
        }

        // 6. FPS & Stats Telemetry
        frameCounter++
        val now = SystemClock.elapsedRealtime()
        if (now - lastFpsTime >= 400) {
            currentFps = ((frameCounter * 1000f) / (now - lastFpsTime)).roundToInt().coerceIn(1, 120)
            frameCounter = 0
            lastFpsTime = now
            onStatsUpdated(RenderStats(currentFps, totalVerts, totalTris, state.objects.size))
        }

        // 7. Handle High-Res Render Capture if requested
        pendingCaptureCallback?.let { cb ->
            pendingCaptureCallback = null
            val bmp = readFramebufferBitmap(viewportWidth, viewportHeight)
            cb(bmp)
        }
    }

    private fun drawMeshShaded(
        mesh: MeshData,
        obj: SceneObject,
        model: Mat4,
        view: Mat4,
        proj: Mat4,
        eye: Vec3,
        gfx: GraphicsSettings,
        primaryLight: SceneObject?,
        isSelected: Boolean
    ) {
        GLES30.glUseProgram(pbrProgram)
        val mvp = proj * view * model

        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(pbrProgram, "uMVP"), 1, false, mvp.data, 0)
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(pbrProgram, "uModel"), 1, false, model.data, 0)
        GLES30.glUniform3f(GLES30.glGetUniformLocation(pbrProgram, "uEyePos"), eye.x, eye.y, eye.z)

        val sun = primaryLight?.location?.normalized() ?: gfx.hdriPreset.sunDir.normalized()
        GLES30.glUniform3f(GLES30.glGetUniformLocation(pbrProgram, "uLightDir"), sun.x, sun.y, sun.z)

        val c = obj.material.baseColorArgb
        val r = ((c ushr 16) and 0xFF) / 255f
        val g = ((c ushr 8) and 0xFF) / 255f
        val b = (c and 0xFF) / 255f
        val isMatMode = gfx.shadingMode == ShadingMode.MATERIAL || gfx.shadingMode == ShadingMode.RENDERED
        GLES30.glUniform4f(
            GLES30.glGetUniformLocation(pbrProgram, "uBaseColor"),
            if (isMatMode) r else 0.56f,
            if (isMatMode) g else 0.62f,
            if (isMatMode) b else 0.72f,
            obj.material.opacity
        )
        GLES30.glUniform1f(GLES30.glGetUniformLocation(pbrProgram, "uMetallic"), if (isMatMode) obj.material.metallic else 0.1f)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(pbrProgram, "uRoughness"), if (isMatMode) obj.material.roughness else 0.55f)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(pbrProgram, "uAmbientBoost"), gfx.hdriPreset.ambientBoost)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(pbrProgram, "uFlatShading"), if (obj.material.smoothShading) 0 else 1)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(pbrProgram, "uRimEnabled"), if (gfx.rimLighting) 1 else 0)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(pbrProgram, "uAoEnabled"), if (gfx.ambientOcclusion) 1 else 0)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(pbrProgram, "uSelected"), if (isSelected) 1 else 0)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(pbrProgram, "uTexPattern"), if (isMatMode) obj.material.texturePattern.ordinal else 0)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(pbrProgram, "uTexScale"), obj.material.textureScale)

        val em = obj.material.emissionColorArgb
        GLES30.glUniform3f(
            GLES30.glGetUniformLocation(pbrProgram, "uEmission"),
            ((em ushr 16) and 0xFF) / 255f * obj.material.emissionStrength,
            ((em ushr 8) and 0xFF) / 255f * obj.material.emissionStrength,
            (em and 0xFF) / 255f * obj.material.emissionStrength
        )

        val vBuf = toFloatBuffer(mesh.vertices)
        val nBuf = toFloatBuffer(mesh.normals)
        val uvData = if (mesh.uvs.size == mesh.vertexCount * 2) mesh.uvs else FloatArray(mesh.vertexCount * 2)
        val uvBuf = toFloatBuffer(uvData)
        val iBuf = toIntBuffer(mesh.indices)

        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 0, vBuf)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, 0, nBuf)
        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(2, 2, GLES30.GL_FLOAT, false, 0, uvBuf)

        GLES30.glDrawElements(GLES30.GL_TRIANGLES, mesh.indices.size, GLES30.GL_UNSIGNED_INT, iBuf)

        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
        GLES30.glDisableVertexAttribArray(2)
    }

    private fun drawGroundShadow(mesh: MeshData, model: Mat4, view: Mat4, proj: Mat4, sunDir: Vec3) {
        val shadowMat = FloatArray(16)
        val l = sunDir.normalized()
        val ly = l.y.coerceAtLeast(0.35f)
        // Planar projection onto y = -1.01
        val planeY = -1.005f
        val d = model.data
        // Simple flattened shadow matrix in world space
        val flatten = Mat4(
            floatArrayOf(
                1f, 0f, 0f, 0f,
                -l.x / ly, 0.001f, -l.z / ly, 0f,
                0f, 0f, 1f, 0f,
                0f, planeY, 0f, 1f
            )
        )
        val mvp = proj * view * flatten * model
        System.arraycopy(mvp.data, 0, shadowMat, 0, 16)

        GLES30.glUseProgram(lineProgram)
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(lineProgram, "uMVP"), 1, false, shadowMat, 0)
        GLES30.glUniform4f(GLES30.glGetUniformLocation(lineProgram, "uColor"), 0.02f, 0.03f, 0.06f, 0.38f)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(lineProgram, "uPointSize"), 1f)

        val vBuf = toFloatBuffer(mesh.vertices)
        val iBuf = toIntBuffer(mesh.indices)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 0, vBuf)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, mesh.indices.size, GLES30.GL_UNSIGNED_INT, iBuf)
        GLES30.glDisableVertexAttribArray(0)
    }

    private fun drawSelectionOutline(mesh: MeshData, model: Mat4, view: Mat4, proj: Mat4) {
        // Draw crisp glowing cyan edges along mesh triangles
        val edges = buildEdgeLines(mesh)
        if (edges.isEmpty()) return
        GLES30.glLineWidth(2.6f)
        drawLineArray(edges, model, view, proj, floatArrayOf(0.24f, 0.78f, 1.0f, 0.92f))
        GLES30.glLineWidth(1f)
    }

    private fun drawMeshWireframe(mesh: MeshData, model: Mat4, view: Mat4, proj: Mat4, color: FloatArray) {
        val lines = buildEdgeLines(mesh)
        if (lines.isEmpty()) return
        GLES30.glLineWidth(1.5f)
        drawLineArray(lines, model, view, proj, color)
        GLES30.glLineWidth(1f)
    }

    private fun buildEdgeLines(mesh: MeshData): FloatArray {
        val out = FloatArray(mesh.indices.size * 2 * 3)
        var ptr = 0
        var i = 0
        val v = mesh.vertices
        while (i + 2 < mesh.indices.size) {
            val a = mesh.indices[i] * 3
            val b = mesh.indices[i + 1] * 3
            val c = mesh.indices[i + 2] * 3
            if (a + 2 < v.size && b + 2 < v.size && c + 2 < v.size) {
                // a-b
                out[ptr++] = v[a]; out[ptr++] = v[a + 1]; out[ptr++] = v[a + 2]
                out[ptr++] = v[b]; out[ptr++] = v[b + 1]; out[ptr++] = v[b + 2]
                // b-c
                out[ptr++] = v[b]; out[ptr++] = v[b + 1]; out[ptr++] = v[b + 2]
                out[ptr++] = v[c]; out[ptr++] = v[c + 1]; out[ptr++] = v[c + 2]
                // c-a
                out[ptr++] = v[c]; out[ptr++] = v[c + 1]; out[ptr++] = v[c + 2]
                out[ptr++] = v[a]; out[ptr++] = v[a + 1]; out[ptr++] = v[a + 2]
            }
            i += 3
        }
        return if (ptr == out.size) out else out.copyOf(ptr)
    }

    private fun drawEditModeHighlights(
        mesh: MeshData,
        model: Mat4,
        view: Mat4,
        proj: Mat4,
        selectedVertex: Int,
        selectedFace: Int
    ) {
        val mvp = proj * view * model
        GLES30.glUseProgram(lineProgram)
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(lineProgram, "uMVP"), 1, false, mvp.data, 0)

        // All vertices as small sky-blue points
        GLES30.glUniform4f(GLES30.glGetUniformLocation(lineProgram, "uColor"), 0.4f, 0.8f, 1f, 0.9f)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(lineProgram, "uPointSize"), 10f)
        val vBuf = toFloatBuffer(mesh.vertices)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 0, vBuf)
        GLES30.glDrawArrays(GLES30.GL_POINTS, 0, mesh.vertexCount)

        // Highlight active vertex
        if (selectedVertex in 0 until mesh.vertexCount) {
            val selV = floatArrayOf(
                mesh.vertices[selectedVertex * 3],
                mesh.vertices[selectedVertex * 3 + 1],
                mesh.vertices[selectedVertex * 3 + 2]
            )
            GLES30.glUniform4f(GLES30.glGetUniformLocation(lineProgram, "uColor"), 1f, 0.72f, 0.15f, 1f)
            GLES30.glUniform1f(GLES30.glGetUniformLocation(lineProgram, "uPointSize"), 20f)
            GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 0, toFloatBuffer(selV))
            GLES30.glDrawArrays(GLES30.GL_POINTS, 0, 1)
        }

        // Highlight active face
        if (selectedFace >= 0 && selectedFace * 3 + 2 < mesh.indices.size) {
            val i0 = mesh.indices[selectedFace * 3] * 3
            val i1 = mesh.indices[selectedFace * 3 + 1] * 3
            val i2 = mesh.indices[selectedFace * 3 + 2] * 3
            val tri = floatArrayOf(
                mesh.vertices[i0], mesh.vertices[i0 + 1], mesh.vertices[i0 + 2],
                mesh.vertices[i1], mesh.vertices[i1 + 1], mesh.vertices[i1 + 2],
                mesh.vertices[i2], mesh.vertices[i2 + 1], mesh.vertices[i2 + 2]
            )
            GLES30.glUniform4f(GLES30.glGetUniformLocation(lineProgram, "uColor"), 1f, 0.55f, 0.1f, 0.45f)
            GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 0, toFloatBuffer(tri))
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
        }
        GLES30.glDisableVertexAttribArray(0)
    }

    private fun drawArmature(
        armature: SceneObject,
        model: Mat4,
        view: Mat4,
        proj: Mat4,
        selectedBoneId: String?,
        isArmSelected: Boolean
    ) {
        val boneDeltas = MeshOperations.computeBonePoseMatrices(armature.bones)
        GLES30.glClear(GLES30.GL_DEPTH_BUFFER_BIT)
        for (bone in armature.bones) {
            val delta = boneDeltas[bone.id] ?: Mat4.identity()
            val h = delta.transformPoint(bone.headLocal)
            val t = delta.transformPoint(bone.tailLocal)
            val dir = (t - h)
            val len = dir.length().coerceAtLeast(0.05f)
            val up = dir / len
            val side1 = (if (abs(up.x) < 0.8f) Vec3.UNIT_X else Vec3.UNIT_Z).cross(up).normalized() * (len * 0.14f)
            val side2 = up.cross(side1).normalized() * (len * 0.14f)
            val mid = h + dir * 0.25f

            val p1 = mid + side1; val p2 = mid + side2; val p3 = mid - side1; val p4 = mid - side2
            val lines = floatArrayOf(
                h.x, h.y, h.z, p1.x, p1.y, p1.z,
                h.x, h.y, h.z, p2.x, p2.y, p2.z,
                h.x, h.y, h.z, p3.x, p3.y, p3.z,
                h.x, h.y, h.z, p4.x, p4.y, p4.z,
                t.x, t.y, t.z, p1.x, p1.y, p1.z,
                t.x, t.y, t.z, p2.x, p2.y, p2.z,
                t.x, t.y, t.z, p3.x, p3.y, p3.z,
                t.x, t.y, t.z, p4.x, p4.y, p4.z,
                p1.x, p1.y, p1.z, p2.x, p2.y, p2.z,
                p2.x, p2.y, p2.z, p3.x, p3.y, p3.z,
                p3.x, p3.y, p3.z, p4.x, p4.y, p4.z,
                p4.x, p4.y, p4.z, p1.x, p1.y, p1.z
            )
            val boneSelected = bone.id == selectedBoneId
            val color = when {
                boneSelected -> floatArrayOf(1f, 0.78f, 0.18f, 1f)
                isArmSelected -> floatArrayOf(0.18f, 0.92f, 0.68f, 0.95f)
                else -> floatArrayOf(0.45f, 0.75f, 0.65f, 0.75f)
            }
            GLES30.glLineWidth(if (boneSelected) 3.2f else 2.2f)
            drawLineArray(lines, model, view, proj, color)
        }
        GLES30.glLineWidth(1f)
    }

    private fun drawTransformGizmo(
        origin: Vec3,
        tool: TransformTool,
        activeAxis: Int,
        camDist: Float,
        view: Mat4,
        proj: Mat4
    ) {
        GLES30.glClear(GLES30.GL_DEPTH_BUFFER_BIT)
        val s = (camDist * 0.22f).coerceIn(0.6f, 3.0f)
        val model = Mat4.translation(origin)

        val xCol = if (activeAxis == 0) floatArrayOf(1f, 0.65f, 0.65f, 1f) else floatArrayOf(1f, 0.24f, 0.34f, 1f)
        val yCol = if (activeAxis == 1) floatArrayOf(0.65f, 1f, 0.72f, 1f) else floatArrayOf(0.18f, 0.9f, 0.42f, 1f)
        val zCol = if (activeAxis == 2) floatArrayOf(0.65f, 0.85f, 1f, 1f) else floatArrayOf(0.18f, 0.55f, 1f, 1f)

        GLES30.glLineWidth(5.5f)
        if (tool == TransformTool.ROTATE) {
            drawCircleAxis(model, view, proj, s * 0.9f, 0, xCol)
            drawCircleAxis(model, view, proj, s * 0.9f, 1, yCol)
            drawCircleAxis(model, view, proj, s * 0.9f, 2, zCol)
        } else {
            // Axis shafts + arrowheads
            val tip = s * 0.16f
            drawLineArray(
                floatArrayOf(
                    0f, 0f, 0f, s, 0f, 0f,
                    s, 0f, 0f, s - tip, tip * 0.45f, 0f,
                    s, 0f, 0f, s - tip, -tip * 0.45f, 0f
                ), model, view, proj, xCol
            )
            drawLineArray(
                floatArrayOf(
                    0f, 0f, 0f, 0f, s, 0f,
                    0f, s, 0f, tip * 0.45f, s - tip, 0f,
                    0f, s, 0f, -tip * 0.45f, s - tip, 0f
                ), model, view, proj, yCol
            )
            drawLineArray(
                floatArrayOf(
                    0f, 0f, 0f, 0f, 0f, s,
                    0f, 0f, s, 0f, tip * 0.45f, s - tip,
                    0f, 0f, s, 0f, -tip * 0.45f, s - tip
                ), model, view, proj, zCol
            )
        }
        // Center pivot dot
        val mvp = proj * view * model
        GLES30.glUseProgram(lineProgram)
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(lineProgram, "uMVP"), 1, false, mvp.data, 0)
        GLES30.glUniform4f(GLES30.glGetUniformLocation(lineProgram, "uColor"), 0.95f, 0.97f, 1f, 1f)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(lineProgram, "uPointSize"), 16f)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 0, toFloatBuffer(floatArrayOf(0f, 0f, 0f)))
        GLES30.glDrawArrays(GLES30.GL_POINTS, 0, 1)
        GLES30.glDisableVertexAttribArray(0)
        GLES30.glLineWidth(1f)
    }

    private fun drawCircleAxis(model: Mat4, view: Mat4, proj: Mat4, r: Float, axis: Int, color: FloatArray) {
        val segs = 40
        val pts = FloatArray(segs * 2 * 3)
        for (i in 0 until segs) {
            val a0 = (i.toFloat() / segs) * 2f * PI.toFloat()
            val a1 = ((i + 1).toFloat() / segs) * 2f * PI.toFloat()
            val c0 = cos(a0) * r; val s0 = sin(a0) * r
            val c1 = cos(a1) * r; val s1 = sin(a1) * r
            val b = i * 6
            when (axis) {
                0 -> {
                    pts[b] = 0f; pts[b + 1] = c0; pts[b + 2] = s0
                    pts[b + 3] = 0f; pts[b + 4] = c1; pts[b + 5] = s1
                }
                1 -> {
                    pts[b] = c0; pts[b + 1] = 0f; pts[b + 2] = s0
                    pts[b + 3] = c1; pts[b + 4] = 0f; pts[b + 5] = s1
                }
                else -> {
                    pts[b] = c0; pts[b + 1] = s0; pts[b + 2] = 0f
                    pts[b + 3] = c1; pts[b + 4] = s1; pts[b + 5] = 0f
                }
            }
        }
        drawLineArray(pts, model, view, proj, color)
    }

    private fun drawLightMarker(pos: Vec3, view: Mat4, proj: Mat4, isSelected: Boolean, colorArgb: Int) {
        val r = ((colorArgb ushr 16) and 0xFF) / 255f
        val g = ((colorArgb ushr 8) and 0xFF) / 255f
        val b = (colorArgb and 0xFF) / 255f
        val model = Mat4.translation(pos)
        val col = if (isSelected) floatArrayOf(1f, 0.9f, 0.35f, 1f) else floatArrayOf(r, g, b, 0.9f)
        val d = 0.25f
        val lines = floatArrayOf(
            -d, 0f, 0f, d, 0f, 0f,
            0f, -d, 0f, 0f, d, 0f,
            0f, 0f, -d, 0f, 0f, d,
            -d * 0.6f, -d * 0.6f, 0f, d * 0.6f, d * 0.6f, 0f
        )
        GLES30.glLineWidth(2.5f)
        drawLineArray(lines, model, view, proj, col)
        GLES30.glLineWidth(1f)
    }

    private fun drawCameraMarker(model: Mat4, view: Mat4, proj: Mat4, isSelected: Boolean) {
        val col = if (isSelected) floatArrayOf(0.24f, 0.78f, 1f, 1f) else floatArrayOf(0.75f, 0.8f, 0.9f, 0.8f)
        val lines = floatArrayOf(
            0f, 0f, 0f, -0.3f, 0.22f, -0.55f,
            0f, 0f, 0f, 0.3f, 0.22f, -0.55f,
            0f, 0f, 0f, 0.3f, -0.22f, -0.55f,
            0f, 0f, 0f, -0.3f, -0.22f, -0.55f,
            -0.3f, 0.22f, -0.55f, 0.3f, 0.22f, -0.55f,
            0.3f, 0.22f, -0.55f, 0.3f, -0.22f, -0.55f,
            0.3f, -0.22f, -0.55f, -0.3f, -0.22f, -0.55f,
            -0.3f, -0.22f, -0.55f, -0.3f, 0.22f, -0.55f
        )
        GLES30.glLineWidth(2.2f)
        drawLineArray(lines, model, view, proj, col)
        GLES30.glLineWidth(1f)
    }

    private fun drawAnnotations(strokes: List<AnnotationStroke>, view: Mat4, proj: Mat4) {
        if (strokes.isEmpty()) return
        GLES30.glLineWidth(4f)
        for (st in strokes) {
            if (st.points.size < 2) continue
            val pts = FloatArray((st.points.size - 1) * 6)
            for (i in 0 until st.points.size - 1) {
                val a = st.points[i]; val b = st.points[i + 1]
                pts[i * 6] = a.x; pts[i * 6 + 1] = a.y; pts[i * 6 + 2] = a.z
                pts[i * 6 + 3] = b.x; pts[i * 6 + 4] = b.y; pts[i * 6 + 5] = b.z
            }
            drawLineArray(pts, Mat4.identity(), view, proj, floatArrayOf(0.22f, 0.78f, 1f, 1f))
        }
        GLES30.glLineWidth(1f)
    }

    private fun drawMeasurements(lines: List<MeasurementLine>, view: Mat4, proj: Mat4) {
        if (lines.isEmpty()) return
        GLES30.glLineWidth(4f)
        for (m in lines) {
            drawLineArray(
                floatArrayOf(m.start.x, m.start.y, m.start.z, m.end.x, m.end.y, m.end.z),
                Mat4.identity(),
                view,
                proj,
                floatArrayOf(1f, 0.78f, 0.2f, 1f)
            )
        }
        GLES30.glLineWidth(1f)
    }

    private fun drawSculptRing(center: Vec3, radius: Float, view: Mat4, proj: Mat4) {
        GLES30.glLineWidth(3f)
        drawCircleAxis(Mat4.translation(center), view, proj, radius, 1, floatArrayOf(0.96f, 0.62f, 0.05f, 0.9f))
        GLES30.glLineWidth(1f)
    }

    private fun drawGrid(view: Mat4, proj: Mat4) {
        val mvp = proj * view
        GLES30.glUseProgram(lineProgram)
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(lineProgram, "uMVP"), 1, false, mvp.data, 0)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(lineProgram, "uPointSize"), 1f)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, gridVbo)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 0, 0)

        GLES30.glLineWidth(1.2f)
        GLES30.glUniform4f(GLES30.glGetUniformLocation(lineProgram, "uColor"), 0.20f, 0.25f, 0.34f, 0.55f)
        GLES30.glDrawArrays(GLES30.GL_LINES, 0, gridVertexCount)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glDisableVertexAttribArray(0)

        // Draw primary X (Red) and Z (Green/Cyan) floor axes matching reference screenshot
        GLES30.glLineWidth(2.2f)
        drawLineArray(floatArrayOf(-16f, 0.002f, 0f, 16f, 0.002f, 0f), Mat4.identity(), view, proj, floatArrayOf(0.92f, 0.26f, 0.32f, 0.85f))
        drawLineArray(floatArrayOf(0f, 0.002f, -16f, 0f, 0.002f, 16f), Mat4.identity(), view, proj, floatArrayOf(0.18f, 0.86f, 0.42f, 0.85f))
        GLES30.glLineWidth(1f)
    }

    private fun buildGridGeometry() {
        val pts = ArrayList<Float>()
        val half = 16
        for (i in -half..half) {
            if (i == 0) continue
            val f = i.toFloat()
            pts.addAll(listOf(f, 0f, -half.toFloat(), f, 0f, half.toFloat()))
            pts.addAll(listOf(-half.toFloat(), 0f, f, half.toFloat(), 0f, f))
        }
        gridVertexCount = pts.size / 3
        val buf = toFloatBuffer(pts.toFloatArray())
        val vbos = IntArray(1)
        GLES30.glGenBuffers(1, vbos, 0)
        gridVbo = vbos[0]
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, gridVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, pts.size * 4, buf, GLES30.GL_STATIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    private fun drawLineArray(pts: FloatArray, model: Mat4, view: Mat4, proj: Mat4, color: FloatArray) {
        val mvp = proj * view * model
        GLES30.glUseProgram(lineProgram)
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(lineProgram, "uMVP"), 1, false, mvp.data, 0)
        GLES30.glUniform4f(GLES30.glGetUniformLocation(lineProgram, "uColor"), color[0], color[1], color[2], color[3])
        GLES30.glUniform1f(GLES30.glGetUniformLocation(lineProgram, "uPointSize"), 4f)
        val vBuf = toFloatBuffer(pts)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 0, vBuf)
        GLES30.glDrawArrays(GLES30.GL_LINES, 0, pts.size / 3)
        GLES30.glDisableVertexAttribArray(0)
    }

    private fun readFramebufferBitmap(width: Int, height: Int): Bitmap {
        val buf = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())
        GLES30.glReadPixels(0, 0, width, height, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
        val pixels = IntArray(width * height)
        val tmp = IntArray(width * height)
        buf.asIntBuffer().get(tmp)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val rgba = tmp[y * width + x]
                val r = rgba and 0xFF
                val g = (rgba ushr 8) and 0xFF
                val b = (rgba ushr 16) and 0xFF
                val a = (rgba ushr 24) and 0xFF
                pixels[(height - 1 - y) * width + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    private fun toFloatBuffer(data: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(data)
            position(0)
        }

    private fun toIntBuffer(data: IntArray): IntBuffer =
        ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).asIntBuffer().apply {
            put(data)
            position(0)
        }

    private fun buildProgram(vsSrc: String, fsSrc: String): Int {
        val vs = compileShader(GLES30.GL_VERTEX_SHADER, vsSrc)
        val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, fsSrc)
        val prog = GLES30.glCreateProgram()
        GLES30.glAttachShader(prog, vs)
        GLES30.glAttachShader(prog, fs)
        GLES30.glLinkProgram(prog)
        return prog
    }

    private fun compileShader(type: Int, src: String): Int {
        val s = GLES30.glCreateShader(type)
        GLES30.glShaderSource(s, src)
        GLES30.glCompileShader(s)
        return s
    }

    companion object {
        private const val PBR_VERTEX_SHADER = """#version 300 es
            layout(location = 0) in vec3 aPos;
            layout(location = 1) in vec3 aNormal;
            layout(location = 2) in vec2 aUV;

            uniform mat4 uMVP;
            uniform mat4 uModel;

            out vec3 vWorldPos;
            out vec3 vWorldNormal;
            out vec2 vUV;

            void main() {
                vec4 worldPos = uModel * vec4(aPos, 1.0);
                vWorldPos = worldPos.xyz;
                vWorldNormal = normalize(mat3(uModel) * aNormal);
                vUV = aUV;
                gl_Position = uMVP * vec4(aPos, 1.0);
            }
        """

        private const val PBR_FRAGMENT_SHADER = """#version 300 es
            precision highp float;

            in vec3 vWorldPos;
            in vec3 vWorldNormal;
            in vec2 vUV;

            uniform vec3 uEyePos;
            uniform vec3 uLightDir;
            uniform vec4 uBaseColor;
            uniform float uMetallic;
            uniform float uRoughness;
            uniform float uAmbientBoost;
            uniform int uFlatShading;
            uniform int uRimEnabled;
            uniform int uAoEnabled;
            uniform int uSelected;
            uniform int uTexPattern;
            uniform float uTexScale;
            uniform vec3 uEmission;

            out vec4 fragColor;

            vec3 evalPattern(vec3 base, vec2 uv, int pattern, float scale) {
                if (pattern == 1) { // Checker
                    vec2 c = floor(uv * scale);
                    float chk = mod(c.x + c.y, 2.0);
                    return mix(base * 0.45, base * 1.15, chk);
                } else if (pattern == 2) { // UV Grid
                    vec2 f = fract(uv * scale);
                    float edge = step(0.08, f.x) * step(0.08, f.y);
                    return mix(vec3(0.22, 0.78, 1.0), base, edge);
                } else if (pattern == 3) { // Brushed Metal
                    float streak = sin(uv.y * scale * 28.0) * 0.08 + sin(uv.x * scale * 6.0) * 0.04;
                    return clamp(base + streak, 0.0, 1.0);
                } else if (pattern == 4) { // Wood Grain
                    float rings = sin((uv.x * 2.0 + sin(uv.y * 5.0) * 0.2) * scale * 4.0) * 0.5 + 0.5;
                    return mix(base * 0.55, base * 1.12, rings);
                } else if (pattern == 5) { // Marble
                    float vein = abs(sin((uv.x + uv.y) * scale * 3.0 + sin(uv.x * 12.0) * 0.5));
                    return mix(base * 1.2, base * 0.65, smoothstep(0.1, 0.85, vein));
                }
                return base;
            }

            void main() {
                vec3 N = (uFlatShading == 1)
                    ? normalize(cross(dFdx(vWorldPos), dFdy(vWorldPos)))
                    : normalize(vWorldNormal);
                if (!gl_FrontFacing) N = -N;

                vec3 V = normalize(uEyePos - vWorldPos);
                vec3 L = normalize(uLightDir);
                vec3 H = normalize(L + V);

                vec3 albedo = evalPattern(uBaseColor.rgb, vUV, uTexPattern, uTexScale);
                float diff = max(dot(N, L), 0.0);
                float fill = max(dot(N, normalize(vec3(-L.x, 0.35, -L.z))), 0.0) * 0.32;

                float shininess = mix(96.0, 6.0, clamp(uRoughness, 0.02, 1.0));
                float specPow = pow(max(dot(N, H), 0.0), shininess);
                vec3 specColor = mix(vec3(0.04), albedo, uMetallic);
                vec3 specular = specColor * specPow * mix(1.6, 0.35, uRoughness);

                // Hemisphere ambient + subtle AO near ground
                float hemi = N.y * 0.5 + 0.5;
                vec3 envColor = mix(vec3(0.09, 0.12, 0.18), vec3(0.45, 0.58, 0.82), hemi);
                float ao = (uAoEnabled == 1) ? clamp(0.68 + 0.32 * smoothstep(-1.0, 1.0, vWorldPos.y), 0.5, 1.0) : 1.0;

                vec3 col = albedo * (envColor * (0.65 + uAmbientBoost) + diff * 0.88 + fill) * ao + specular;

                if (uRimEnabled == 1) {
                    float fresnel = pow(1.0 - max(dot(N, V), 0.0), 3.0);
                    vec3 rimCol = (uSelected == 1) ? vec3(0.24, 0.72, 1.0) : vec3(0.35, 0.52, 0.82);
                    col += rimCol * fresnel * (uSelected == 1 ? 0.55 : 0.28);
                }

                col += uEmission;
                // Subtle Reinhard tone mapping
                col = col / (col + vec3(0.85));
                col = pow(col, vec3(1.0 / 1.15));
                fragColor = vec4(col, uBaseColor.a);
            }
        """

        private const val LINE_VERTEX_SHADER = """#version 300 es
            layout(location = 0) in vec3 aPos;
            uniform mat4 uMVP;
            uniform float uPointSize;
            void main() {
                gl_Position = uMVP * vec4(aPos, 1.0);
                gl_PointSize = uPointSize;
            }
        """

        private const val LINE_FRAGMENT_SHADER = """#version 300 es
            precision mediump float;
            uniform vec4 uColor;
            out vec4 fragColor;
            void main() {
                fragColor = uColor;
            }
        """
    }
}
