package com.example.engine.render

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLSurfaceView
import android.view.MotionEvent
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.example.engine.math.Mat4
import com.example.engine.math.Ray
import com.example.engine.math.Vec3
import com.example.engine.math.screenPointToRay
import com.example.engine.model.*
import kotlin.math.*

interface ViewportInteractionCallbacks {
    fun onCameraChange(camera: CameraState)
    fun onTapSelect(ray: Ray)
    fun onGizmoAxisDragStart(axis: Int)
    fun onGizmoDragDelta(axis: Int, deltaWorld: Vec3, screenDx: Float, screenDy: Float)
    fun onGizmoDragEnd()
    fun onSculptStroke(ray: Ray, grabDeltaWorld: Vec3)
    fun onEditVertexDrag(deltaWorld: Vec3)
    fun onAnnotatePoint(worldPoint: Vec3, isStart: Boolean)
    fun onMeasureDrag(worldPoint: Vec3, isStart: Boolean, isEnd: Boolean)
}

@Composable
fun ViewportGLView(
    snapshot: ViewportSceneSnapshot,
    callbacks: ViewportInteractionCallbacks,
    onStatsUpdated: (RenderStats) -> Unit,
    onRendererReady: (GlViewportRenderer) -> Unit,
    modifier: Modifier = Modifier
) {
    val latestSnapshot by rememberUpdatedState(snapshot)
    val latestCallbacks by rememberUpdatedState(callbacks)

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            TouchGlSurfaceView(ctx, onStatsUpdated).also { view ->
                onRendererReady(view.renderer)
            }
        },
        update = { view ->
            view.renderer.snapshot = latestSnapshot
            view.callbacks = latestCallbacks
            view.requestRender()
        }
    )
}

private class TouchGlSurfaceView(
    context: Context,
    onStatsUpdated: (RenderStats) -> Unit
) : GLSurfaceView(context) {

    val renderer = GlViewportRenderer(onStatsUpdated)
    var callbacks: ViewportInteractionCallbacks? = null

    private var activePointerCount = 0
    private var lastX = 0f
    private var lastY = 0f
    private var downX = 0f
    private var downY = 0f
    private var movedDist = 0f

    private var lastPinchDist = 0f
    private var lastMidX = 0f
    private var lastMidY = 0f

    private var draggingAxis = -1
    private var sculptingActive = false
    private var draggingVertex = false
    private var annotatingActive = false
    private var measuringActive = false

    init {
        setEGLContextClientVersion(3)
        setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        setRenderer(renderer)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val snap = renderer.snapshot ?: return true
        val cb = callbacks ?: return true

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerCount = 1
                lastX = event.x; lastY = event.y
                downX = event.x; downY = event.y
                movedDist = 0f

                val ray = screenPointToRay(
                    event.x, event.y,
                    renderer.viewportWidth.toFloat(),
                    renderer.viewportHeight.toFloat(),
                    renderer.lastViewMatrix,
                    renderer.lastProjMatrix
                )

                // Check gizmo hit first if in Move/Rotate/Scale
                val selObj = snap.objects.firstOrNull { it.id == snap.selectedObjectId }
                if (selObj != null && snap.graphics.showGizmo && snap.viewportMode != ViewportMode.SCULPT) {
                    val gizmoOrigin = if (snap.viewportMode == ViewportMode.POSE && selObj.type == SceneObjectType.ARMATURE && snap.selectedBoneId != null) {
                        val b = selObj.bones.firstOrNull { it.id == snap.selectedBoneId }
                        if (b != null) Mat4.trs(selObj.location, selObj.rotationDeg, selObj.scale).transformPoint(b.headLocal) else selObj.location
                    } else selObj.location
                    val hitAxis = hitTestGizmo(ray, gizmoOrigin, snap.camera.distance, snap.activeTool)
                    if (hitAxis >= 0) {
                        draggingAxis = hitAxis
                        cb.onGizmoAxisDragStart(hitAxis)
                        return true
                    }
                }

                // Check Annotate / Measure
                if (snap.activeTool == TransformTool.ANNOTATE) {
                    ray.intersectPlane(snap.camera.target, Vec3.UNIT_Y)?.let { pt ->
                        annotatingActive = true
                        cb.onAnnotatePoint(pt, isStart = true)
                        return true
                    }
                }
                if (snap.activeTool == TransformTool.MEASURE) {
                    ray.intersectPlane(Vec3.ZERO, Vec3.UNIT_Y)?.let { pt ->
                        measuringActive = true
                        cb.onMeasureDrag(pt, isStart = true, isEnd = false)
                        return true
                    }
                }

                // Check Sculpt stroke start
                if (snap.viewportMode == ViewportMode.SCULPT && selObj != null) {
                    if (rayHitsObject(ray, selObj)) {
                        sculptingActive = true
                        cb.onSculptStroke(ray, Vec3.ZERO)
                        return true
                    }
                }

                // Check Edit Mode vertex drag
                if (snap.viewportMode == ViewportMode.EDIT && selObj != null && snap.selectedVertexIndex >= 0) {
                    val eval = selObj.mesh
                    if (eval != null && snap.selectedVertexIndex < eval.vertexCount) {
                        val localV = Vec3(
                            eval.vertices[snap.selectedVertexIndex * 3],
                            eval.vertices[snap.selectedVertexIndex * 3 + 1],
                            eval.vertices[snap.selectedVertexIndex * 3 + 2]
                        )
                        val worldV = Mat4.trs(selObj.location, selObj.rotationDeg, selObj.scale).transformPoint(localV)
                        val distToRay = ray.distanceToSegment(worldV, worldV + Vec3(0.001f, 0f, 0f)).first
                        if (distToRay < snap.camera.distance * 0.08f) {
                            draggingVertex = true
                            return true
                        }
                    }
                }
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                activePointerCount = event.pointerCount
                draggingAxis = -1
                sculptingActive = false
                draggingVertex = false
                annotatingActive = false
                measuringActive = false
                if (event.pointerCount >= 2) {
                    lastPinchDist = pinchDistance(event)
                    lastMidX = (event.getX(0) + event.getX(1)) * 0.5f
                    lastMidY = (event.getY(0) + event.getY(1)) * 0.5f
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount >= 2) {
                    val newPinch = pinchDistance(event)
                    val newMidX = (event.getX(0) + event.getX(1)) * 0.5f
                    val newMidY = (event.getY(0) + event.getY(1)) * 0.5f

                    val pinchRatio = if (lastPinchDist > 10f) lastPinchDist / newPinch.coerceAtLeast(10f) else 1f
                    val panDx = newMidX - lastMidX
                    val panDy = newMidY - lastMidY

                    val cam = snap.camera
                    val newDist = (cam.distance * pinchRatio).coerceIn(1.2f, 45f)
                    val yawRad = Math.toRadians(cam.yawDeg.toDouble()).toFloat()
                    val right = Vec3(cos(yawRad), 0f, -sin(yawRad))
                    val eye = cam.eyePosition()
                    val forward = (cam.target - eye).normalized()
                    val up = right.cross(forward).normalized()
                    val panScale = cam.distance * 0.0016f
                    val newTarget = cam.target - right * (panDx * panScale) + up * (panDy * panScale)

                    cb.onCameraChange(cam.copy(target = newTarget, distance = newDist))
                    lastPinchDist = newPinch
                    lastMidX = newMidX
                    lastMidY = newMidY
                } else {
                    val dx = event.x - lastX
                    val dy = event.y - lastY
                    movedDist += hypot(dx, dy)
                    lastX = event.x; lastY = event.y

                    val ray = screenPointToRay(
                        event.x, event.y,
                        renderer.viewportWidth.toFloat(),
                        renderer.viewportHeight.toFloat(),
                        renderer.lastViewMatrix,
                        renderer.lastProjMatrix
                    )

                    when {
                        draggingAxis >= 0 -> {
                            val sensitivity = snap.camera.distance * 0.0038f
                            val yawRad = Math.toRadians(snap.camera.yawDeg.toDouble()).toFloat()
                            val camRight = Vec3(cos(yawRad), 0f, -sin(yawRad))
                            val worldDelta = when (draggingAxis) {
                                0 -> Vec3(dx * camRight.x * sensitivity, 0f, 0f).let {
                                    val sign = if (abs(camRight.x) > 0.2f) sign(camRight.x) else 1f
                                    Vec3(dx * sign * sensitivity, 0f, 0f)
                                }
                                1 -> Vec3(0f, -dy * sensitivity, 0f)
                                else -> {
                                    val sign = if (abs(camRight.z) > 0.2f) sign(camRight.z) else 1f
                                    Vec3(0f, 0f, (dx * sign - dy * 0.5f) * sensitivity)
                                }
                            }
                            cb.onGizmoDragDelta(draggingAxis, worldDelta, dx, dy)
                        }
                        sculptingActive -> {
                            val sens = snap.camera.distance * 0.003f
                            val yawRad = Math.toRadians(snap.camera.yawDeg.toDouble()).toFloat()
                            val right = Vec3(cos(yawRad), 0f, -sin(yawRad))
                            val grabDelta = right * (dx * sens) + Vec3(0f, -dy * sens, 0f)
                            cb.onSculptStroke(ray, grabDelta)
                        }
                        draggingVertex -> {
                            val sens = snap.camera.distance * 0.0035f
                            val yawRad = Math.toRadians(snap.camera.yawDeg.toDouble()).toFloat()
                            val right = Vec3(cos(yawRad), 0f, -sin(yawRad))
                            cb.onEditVertexDrag(right * (dx * sens) + Vec3(0f, -dy * sens, 0f))
                        }
                        annotatingActive -> {
                            ray.intersectPlane(snap.camera.target, Vec3.UNIT_Y)?.let {
                                cb.onAnnotatePoint(it, isStart = false)
                            }
                        }
                        measuringActive -> {
                            ray.intersectPlane(Vec3.ZERO, Vec3.UNIT_Y)?.let {
                                cb.onMeasureDrag(it, isStart = false, isEnd = false)
                            }
                        }
                        else -> {
                            // 1-Finger Orbit Camera
                            val cam = snap.camera
                            val newYaw = cam.yawDeg - dx * 0.36f
                            val newPitch = (cam.pitchDeg + dy * 0.32f).coerceIn(-85f, 85f)
                            cb.onCameraChange(cam.copy(yawDeg = newYaw, pitchDeg = newPitch))
                        }
                    }
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (draggingAxis >= 0) cb.onGizmoDragEnd()
                if (measuringActive) {
                    val ray = screenPointToRay(
                        event.x, event.y,
                        renderer.viewportWidth.toFloat(),
                        renderer.viewportHeight.toFloat(),
                        renderer.lastViewMatrix,
                        renderer.lastProjMatrix
                    )
                    ray.intersectPlane(Vec3.ZERO, Vec3.UNIT_Y)?.let {
                        cb.onMeasureDrag(it, isStart = false, isEnd = true)
                    }
                }
                if (movedDist < 18f && activePointerCount == 1 && draggingAxis < 0 && !sculptingActive && !annotatingActive && !measuringActive) {
                    val ray = screenPointToRay(
                        downX, downY,
                        renderer.viewportWidth.toFloat(),
                        renderer.viewportHeight.toFloat(),
                        renderer.lastViewMatrix,
                        renderer.lastProjMatrix
                    )
                    cb.onTapSelect(ray)
                }
                draggingAxis = -1
                sculptingActive = false
                draggingVertex = false
                annotatingActive = false
                measuringActive = false
                activePointerCount = 0
            }
        }
        return true
    }

    private fun pinchDistance(e: MotionEvent): Float {
        val dx = e.getX(0) - e.getX(1)
        val dy = e.getY(0) - e.getY(1)
        return hypot(dx, dy)
    }

    private fun hitTestGizmo(ray: Ray, origin: Vec3, camDist: Float, tool: TransformTool): Int {
        val s = (camDist * 0.22f).coerceIn(0.6f, 3.0f)
        val tol = s * 0.22f
        if (tool == TransformTool.ROTATE) {
            // Simple plane-circle distance check
            val axes = listOf(Vec3.UNIT_X, Vec3.UNIT_Y, Vec3.UNIT_Z)
            var bestAxis = -1
            var bestErr = Float.MAX_VALUE
            axes.forEachIndexed { idx, normal ->
                val hit = ray.intersectPlane(origin, normal)
                if (hit != null) {
                    val rDiff = abs(hit.distanceTo(origin) - s * 0.9f)
                    if (rDiff < tol && rDiff < bestErr) {
                        bestErr = rDiff
                        bestAxis = idx
                    }
                }
            }
            return bestAxis
        }
        val dX = ray.distanceToSegment(origin, origin + Vec3(s, 0f, 0f)).first
        val dY = ray.distanceToSegment(origin, origin + Vec3(0f, s, 0f)).first
        val dZ = ray.distanceToSegment(origin, origin + Vec3(0f, 0f, s)).first
        val minD = minOf(dX, dY, dZ)
        return if (minD < tol) {
            when (minD) {
                dX -> 0
                dY -> 1
                else -> 2
            }
        } else -1
    }

    private fun rayHitsObject(ray: Ray, obj: SceneObject): Boolean {
        val mesh = obj.mesh ?: return false
        val mat = Mat4.trs(obj.location, obj.rotationDeg, obj.scale)
        var t = 0
        while (t + 2 < mesh.indices.size) {
            val i0 = mesh.indices[t] * 3; val i1 = mesh.indices[t + 1] * 3; val i2 = mesh.indices[t + 2] * 3
            val p0 = mat.transformPoint(Vec3(mesh.vertices[i0], mesh.vertices[i0 + 1], mesh.vertices[i0 + 2]))
            val p1 = mat.transformPoint(Vec3(mesh.vertices[i1], mesh.vertices[i1 + 1], mesh.vertices[i1 + 2]))
            val p2 = mat.transformPoint(Vec3(mesh.vertices[i2], mesh.vertices[i2 + 1], mesh.vertices[i2 + 2]))
            if (ray.intersectTriangle(p0, p1, p2) != null) return true
            t += 3
        }
        return false
    }
}
