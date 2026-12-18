package com.example.engine.io

import android.util.Base64
import com.example.engine.math.Vec3
import com.example.engine.model.*
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder

object ProjectSerializer {

    fun serialize(objects: List<SceneObject>, keyframes: List<KeyframeData>, settings: GraphicsSettings): String {
        val root = JSONObject()
        root.put("version", 1)
        root.put("shadingMode", settings.shadingMode.name)
        root.put("hdriPreset", settings.hdriPreset.name)

        val objArr = JSONArray()
        for (obj in objects) {
            val jo = JSONObject()
            jo.put("id", obj.id)
            jo.put("name", obj.name)
            jo.put("type", obj.type.name)
            jo.put("loc", vec3ToJson(obj.location))
            jo.put("rot", vec3ToJson(obj.rotationDeg))
            jo.put("scale", vec3ToJson(obj.scale))
            jo.put("visible", obj.visible)
            jo.put("locked", obj.locked)
            jo.put("boundArmatureId", obj.boundArmatureId ?: "")
            jo.put("lightColorArgb", obj.lightColorArgb)
            jo.put("lightIntensity", obj.lightIntensity)

            jo.put("material", JSONObject().apply {
                put("name", obj.material.name)
                put("baseColorArgb", obj.material.baseColorArgb)
                put("metallic", obj.material.metallic)
                put("roughness", obj.material.roughness)
                put("emissionColorArgb", obj.material.emissionColorArgb)
                put("emissionStrength", obj.material.emissionStrength)
                put("opacity", obj.material.opacity)
                put("texturePattern", obj.material.texturePattern.name)
                put("textureScale", obj.material.textureScale)
                put("smoothShading", obj.material.smoothShading)
            })

            val modArr = JSONArray()
            obj.modifiers.forEach { m ->
                modArr.put(JSONObject().apply {
                    put("id", m.id); put("type", m.type.name); put("enabled", m.enabled)
                    put("levels", m.levels); put("mirrorX", m.mirrorX); put("mirrorY", m.mirrorY); put("mirrorZ", m.mirrorZ)
                    put("arrayCount", m.arrayCount); put("arrayOffset", vec3ToJson(m.arrayOffset)); put("thickness", m.thickness)
                })
            }
            jo.put("modifiers", modArr)

            val boneArr = JSONArray()
            obj.bones.forEach { b ->
                boneArr.put(JSONObject().apply {
                    put("id", b.id); put("name", b.name); put("parentId", b.parentId ?: "")
                    put("head", vec3ToJson(b.headLocal)); put("tail", vec3ToJson(b.tailLocal))
                    put("poseOffset", vec3ToJson(b.poseOffset)); put("poseRot", vec3ToJson(b.poseRotationDeg))
                })
            }
            jo.put("bones", boneArr)

            obj.mesh?.let { m ->
                jo.put("mesh", JSONObject().apply {
                    put("v", encodeFloats(m.vertices))
                    put("n", encodeFloats(m.normals))
                    put("uv", encodeFloats(m.uvs))
                    put("i", encodeInts(m.indices))
                    put("si", encodeInts(m.skinIndices))
                    put("sw", encodeFloats(m.skinWeights))
                })
            }
            objArr.put(jo)
        }
        root.put("objects", objArr)

        val kfArr = JSONArray()
        keyframes.forEach { k ->
            kfArr.put(JSONObject().apply {
                put("frame", k.frame); put("objectId", k.objectId)
                put("loc", vec3ToJson(k.location)); put("rot", vec3ToJson(k.rotationDeg)); put("scale", vec3ToJson(k.scale))
            })
        }
        root.put("keyframes", kfArr)
        return root.toString(2)
    }

    fun deserialize(jsonText: String): Result<Triple<List<SceneObject>, List<KeyframeData>, ShadingMode>> = runCatching {
        val root = JSONObject(jsonText)
        val shading = runCatching { ShadingMode.valueOf(root.optString("shadingMode", "RENDERED")) }.getOrDefault(ShadingMode.RENDERED)
        val objects = ArrayList<SceneObject>()
        val objArr = root.getJSONArray("objects")
        for (i in 0 until objArr.length()) {
            val jo = objArr.getJSONObject(i)
            val matJson = jo.optJSONObject("material")
            val mat = if (matJson != null) {
                MaterialData(
                    name = matJson.optString("name", "Material"),
                    baseColorArgb = matJson.optInt("baseColorArgb", 0xFF7B8FA8.toInt()),
                    metallic = matJson.optDouble("metallic", 0.25).toFloat(),
                    roughness = matJson.optDouble("roughness", 0.38).toFloat(),
                    emissionColorArgb = matJson.optInt("emissionColorArgb", 0xFF38BDF8.toInt()),
                    emissionStrength = matJson.optDouble("emissionStrength", 0.0).toFloat(),
                    opacity = matJson.optDouble("opacity", 1.0).toFloat(),
                    texturePattern = runCatching { TexturePattern.valueOf(matJson.optString("texturePattern", "NONE")) }.getOrDefault(TexturePattern.NONE),
                    textureScale = matJson.optDouble("textureScale", 4.0).toFloat(),
                    smoothShading = matJson.optBoolean("smoothShading", false)
                )
            } else MaterialData()

            val mods = ArrayList<SceneModifier>()
            val modArr = jo.optJSONArray("modifiers") ?: JSONArray()
            for (k in 0 until modArr.length()) {
                val mj = modArr.getJSONObject(k)
                mods.add(
                    SceneModifier(
                        id = mj.getString("id"),
                        type = ModifierType.valueOf(mj.getString("type")),
                        enabled = mj.optBoolean("enabled", true),
                        levels = mj.optInt("levels", 1),
                        mirrorX = mj.optBoolean("mirrorX", true),
                        mirrorY = mj.optBoolean("mirrorY", false),
                        mirrorZ = mj.optBoolean("mirrorZ", false),
                        arrayCount = mj.optInt("arrayCount", 3),
                        arrayOffset = jsonToVec3(mj.optJSONArray("arrayOffset")),
                        thickness = mj.optDouble("thickness", 0.12).toFloat()
                    )
                )
            }

            val bones = ArrayList<BoneData>()
            val boneArr = jo.optJSONArray("bones") ?: JSONArray()
            for (k in 0 until boneArr.length()) {
                val bj = boneArr.getJSONObject(k)
                bones.add(
                    BoneData(
                        id = bj.getString("id"),
                        name = bj.getString("name"),
                        parentId = bj.optString("parentId", "").ifBlank { null },
                        headLocal = jsonToVec3(bj.optJSONArray("head")),
                        tailLocal = jsonToVec3(bj.optJSONArray("tail")),
                        poseOffset = jsonToVec3(bj.optJSONArray("poseOffset")),
                        poseRotationDeg = jsonToVec3(bj.optJSONArray("poseRot"))
                    )
                )
            }

            val meshJson = jo.optJSONObject("mesh")
            val mesh = if (meshJson != null) {
                MeshData(
                    vertices = decodeFloats(meshJson.getString("v")),
                    normals = decodeFloats(meshJson.getString("n")),
                    uvs = decodeFloats(meshJson.getString("uv")),
                    indices = decodeInts(meshJson.getString("i")),
                    skinIndices = decodeInts(meshJson.optString("si", "")),
                    skinWeights = decodeFloats(meshJson.optString("sw", ""))
                )
            } else null

            objects.add(
                SceneObject(
                    id = jo.getString("id"),
                    name = jo.getString("name"),
                    type = SceneObjectType.valueOf(jo.getString("type")),
                    location = jsonToVec3(jo.optJSONArray("loc")),
                    rotationDeg = jsonToVec3(jo.optJSONArray("rot")),
                    scale = jsonToVec3(jo.optJSONArray("scale"), Vec3.ONE),
                    visible = jo.optBoolean("visible", true),
                    locked = jo.optBoolean("locked", false),
                    boundArmatureId = jo.optString("boundArmatureId", "").ifBlank { null },
                    lightColorArgb = jo.optInt("lightColorArgb", 0xFFFFE599.toInt()),
                    lightIntensity = jo.optDouble("lightIntensity", 1.6).toFloat(),
                    material = mat,
                    modifiers = mods,
                    bones = bones,
                    mesh = mesh
                )
            )
        }

        val kfs = ArrayList<KeyframeData>()
        val kfArr = root.optJSONArray("keyframes") ?: JSONArray()
        for (i in 0 until kfArr.length()) {
            val kj = kfArr.getJSONObject(i)
            kfs.add(
                KeyframeData(
                    frame = kj.getInt("frame"),
                    objectId = kj.getString("objectId"),
                    location = jsonToVec3(kj.optJSONArray("loc")),
                    rotationDeg = jsonToVec3(kj.optJSONArray("rot")),
                    scale = jsonToVec3(kj.optJSONArray("scale"), Vec3.ONE)
                )
            )
        }
        Triple(objects, kfs, shading)
    }

    private fun vec3ToJson(v: Vec3) = JSONArray(listOf(v.x, v.y, v.z))
    private fun jsonToVec3(arr: JSONArray?, fallback: Vec3 = Vec3.ZERO): Vec3 {
        if (arr == null || arr.length() < 3) return fallback
        return Vec3(arr.getDouble(0).toFloat(), arr.getDouble(1).toFloat(), arr.getDouble(2).toFloat())
    }

    private fun encodeFloats(arr: FloatArray): String {
        if (arr.isEmpty()) return ""
        val bb = ByteBuffer.allocate(arr.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        arr.forEach { bb.putFloat(it) }
        return Base64.encodeToString(bb.array(), Base64.NO_WRAP)
    }

    private fun decodeFloats(s: String): FloatArray {
        if (s.isBlank()) return FloatArray(0)
        val raw = Base64.decode(s, Base64.DEFAULT)
        val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(raw.size / 4) { bb.float }
    }

    private fun encodeInts(arr: IntArray): String {
        if (arr.isEmpty()) return ""
        val bb = ByteBuffer.allocate(arr.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        arr.forEach { bb.putInt(it) }
        return Base64.encodeToString(bb.array(), Base64.NO_WRAP)
    }

    private fun decodeInts(s: String): IntArray {
        if (s.isBlank()) return IntArray(0)
        val raw = Base64.decode(s, Base64.DEFAULT)
        val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        return IntArray(raw.size / 4) { bb.int }
    }
}
