package com.example.engine.model

import com.example.engine.math.Vec3

enum class ViewportMode(val label: String) {
    OBJECT("Object Mode"),
    EDIT("Edit Mode"),
    SCULPT("Sculpt Mode"),
    POSE("Pose / Rig")
}

enum class TransformTool(val label: String) {
    SELECT("Select"),
    MOVE("Move"),
    ROTATE("Rotate"),
    SCALE("Scale"),
    ANNOTATE("Annotate"),
    MEASURE("Measure")
}

enum class EditSubMode(val label: String) {
    VERTEX("Vertex"),
    EDGE("Edge"),
    FACE("Face")
}

enum class SculptBrush(val label: String) {
    GRAB("Grab"),
    CLAY("Clay"),
    INFLATE("Inflate"),
    SMOOTH("Smooth"),
    CREASE("Crease")
}

enum class ShadingMode(val label: String) {
    WIREFRAME("Wireframe"),
    SOLID("Solid"),
    MATERIAL("Material"),
    RENDERED("Rendered")
}

enum class HdriPreset(val label: String, val skyTopArgb: Int, val skyBottomArgb: Int, val sunDir: Vec3, val ambientBoost: Float) {
    STUDIO_DARK("Studio Dark", 0xFF141B29.toInt(), 0xFF0A0D14.toInt(), Vec3(0.55f, 0.82f, 0.62f), 0.28f),
    NEON_CYBER("Cyber Rim", 0xFF0F1D3A.toInt(), 0xFF090B14.toInt(), Vec3(-0.6f, 0.7f, 0.5f), 0.32f),
    SUNLIT_SKY("Daylight Sky", 0xFF1E3A5F.toInt(), 0xFF101926.toInt(), Vec3(0.4f, 0.92f, 0.35f), 0.42f),
    WARM_CLAY("Warm Studio", 0xFF2B211B.toInt(), 0xFF120F0E.toInt(), Vec3(0.65f, 0.75f, 0.45f), 0.34f)
}

enum class GraphicsPreset(val label: String) {
    PERFORMANCE("Performance"),
    BALANCED("Balanced"),
    ULTRA("Ultra PBR")
}

data class GraphicsSettings(
    val shadingMode: ShadingMode = ShadingMode.RENDERED,
    val preset: GraphicsPreset = GraphicsPreset.BALANCED,
    val msaaSamples: Int = 4,
    val shadowsEnabled: Boolean = true,
    val ambientOcclusion: Boolean = true,
    val bloomHighlight: Boolean = true,
    val rimLighting: Boolean = true,
    val hdriPreset: HdriPreset = HdriPreset.STUDIO_DARK,
    val wireframeOverlay: Boolean = false,
    val backfaceCulling: Boolean = false,
    val targetFps: Int = 60,
    val renderScale: Float = 1.0f,
    val showGrid: Boolean = true,
    val showGizmo: Boolean = true,
    val showBones: Boolean = true
)

enum class TexturePattern(val label: String) {
    NONE("Solid"),
    CHECKER("Checker"),
    GRID("UV Grid"),
    BRUSHED_METAL("Brushed"),
    WOOD_GRAIN("Wood"),
    MARBLE("Marble")
}

data class MaterialData(
    val name: String = "Default Material",
    val baseColorArgb: Int = 0xFF7B8FA8.toInt(),
    val metallic: Float = 0.25f,
    val roughness: Float = 0.38f,
    val emissionColorArgb: Int = 0xFF38BDF8.toInt(),
    val emissionStrength: Float = 0.0f,
    val opacity: Float = 1.0f,
    val texturePattern: TexturePattern = TexturePattern.NONE,
    val textureScale: Float = 4.0f,
    val smoothShading: Boolean = false
)

enum class ModifierType(val label: String) {
    SUBDIVISION("Subdivision Surface"),
    MIRROR("Mirror"),
    ARRAY("Array"),
    SOLIDIFY("Solidify"),
    BEVEL("Bevel")
}

data class SceneModifier(
    val id: String,
    val type: ModifierType,
    val enabled: Boolean = true,
    val levels: Int = 1,
    val mirrorX: Boolean = true,
    val mirrorY: Boolean = false,
    val mirrorZ: Boolean = false,
    val arrayCount: Int = 3,
    val arrayOffset: Vec3 = Vec3(2.4f, 0f, 0f),
    val thickness: Float = 0.12f
)

data class BoneData(
    val id: String,
    val name: String,
    val parentId: String? = null,
    val headLocal: Vec3,
    val tailLocal: Vec3,
    val poseOffset: Vec3 = Vec3.ZERO,
    val poseRotationDeg: Vec3 = Vec3.ZERO
)

data class MeshData(
    val vertices: FloatArray,
    val normals: FloatArray,
    val uvs: FloatArray,
    val indices: IntArray,
    val skinIndices: IntArray = IntArray(0),
    val skinWeights: FloatArray = FloatArray(0)
) {
    val vertexCount: Int get() = vertices.size / 3
    val triangleCount: Int get() = indices.size / 3

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MeshData) return false
        return vertices.contentEquals(other.vertices) &&
            normals.contentEquals(other.normals) &&
            uvs.contentEquals(other.uvs) &&
            indices.contentEquals(other.indices) &&
            skinIndices.contentEquals(other.skinIndices) &&
            skinWeights.contentEquals(other.skinWeights)
    }

    override fun hashCode(): Int {
        var result = vertices.contentHashCode()
        result = 31 * result + indices.contentHashCode()
        return result
    }
}

enum class SceneObjectType {
    MESH,
    CAMERA,
    LIGHT,
    ARMATURE
}

data class SceneObject(
    val id: String,
    val name: String,
    val type: SceneObjectType,
    val location: Vec3 = Vec3.ZERO,
    val rotationDeg: Vec3 = Vec3.ZERO,
    val scale: Vec3 = Vec3.ONE,
    val visible: Boolean = true,
    val locked: Boolean = false,
    val parentId: String? = null,
    val mesh: MeshData? = null,
    val material: MaterialData = MaterialData(),
    val modifiers: List<SceneModifier> = emptyList(),
    val bones: List<BoneData> = emptyList(),
    val boundArmatureId: String? = null,
    val lightColorArgb: Int = 0xFFFFE599.toInt(),
    val lightIntensity: Float = 1.6f
)

data class AnnotationStroke(
    val id: String,
    val points: List<Vec3>,
    val colorArgb: Int = 0xFF38BDF8.toInt()
)

data class MeasurementLine(
    val id: String,
    val start: Vec3,
    val end: Vec3
) {
    val distance: Float get() = start.distanceTo(end)
}

data class KeyframeData(
    val frame: Int,
    val objectId: String,
    val location: Vec3,
    val rotationDeg: Vec3,
    val scale: Vec3,
    val boneRotations: Map<String, Vec3> = emptyMap()
)

data class CameraState(
    val target: Vec3 = Vec3(0f, 0.25f, 0f),
    val yawDeg: Float = 42f,
    val pitchDeg: Float = 26f,
    val distance: Float = 6.2f,
    val fovDeg: Float = 45f
) {
    fun eyePosition(): Vec3 {
        val yawRad = Math.toRadians(yawDeg.toDouble()).toFloat()
        val pitchRad = Math.toRadians(pitchDeg.toDouble()).toFloat()
        val cosP = kotlin.math.cos(pitchRad)
        val x = target.x + distance * cosP * kotlin.math.sin(yawRad)
        val y = target.y + distance * kotlin.math.sin(pitchRad)
        val z = target.z + distance * cosP * kotlin.math.cos(yawRad)
        return Vec3(x, y, z)
    }
}

enum class ExportFormat(val extension: String, val label: String, val mimeType: String) {
    OBJ("obj", "Wavefront (.obj)", "text/plain"),
    GLTF("gltf", "glTF 2.0 (.gltf)", "model/gltf+json"),
    GLB("glb", "Binary glTF (.glb)", "model/gltf-binary"),
    FBX("fbx", "Autodesk FBX (.fbx)", "application/octet-stream"),
    STL("stl", "Stereolithography (.stl)", "model/stl")
}

data class RenderStats(
    val fps: Int = 60,
    val vertices: Int = 0,
    val triangles: Int = 0,
    val objects: Int = 0
)
