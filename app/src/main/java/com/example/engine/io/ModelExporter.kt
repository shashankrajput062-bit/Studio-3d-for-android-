package com.example.engine.io

import android.util.Base64
import com.example.engine.math.Mat4
import com.example.engine.math.Vec3
import com.example.engine.model.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

object ModelExporter {

    fun export(format: ExportFormat, objects: List<SceneObject>): ByteArray {
        val meshes = collectEvaluatedMeshes(objects)
        return when (format) {
            ExportFormat.OBJ -> exportObj(meshes).encodeToByteArray()
            ExportFormat.GLTF -> exportGltfJson(meshes, objects, embedded = true).toString(2).encodeToByteArray()
            ExportFormat.GLB -> exportGlb(meshes, objects)
            ExportFormat.FBX -> exportFbxAscii(meshes, objects).encodeToByteArray()
            ExportFormat.STL -> exportStlAscii(meshes).encodeToByteArray()
        }
    }

    private data class EvaluatedEntry(
        val obj: SceneObject,
        val worldMesh: MeshData
    )

    private fun collectEvaluatedMeshes(objects: List<SceneObject>): List<EvaluatedEntry> {
        val armMap = objects.filter { it.type == SceneObjectType.ARMATURE }.associateBy { it.id }
        return objects.filter { it.type == SceneObjectType.MESH && it.visible && it.mesh != null }.mapNotNull { obj ->
            val arm = obj.boundArmatureId?.let { armMap[it] }
            val eval = MeshOperations.evaluateDisplayMesh(obj, arm) ?: return@mapNotNull null
            val mat = Mat4.trs(obj.location, obj.rotationDeg, obj.scale)
            val worldVerts = FloatArray(eval.vertices.size)
            val worldNorms = FloatArray(eval.normals.size)
            for (i in 0 until eval.vertexCount) {
                val p = mat.transformPoint(Vec3(eval.vertices[i * 3], eval.vertices[i * 3 + 1], eval.vertices[i * 3 + 2]))
                worldVerts[i * 3] = p.x; worldVerts[i * 3 + 1] = p.y; worldVerts[i * 3 + 2] = p.z
                val n = mat.transformDirection(Vec3(eval.normals[i * 3], eval.normals[i * 3 + 1], eval.normals[i * 3 + 2])).normalized()
                worldNorms[i * 3] = n.x; worldNorms[i * 3 + 1] = n.y; worldNorms[i * 3 + 2] = n.z
            }
            EvaluatedEntry(obj, eval.copy(vertices = worldVerts, normals = worldNorms))
        }
    }

    private fun exportObj(entries: List<EvaluatedEntry>): String {
        val sb = StringBuilder()
        sb.appendLine("# Studio 3D Wavefront OBJ Export")
        var vOffset = 1
        for ((obj, mesh) in entries) {
            sb.appendLine("o ${obj.name.replace(' ', '_')}")
            for (i in 0 until mesh.vertexCount) {
                sb.appendLine(String.format(Locale.US, "v %.5f %.5f %.5f", mesh.vertices[i * 3], mesh.vertices[i * 3 + 1], mesh.vertices[i * 3 + 2]))
            }
            for (i in 0 until mesh.vertexCount) {
                val u = if (i * 2 + 1 < mesh.uvs.size) mesh.uvs[i * 2] else 0f
                val v = if (i * 2 + 1 < mesh.uvs.size) mesh.uvs[i * 2 + 1] else 0f
                sb.appendLine(String.format(Locale.US, "vt %.5f %.5f", u, v))
            }
            for (i in 0 until mesh.vertexCount) {
                sb.appendLine(String.format(Locale.US, "vn %.5f %.5f %.5f", mesh.normals[i * 3], mesh.normals[i * 3 + 1], mesh.normals[i * 3 + 2]))
            }
            var t = 0
            while (t + 2 < mesh.indices.size) {
                val a = mesh.indices[t] + vOffset
                val b = mesh.indices[t + 1] + vOffset
                val c = mesh.indices[t + 2] + vOffset
                sb.appendLine("f $a/$a/$a $b/$b/$b $c/$c/$c")
                t += 3
            }
            vOffset += mesh.vertexCount
        }
        return sb.toString()
    }

    private fun buildGltfPackage(entries: List<EvaluatedEntry>, allObjects: List<SceneObject>): Pair<JSONObject, ByteArray> {
        val binStream = ByteArrayOutputStream()
        val bufferViews = JSONArray()
        val accessors = JSONArray()
        val meshes = JSONArray()
        val materials = JSONArray()
        val nodes = JSONArray()
        val rootNodeIndices = JSONArray()

        fun appendBytes(data: ByteArray): Int {
            while (binStream.size() % 4 != 0) binStream.write(0)
            val offset = binStream.size()
            binStream.write(data)
            return offset
        }

        fun packFloats(arr: FloatArray): ByteArray {
            val bb = ByteBuffer.allocate(arr.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            arr.forEach { bb.putFloat(it) }
            return bb.array()
        }

        fun packInts(arr: IntArray): ByteArray {
            val bb = ByteBuffer.allocate(arr.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            arr.forEach { bb.putInt(it) }
            return bb.array()
        }

        entries.forEachIndexed { idx, (obj, mesh) ->
            // Compute min/max for POSITION accessor (required by glTF 2.0 spec)
            var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
            for (i in 0 until mesh.vertexCount) {
                val x = mesh.vertices[i * 3]; val y = mesh.vertices[i * 3 + 1]; val z = mesh.vertices[i * 3 + 2]
                if (x < minX) minX = x; if (y < minY) minY = y; if (z < minZ) minZ = z
                if (x > maxX) maxX = x; if (y > maxY) maxY = y; if (z > maxZ) maxZ = z
            }

            val posOff = appendBytes(packFloats(mesh.vertices))
            val posBvIdx = bufferViews.length()
            bufferViews.put(JSONObject().apply {
                put("buffer", 0); put("byteOffset", posOff); put("byteLength", mesh.vertices.size * 4); put("target", 34962)
            })
            val posAccIdx = accessors.length()
            accessors.put(JSONObject().apply {
                put("bufferView", posBvIdx); put("componentType", 5126); put("count", mesh.vertexCount); put("type", "VEC3")
                put("min", JSONArray(listOf(minX, minY, minZ)))
                put("max", JSONArray(listOf(maxX, maxY, maxZ)))
            })

            val normOff = appendBytes(packFloats(mesh.normals))
            val normBvIdx = bufferViews.length()
            bufferViews.put(JSONObject().apply {
                put("buffer", 0); put("byteOffset", normOff); put("byteLength", mesh.normals.size * 4); put("target", 34962)
            })
            val normAccIdx = accessors.length()
            accessors.put(JSONObject().apply {
                put("bufferView", normBvIdx); put("componentType", 5126); put("count", mesh.vertexCount); put("type", "VEC3")
            })

            val uvData = if (mesh.uvs.size == mesh.vertexCount * 2) mesh.uvs else FloatArray(mesh.vertexCount * 2)
            val uvOff = appendBytes(packFloats(uvData))
            val uvBvIdx = bufferViews.length()
            bufferViews.put(JSONObject().apply {
                put("buffer", 0); put("byteOffset", uvOff); put("byteLength", uvData.size * 4); put("target", 34962)
            })
            val uvAccIdx = accessors.length()
            accessors.put(JSONObject().apply {
                put("bufferView", uvBvIdx); put("componentType", 5126); put("count", mesh.vertexCount); put("type", "VEC2")
            })

            val indOff = appendBytes(packInts(mesh.indices))
            val indBvIdx = bufferViews.length()
            bufferViews.put(JSONObject().apply {
                put("buffer", 0); put("byteOffset", indOff); put("byteLength", mesh.indices.size * 4); put("target", 34963)
            })
            val indAccIdx = accessors.length()
            accessors.put(JSONObject().apply {
                put("bufferView", indBvIdx); put("componentType", 5125); put("count", mesh.indices.size); put("type", "SCALAR")
            })

            val c = obj.material.baseColorArgb
            val r = ((c ushr 16) and 0xFF) / 255f
            val g = ((c ushr 8) and 0xFF) / 255f
            val b = (c and 0xFF) / 255f
            materials.put(JSONObject().apply {
                put("name", obj.material.name)
                put("pbrMetallicRoughness", JSONObject().apply {
                    put("baseColorFactor", JSONArray(listOf(r, g, b, obj.material.opacity)))
                    put("metallicFactor", obj.material.metallic)
                    put("roughnessFactor", obj.material.roughness)
                })
            })

            meshes.put(JSONObject().apply {
                put("name", obj.name)
                put("primitives", JSONArray().put(JSONObject().apply {
                    put("attributes", JSONObject().apply {
                        put("POSITION", posAccIdx)
                        put("NORMAL", normAccIdx)
                        put("TEXCOORD_0", uvAccIdx)
                    })
                    put("indices", indAccIdx)
                    put("material", idx)
                }))
            })

            rootNodeIndices.put(nodes.length())
            nodes.put(JSONObject().apply {
                put("name", obj.name)
                put("mesh", idx)
            })
        }

        // Include Armature bone nodes if present
        allObjects.filter { it.type == SceneObjectType.ARMATURE && it.bones.isNotEmpty() }.forEach { arm ->
            arm.bones.forEach { bone ->
                rootNodeIndices.put(nodes.length())
                nodes.put(JSONObject().apply {
                    put("name", bone.name)
                    put("translation", JSONArray(listOf(bone.headLocal.x, bone.headLocal.y, bone.headLocal.z)))
                })
            }
        }

        while (binStream.size() % 4 != 0) binStream.write(0)
        val binBytes = binStream.toByteArray()
        val root = JSONObject().apply {
            put("asset", JSONObject().apply {
                put("version", "2.0")
                put("generator", "Studio 3D Mobile Engine")
            })
            put("scene", 0)
            put("scenes", JSONArray().put(JSONObject().apply { put("nodes", rootNodeIndices) }))
            put("nodes", nodes)
            put("meshes", meshes)
            put("materials", materials)
            put("accessors", accessors)
            put("bufferViews", bufferViews)
            put("buffers", JSONArray().put(JSONObject().apply { put("byteLength", binBytes.size) }))
        }
        return root to binBytes
    }

    private fun exportGltfJson(entries: List<EvaluatedEntry>, allObjects: List<SceneObject>, embedded: Boolean): JSONObject {
        val (root, binBytes) = buildGltfPackage(entries, allObjects)
        if (embedded) {
            val b64 = Base64.encodeToString(binBytes, Base64.NO_WRAP)
            root.getJSONArray("buffers").getJSONObject(0)
                .put("uri", "data:application/octet-stream;base64,$b64")
        }
        return root
    }

    private fun exportGlb(entries: List<EvaluatedEntry>, allObjects: List<SceneObject>): ByteArray {
        val (root, binBytes) = buildGltfPackage(entries, allObjects)
        val rawJson = root.toString().encodeToByteArray()
        val jsonPad = (4 - (rawJson.size % 4)) % 4
        val jsonBytes = rawJson + ByteArray(jsonPad) { 0x20 }
        val totalLen = 12 + 8 + jsonBytes.size + 8 + binBytes.size
        val bb = ByteBuffer.allocate(totalLen).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(0x46546C67) // glTF
        bb.putInt(2)
        bb.putInt(totalLen)
        bb.putInt(jsonBytes.size)
        bb.putInt(0x4E4F534A) // JSON
        bb.put(jsonBytes)
        bb.putInt(binBytes.size)
        bb.putInt(0x004E4942) // BIN
        bb.put(binBytes)
        return bb.array()
    }

    private fun exportFbxAscii(entries: List<EvaluatedEntry>, allObjects: List<SceneObject>): String {
        val sb = StringBuilder()
        sb.appendLine("; FBX 7.4.0 project file - Exported by Studio 3D")
        sb.appendLine("FBXHeaderExtension:  {")
        sb.appendLine("    FBXHeaderVersion: 1003")
        sb.appendLine("    FBXVersion: 7400")
        sb.appendLine("}")
        sb.appendLine("Objects:  {")
        entries.forEachIndexed { idx, (obj, mesh) ->
            val geomId = 100000L + idx * 10
            val modelId = 200000L + idx * 10
            sb.appendLine("    Geometry: $geomId, \"Geometry::${obj.name}\", \"Mesh\" {")
            sb.append("        Vertices: *${mesh.vertices.size} {\n            a: ")
            sb.appendLine(mesh.vertices.joinToString(",") { String.format(Locale.US, "%.4f", it) })
            sb.appendLine("        }")
            val polyList = ArrayList<Int>(mesh.indices.size)
            var t = 0
            while (t + 2 < mesh.indices.size) {
                polyList.add(mesh.indices[t])
                polyList.add(mesh.indices[t + 1])
                polyList.add(-(mesh.indices[t + 2] + 1))
                t += 3
            }
            sb.append("        PolygonVertexIndex: *${polyList.size} {\n            a: ")
            sb.appendLine(polyList.joinToString(","))
            sb.appendLine("        }")
            sb.appendLine("    }")
            sb.appendLine("    Model: $modelId, \"Model::${obj.name}\", \"Mesh\" {")
            sb.appendLine("        Version: 232")
            sb.appendLine("    }")
        }
        // Export Armature bones as LimbNode Models
        allObjects.filter { it.type == SceneObjectType.ARMATURE }.forEachIndexed { aIdx, arm ->
            arm.bones.forEachIndexed { bIdx, bone ->
                val boneId = 300000L + aIdx * 100 + bIdx
                sb.appendLine("    Model: $boneId, \"Model::${bone.name}\", \"LimbNode\" {")
                sb.appendLine("        Properties70:  {")
                sb.appendLine(
                    String.format(
                        Locale.US,
                        "            P: \"Lcl Translation\", \"Lcl Translation\", \"\", \"A\",%.4f,%.4f,%.4f",
                        bone.headLocal.x, bone.headLocal.y, bone.headLocal.z
                    )
                )
                sb.appendLine("        }")
                sb.appendLine("    }")
            }
        }
        sb.appendLine("}")
        sb.appendLine("Connections:  {")
        entries.forEachIndexed { idx, _ ->
            val geomId = 100000L + idx * 10
            val modelId = 200000L + idx * 10
            sb.appendLine("    C: \"OO\",$modelId,0")
            sb.appendLine("    C: \"OO\",$geomId,$modelId")
        }
        sb.appendLine("}")
        return sb.toString()
    }

    private fun exportStlAscii(entries: List<EvaluatedEntry>): String {
        val sb = StringBuilder()
        sb.appendLine("solid Studio3DExport")
        for ((_, mesh) in entries) {
            var t = 0
            while (t + 2 < mesh.indices.size) {
                val i0 = mesh.indices[t] * 3
                val i1 = mesh.indices[t + 1] * 3
                val i2 = mesh.indices[t + 2] * 3
                val p0 = Vec3(mesh.vertices[i0], mesh.vertices[i0 + 1], mesh.vertices[i0 + 2])
                val p1 = Vec3(mesh.vertices[i1], mesh.vertices[i1 + 1], mesh.vertices[i1 + 2])
                val p2 = Vec3(mesh.vertices[i2], mesh.vertices[i2 + 1], mesh.vertices[i2 + 2])
                val n = (p1 - p0).cross(p2 - p0).normalized()
                sb.appendLine(String.format(Locale.US, "  facet normal %.5f %.5f %.5f", n.x, n.y, n.z))
                sb.appendLine("    outer loop")
                sb.appendLine(String.format(Locale.US, "      vertex %.5f %.5f %.5f", p0.x, p0.y, p0.z))
                sb.appendLine(String.format(Locale.US, "      vertex %.5f %.5f %.5f", p1.x, p1.y, p1.z))
                sb.appendLine(String.format(Locale.US, "      vertex %.5f %.5f %.5f", p2.x, p2.y, p2.z))
                sb.appendLine("    endloop")
                sb.appendLine("  endfacet")
                t += 3
            }
        }
        sb.appendLine("endsolid Studio3DExport")
        return sb.toString()
    }
}
