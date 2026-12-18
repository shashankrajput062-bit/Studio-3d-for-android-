package com.example.engine.io

import android.util.Base64
import com.example.engine.math.Vec3
import com.example.engine.model.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.zip.Inflater
import kotlin.math.abs

object ModelImporter {

    fun importBytes(fileName: String, bytes: ByteArray): Result<List<SceneObject>> = runCatching {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val baseName = fileName.substringBeforeLast('.').ifBlank { "ImportedModel" }
        when (ext) {
            "obj" -> parseObj(baseName, bytes.decodeToString())
            "gltf" -> parseGltfJson(baseName, JSONObject(bytes.decodeToString()), null)
            "glb" -> parseGlb(baseName, bytes)
            "fbx" -> parseFbx(baseName, bytes)
            "stl" -> parseStl(baseName, bytes)
            else -> error("Unsupported format '.$ext'. Supported: .obj, .gltf, .glb, .fbx, .stl")
        }
    }

    // --- Wavefront OBJ Parser ---
    fun parseObj(baseName: String, text: String): List<SceneObject> {
        val positions = ArrayList<Float>()
        val texcoords = ArrayList<Float>()
        val normals = ArrayList<Float>()

        val outVerts = ArrayList<Float>()
        val outUvs = ArrayList<Float>()
        val outNorms = ArrayList<Float>()
        val outInds = ArrayList<Int>()
        val vertMap = HashMap<String, Int>()
        var objectName = baseName

        text.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEach
            val parts = line.split(Regex("\\s+"))
            when (parts[0]) {
                "o", "g" -> if (parts.size > 1 && outInds.isEmpty()) objectName = parts[1]
                "v" -> if (parts.size >= 4) {
                    positions.add(parts[1].toFloatOrNull() ?: 0f)
                    positions.add(parts[2].toFloatOrNull() ?: 0f)
                    positions.add(parts[3].toFloatOrNull() ?: 0f)
                }
                "vt" -> if (parts.size >= 3) {
                    texcoords.add(parts[1].toFloatOrNull() ?: 0f)
                    texcoords.add(parts[2].toFloatOrNull() ?: 0f)
                }
                "vn" -> if (parts.size >= 4) {
                    normals.add(parts[1].toFloatOrNull() ?: 0f)
                    normals.add(parts[2].toFloatOrNull() ?: 0f)
                    normals.add(parts[3].toFloatOrNull() ?: 0f)
                }
                "f" -> if (parts.size >= 4) {
                    val polyIndices = ArrayList<Int>(parts.size - 1)
                    val vCount = positions.size / 3
                    val vtCount = texcoords.size / 2
                    val vnCount = normals.size / 3
                    for (k in 1 until parts.size) {
                        val token = parts[k]
                        val idx = vertMap.getOrPut(token) {
                            val segs = token.split("/")
                            var vi = segs.getOrNull(0)?.toIntOrNull() ?: 1
                            if (vi < 0) vi = vCount + vi + 1
                            val pIdx = (vi - 1).coerceIn(0, (vCount - 1).coerceAtLeast(0))

                            var ti = segs.getOrNull(1)?.toIntOrNull() ?: 0
                            if (ti < 0) ti = vtCount + ti + 1
                            val tIdx = ti - 1

                            var ni = segs.getOrNull(2)?.toIntOrNull() ?: 0
                            if (ni < 0) ni = vnCount + ni + 1
                            val nIdx = ni - 1

                            if (pIdx * 3 + 2 < positions.size) {
                                outVerts.add(positions[pIdx * 3])
                                outVerts.add(positions[pIdx * 3 + 1])
                                outVerts.add(positions[pIdx * 3 + 2])
                            } else {
                                outVerts.addAll(listOf(0f, 0f, 0f))
                            }
                            if (tIdx >= 0 && tIdx * 2 + 1 < texcoords.size) {
                                outUvs.add(texcoords[tIdx * 2])
                                outUvs.add(texcoords[tIdx * 2 + 1])
                            } else {
                                outUvs.addAll(listOf(0f, 0f))
                            }
                            if (nIdx >= 0 && nIdx * 3 + 2 < normals.size) {
                                outNorms.add(normals[nIdx * 3])
                                outNorms.add(normals[nIdx * 3 + 1])
                                outNorms.add(normals[nIdx * 3 + 2])
                            } else {
                                outNorms.addAll(listOf(0f, 1f, 0f))
                            }
                            (outVerts.size / 3) - 1
                        }
                        polyIndices.add(idx)
                    }
                    for (t in 1 until polyIndices.size - 1) {
                        outInds.add(polyIndices[0])
                        outInds.add(polyIndices[t])
                        outInds.add(polyIndices[t + 1])
                    }
                }
            }
        }

        require(outVerts.isNotEmpty() && outInds.isNotEmpty()) { "OBJ file contained no valid geometry." }
        val vArr = outVerts.toFloatArray()
        val iArr = outInds.toIntArray()
        val nArr = if (normals.isEmpty()) MeshPrimitives.computeSmoothNormals(vArr, iArr) else outNorms.toFloatArray()
        return listOf(
            SceneObject(
                id = UUID.randomUUID().toString(),
                name = objectName,
                type = SceneObjectType.MESH,
                mesh = MeshData(vArr, nArr, outUvs.toFloatArray(), iArr)
            )
        )
    }

    // --- Binary glTF (.glb) Parser ---
    private fun parseGlb(baseName: String, bytes: ByteArray): List<SceneObject> {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magic = buf.int
        require(magic == 0x46546C67) { "Invalid GLB magic header." }
        buf.int // version
        buf.int // total length

        var jsonStr: String? = null
        var binChunk: ByteArray? = null
        while (buf.remaining() >= 8) {
            val chunkLen = buf.int
            val chunkType = buf.int
            val chunkData = ByteArray(chunkLen.coerceAtMost(buf.remaining()))
            buf.get(chunkData)
            if (chunkType == 0x4E4F534A) { // JSON
                jsonStr = chunkData.decodeToString()
            } else if (chunkType == 0x004E4942) { // BIN
                binChunk = chunkData
            }
        }
        val root = JSONObject(requireNotNull(jsonStr) { "Missing JSON chunk in GLB." })
        return parseGltfJson(baseName, root, binChunk)
    }

    // --- glTF 2.0 JSON Parser ---
    private fun parseGltfJson(baseName: String, root: JSONObject, glbBin: ByteArray?): List<SceneObject> {
        val buffersList = ArrayList<ByteArray>()
        val buffersJson = root.optJSONArray("buffers") ?: JSONArray()
        for (i in 0 until buffersJson.length()) {
            val bObj = buffersJson.getJSONObject(i)
            val uri = bObj.optString("uri", "")
            when {
                uri.isEmpty() && glbBin != null -> buffersList.add(glbBin)
                uri.startsWith("data:") && uri.contains(";base64,") -> {
                    val b64 = uri.substringAfter(";base64,")
                    buffersList.add(Base64.decode(b64, Base64.DEFAULT))
                }
                else -> buffersList.add(glbBin ?: ByteArray(0))
            }
        }
        if (buffersList.isEmpty() && glbBin != null) buffersList.add(glbBin)

        val bufferViews = root.optJSONArray("bufferViews") ?: JSONArray()
        val accessors = root.optJSONArray("accessors") ?: JSONArray()
        val materialsJson = root.optJSONArray("materials") ?: JSONArray()
        val meshesJson = root.optJSONArray("meshes") ?: JSONArray()
        val nodesJson = root.optJSONArray("nodes") ?: JSONArray()
        val skinsJson = root.optJSONArray("skins") ?: JSONArray()

        fun readAccessorFloats(accIdx: Int): FloatArray {
            if (accIdx < 0 || accIdx >= accessors.length()) return FloatArray(0)
            val acc = accessors.getJSONObject(accIdx)
            val bvIdx = acc.optInt("bufferView", -1)
            if (bvIdx < 0) return FloatArray(0)
            val bv = bufferViews.getJSONObject(bvIdx)
            val raw = buffersList.getOrNull(bv.optInt("buffer", 0)) ?: return FloatArray(0)
            val offset = bv.optInt("byteOffset", 0) + acc.optInt("byteOffset", 0)
            val stride = bv.optInt("byteStride", 0)
            val count = acc.getInt("count")
            val compCount = when (acc.getString("type")) {
                "VEC2" -> 2; "VEC3" -> 3; "VEC4" -> 4; "MAT4" -> 16; else -> 1
            }
            val compType = acc.getInt("componentType") // 5126=FLOAT
            val step = if (stride > 0) stride else compCount * 4
            val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
            val out = FloatArray(count * compCount)
            for (i in 0 until count) {
                val base = offset + i * step
                for (c in 0 until compCount) {
                    val pos = base + c * 4
                    if (pos + 4 <= raw.size && compType == 5126) {
                        out[i * compCount + c] = bb.getFloat(pos)
                    }
                }
            }
            return out
        }

        fun readAccessorInts(accIdx: Int): IntArray {
            if (accIdx < 0 || accIdx >= accessors.length()) return IntArray(0)
            val acc = accessors.getJSONObject(accIdx)
            val bvIdx = acc.optInt("bufferView", -1)
            if (bvIdx < 0) return IntArray(0)
            val bv = bufferViews.getJSONObject(bvIdx)
            val raw = buffersList.getOrNull(bv.optInt("buffer", 0)) ?: return IntArray(0)
            val offset = bv.optInt("byteOffset", 0) + acc.optInt("byteOffset", 0)
            val count = acc.getInt("count")
            val compCount = when (acc.getString("type")) {
                "VEC4" -> 4; else -> 1
            }
            val compType = acc.getInt("componentType")
            val compSize = when (compType) {
                5121 -> 1 // UNSIGNED_BYTE
                5123 -> 2 // UNSIGNED_SHORT
                else -> 4 // UNSIGNED_INT
            }
            val stride = bv.optInt("byteStride", 0).let { if (it > 0) it else compCount * compSize }
            val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
            val out = IntArray(count * compCount)
            for (i in 0 until count) {
                val base = offset + i * stride
                for (c in 0 until compCount) {
                    val pos = base + c * compSize
                    if (pos + compSize <= raw.size) {
                        out[i * compCount + c] = when (compType) {
                            5121 -> bb.get(pos).toInt() and 0xFF
                            5123 -> bb.getShort(pos).toInt() and 0xFFFF
                            else -> bb.getInt(pos)
                        }
                    }
                }
            }
            return out
        }

        val resultObjects = ArrayList<SceneObject>()
        var armatureId: String? = null

        // Parse optional skin/bones
        if (skinsJson.length() > 0 && nodesJson.length() > 0) {
            val skin = skinsJson.getJSONObject(0)
            val joints = skin.optJSONArray("joints")
            if (joints != null && joints.length() > 0) {
                val jointSet = HashSet<Int>()
                for (j in 0 until joints.length()) jointSet.add(joints.getInt(j))
                val parentMap = HashMap<Int, Int>()
                for (n in 0 until nodesJson.length()) {
                    val node = nodesJson.getJSONObject(n)
                    val children = node.optJSONArray("children") ?: continue
                    for (c in 0 until children.length()) parentMap[children.getInt(c)] = n
                }
                val bones = ArrayList<BoneData>()
                for (j in 0 until joints.length()) {
                    val nIdx = joints.getInt(j)
                    val node = nodesJson.getJSONObject(nIdx)
                    val tArr = node.optJSONArray("translation")
                    val head = if (tArr != null && tArr.length() >= 3) {
                        Vec3(tArr.getDouble(0).toFloat(), tArr.getDouble(1).toFloat(), tArr.getDouble(2).toFloat())
                    } else Vec3(0f, j * 0.4f, 0f)
                    val pNode = parentMap[nIdx]?.takeIf { it in jointSet }
                    bones.add(
                        BoneData(
                            id = "bone_$nIdx",
                            name = node.optString("name", "Bone_$j"),
                            parentId = pNode?.let { "bone_$it" },
                            headLocal = head,
                            tailLocal = head + Vec3(0f, 0.35f, 0f)
                        )
                    )
                }
                val rigObj = SceneObject(
                    id = UUID.randomUUID().toString(),
                    name = "${baseName}_Armature",
                    type = SceneObjectType.ARMATURE,
                    bones = bones
                )
                armatureId = rigObj.id
                resultObjects.add(rigObj)
            }
        }

        // Map meshIdx -> node transform if available
        val meshTransforms = HashMap<Int, Pair<Vec3, Vec3>>()
        val meshNames = HashMap<Int, String>()
        for (n in 0 until nodesJson.length()) {
            val node = nodesJson.getJSONObject(n)
            if (node.has("mesh")) {
                val mIdx = node.getInt("mesh")
                meshNames[mIdx] = node.optString("name", "${baseName}_$mIdx")
                val tArr = node.optJSONArray("translation")
                val sArr = node.optJSONArray("scale")
                val loc = if (tArr != null && tArr.length() >= 3) {
                    Vec3(tArr.getDouble(0).toFloat(), tArr.getDouble(1).toFloat(), tArr.getDouble(2).toFloat())
                } else Vec3.ZERO
                val scl = if (sArr != null && sArr.length() >= 3) {
                    Vec3(sArr.getDouble(0).toFloat(), sArr.getDouble(1).toFloat(), sArr.getDouble(2).toFloat())
                } else Vec3.ONE
                meshTransforms[mIdx] = loc to scl
            }
        }

        for (mIdx in 0 until meshesJson.length()) {
            val meshObj = meshesJson.getJSONObject(mIdx)
            val prims = meshObj.getJSONArray("primitives")
            for (pIdx in 0 until prims.length()) {
                val prim = prims.getJSONObject(pIdx)
                val attrs = prim.getJSONObject("attributes")
                val pos = readAccessorFloats(attrs.optInt("POSITION", -1))
                if (pos.isEmpty()) continue
                val vCount = pos.size / 3
                var norm = readAccessorFloats(attrs.optInt("NORMAL", -1))
                var uvs = readAccessorFloats(attrs.optInt("TEXCOORD_0", -1))
                if (uvs.size != vCount * 2) uvs = FloatArray(vCount * 2)
                val inds = if (prim.has("indices")) {
                    readAccessorInts(prim.getInt("indices"))
                } else {
                    IntArray(vCount) { it }
                }
                if (norm.size != pos.size) {
                    norm = MeshPrimitives.computeSmoothNormals(pos, inds)
                }
                val joints = readAccessorInts(attrs.optInt("JOINTS_0", -1))
                val weights = readAccessorFloats(attrs.optInt("WEIGHTS_0", -1))

                var mat = MaterialData()
                val matIdx = prim.optInt("material", -1)
                if (matIdx in 0 until materialsJson.length()) {
                    val mJson = materialsJson.getJSONObject(matIdx)
                    val pbr = mJson.optJSONObject("pbrMetallicRoughness")
                    val colArr = pbr?.optJSONArray("baseColorFactor")
                    val argb = if (colArr != null && colArr.length() >= 4) {
                        val r = (colArr.getDouble(0).toFloat().coerceIn(0f, 1f) * 255).toInt()
                        val g = (colArr.getDouble(1).toFloat().coerceIn(0f, 1f) * 255).toInt()
                        val b = (colArr.getDouble(2).toFloat().coerceIn(0f, 1f) * 255).toInt()
                        (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    } else mat.baseColorArgb
                    mat = mat.copy(
                        name = mJson.optString("name", "Material_$matIdx"),
                        baseColorArgb = argb,
                        metallic = pbr?.optDouble("metallicFactor", 0.25)?.toFloat() ?: 0.25f,
                        roughness = pbr?.optDouble("roughnessFactor", 0.4)?.toFloat() ?: 0.4f
                    )
                }

                val tr = meshTransforms[mIdx]
                val objName = meshNames[mIdx] ?: meshObj.optString("name", "${baseName}_$mIdx")
                resultObjects.add(
                    SceneObject(
                        id = UUID.randomUUID().toString(),
                        name = if (prims.length() > 1) "${objName}_$pIdx" else objName,
                        type = SceneObjectType.MESH,
                        location = tr?.first ?: Vec3.ZERO,
                        scale = tr?.second ?: Vec3.ONE,
                        mesh = MeshData(pos, norm, uvs, inds, joints, weights),
                        material = mat,
                        boundArmatureId = if (joints.isNotEmpty()) armatureId else null
                    )
                )
            }
        }
        require(resultObjects.any { it.type == SceneObjectType.MESH }) { "glTF/GLB contained no mesh primitives." }
        return resultObjects
    }

    // --- FBX ASCII & Binary Parser ---
    private fun parseFbx(baseName: String, bytes: ByteArray): List<SceneObject> {
        val magic = "Kaydara FBX Binary"
        val isBinary = bytes.size >= 27 && bytes.copyOfRange(0, magic.length).decodeToString() == magic
        return if (isBinary) parseFbxBinary(baseName, bytes) else parseFbxAscii(baseName, bytes.decodeToString())
    }

    private fun parseFbxAscii(baseName: String, text: String): List<SceneObject> {
        val vertsRegex = Regex("""Vertices:\s*\*\d+\s*\{\s*a:\s*([^}]+)\}""", RegexOption.DOT_MATCHES_ALL)
        val indsRegex = Regex("""PolygonVertexIndex:\s*\*\d+\s*\{\s*a:\s*([^}]+)\}""", RegexOption.DOT_MATCHES_ALL)

        val vMatches = vertsRegex.findAll(text).toList()
        val iMatches = indsRegex.findAll(text).toList()
        require(vMatches.isNotEmpty() && iMatches.isNotEmpty()) {
            "FBX ASCII file did not contain recognizable Vertices/PolygonVertexIndex geometry."
        }

        val objects = ArrayList<SceneObject>()
        val count = minOf(vMatches.size, iMatches.size)
        for (idx in 0 until count) {
            val vTokens = vMatches[idx].groupValues[1].split(',').mapNotNull { it.trim().toFloatOrNull() }
            val rawPoly = iMatches[idx].groupValues[1].split(',').mapNotNull { it.trim().toIntOrNull() }
            val triInds = triangulateFbxPolygons(rawPoly)
            if (vTokens.size >= 3 && triInds.isNotEmpty()) {
                val vArr = normalizeScaleIfHuge(vTokens.toFloatArray())
                val iArr = triInds.toIntArray()
                val uvs = FloatArray((vArr.size / 3) * 2)
                objects.add(
                    SceneObject(
                        id = UUID.randomUUID().toString(),
                        name = if (count == 1) baseName else "${baseName}_$idx",
                        type = SceneObjectType.MESH,
                        mesh = MeshData(vArr, MeshPrimitives.computeSmoothNormals(vArr, iArr), uvs, iArr)
                    )
                )
            }
        }
        require(objects.isNotEmpty()) { "Failed to extract FBX mesh geometry." }
        return objects
    }

    private fun parseFbxBinary(baseName: String, bytes: ByteArray): List<SceneObject> {
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        bb.position(23)
        val version = bb.int
        val is64 = version >= 7500

        val vertsList = ArrayList<FloatArray>()
        val polyList = ArrayList<IntArray>()

        fun readString(len: Int): String {
            val arr = ByteArray(len.coerceAtMost(bb.remaining()))
            bb.get(arr)
            return arr.decodeToString()
        }

        fun readArrayProp(typeChar: Char): Any? {
            val arrayLen = bb.int
            val encoding = bb.int
            val compLen = bb.int
            val rawData = ByteArray(compLen.coerceAtMost(bb.remaining()))
            bb.get(rawData)
            val decoded = if (encoding == 1) inflateZlib(rawData) else rawData
            val dbb = ByteBuffer.wrap(decoded).order(ByteOrder.LITTLE_ENDIAN)
            return when (typeChar) {
                'd' -> FloatArray(arrayLen) { if (dbb.remaining() >= 8) dbb.double.toFloat() else 0f }
                'f' -> FloatArray(arrayLen) { if (dbb.remaining() >= 4) dbb.float else 0f }
                'i' -> IntArray(arrayLen) { if (dbb.remaining() >= 4) dbb.int else 0 }
                'l' -> IntArray(arrayLen) { if (dbb.remaining() >= 8) dbb.long.toInt() else 0 }
                else -> null
            }
        }

        fun skipOrReadProperty(captureName: String) {
            if (!bb.hasRemaining()) return
            val type = bb.get().toInt().toChar()
            when (type) {
                'Y' -> bb.position((bb.position() + 2).coerceAtMost(bytes.size))
                'C' -> bb.position((bb.position() + 1).coerceAtMost(bytes.size))
                'I', 'F' -> bb.position((bb.position() + 4).coerceAtMost(bytes.size))
                'L', 'D' -> bb.position((bb.position() + 8).coerceAtMost(bytes.size))
                'S', 'R' -> {
                    val l = bb.int.coerceAtLeast(0)
                    bb.position((bb.position() + l).coerceAtMost(bytes.size))
                }
                'd', 'f', 'i', 'l', 'b', 'c' -> {
                    val arr = readArrayProp(type)
                    if (captureName == "Vertices" && arr is FloatArray) vertsList.add(arr)
                    if (captureName == "PolygonVertexIndex" && arr is IntArray) polyList.add(arr)
                }
            }
        }

        fun readNode(): Boolean {
            if (bb.remaining() < (if (is64) 25 else 13)) return false
            val endOffset = if (is64) bb.long else (bb.int.toLong() and 0xFFFFFFFFL)
            val numProps = if (is64) bb.long.toInt() else bb.int
            val propListLen = if (is64) bb.long else (bb.int.toLong() and 0xFFFFFFFFL)
            val nameLen = bb.get().toInt() and 0xFF
            if (endOffset == 0L) return false
            val name = readString(nameLen)
            val propStart = bb.position()
            for (p in 0 until numProps) {
                skipOrReadProperty(name)
            }
            bb.position((propStart + propListLen.toInt()).coerceAtMost(bytes.size))
            while (bb.position() < endOffset.toInt() && bb.position() < bytes.size) {
                if (!readNode()) break
            }
            bb.position(endOffset.toInt().coerceAtMost(bytes.size))
            return true
        }

        while (bb.hasRemaining()) {
            if (!readNode()) break
        }

        require(vertsList.isNotEmpty() && polyList.isNotEmpty()) {
            "FBX Binary did not contain mesh Vertices/PolygonVertexIndex nodes."
        }
        val objects = ArrayList<SceneObject>()
        val count = minOf(vertsList.size, polyList.size)
        for (i in 0 until count) {
            val vArr = normalizeScaleIfHuge(vertsList[i])
            val iArr = triangulateFbxPolygons(polyList[i].toList()).toIntArray()
            if (vArr.isNotEmpty() && iArr.isNotEmpty()) {
                val uvs = FloatArray((vArr.size / 3) * 2)
                objects.add(
                    SceneObject(
                        id = UUID.randomUUID().toString(),
                        name = if (count == 1) baseName else "${baseName}_$i",
                        type = SceneObjectType.MESH,
                        mesh = MeshData(vArr, MeshPrimitives.computeSmoothNormals(vArr, iArr), uvs, iArr)
                    )
                )
            }
        }
        require(objects.isNotEmpty()) { "Failed to decode FBX Binary mesh." }
        return objects
    }

    private fun inflateZlib(compressed: ByteArray): ByteArray {
        val inflater = Inflater()
        inflater.setInput(compressed)
        val out = ArrayList<Byte>()
        val buf = ByteArray(4096)
        while (!inflater.finished()) {
            val len = inflater.inflate(buf)
            if (len == 0) break
            for (i in 0 until len) out.add(buf[i])
        }
        inflater.end()
        return out.toByteArray()
    }

    private fun triangulateFbxPolygons(raw: List<Int>): List<Int> {
        val tris = ArrayList<Int>()
        val poly = ArrayList<Int>()
        for (idx in raw) {
            if (idx < 0) {
                poly.add((-idx) - 1)
                for (t in 1 until poly.size - 1) {
                    tris.add(poly[0])
                    tris.add(poly[t])
                    tris.add(poly[t + 1])
                }
                poly.clear()
            } else {
                poly.add(idx)
            }
        }
        return tris
    }

    private fun normalizeScaleIfHuge(verts: FloatArray): FloatArray {
        var maxExtent = 0f
        for (v in verts) maxExtent = maxOf(maxExtent, abs(v))
        if (maxExtent <= 25f) return verts
        val factor = 2.0f / maxExtent
        return FloatArray(verts.size) { verts[it] * factor }
    }

    // --- STL (Binary & ASCII) Parser ---
    private fun parseStl(baseName: String, bytes: ByteArray): List<SceneObject> {
        val textHead = bytes.copyOfRange(0, minOf(80, bytes.size)).decodeToString()
        val verts = ArrayList<Float>()
        val norms = ArrayList<Float>()
        val inds = ArrayList<Int>()
        if (textHead.trimStart().startsWith("solid") && bytes.decodeToString().contains("facet normal")) {
            val lines = bytes.decodeToString().lineSequence()
            for (raw in lines) {
                val t = raw.trim()
                if (t.startsWith("vertex ")) {
                    val p = t.split(Regex("\\s+"))
                    if (p.size >= 4) {
                        verts.add(p[1].toFloatOrNull() ?: 0f)
                        verts.add(p[2].toFloatOrNull() ?: 0f)
                        verts.add(p[3].toFloatOrNull() ?: 0f)
                        inds.add(inds.size)
                    }
                }
            }
        } else if (bytes.size >= 84) {
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            bb.position(80)
            val triCount = bb.int
            for (t in 0 until triCount) {
                if (bb.remaining() < 50) break
                val nx = bb.float; val ny = bb.float; val nz = bb.float
                repeat(3) {
                    verts.add(bb.float); verts.add(bb.float); verts.add(bb.float)
                    norms.add(nx); norms.add(ny); norms.add(nz)
                    inds.add(inds.size)
                }
                bb.short // attribute byte count
            }
        }
        require(verts.isNotEmpty()) { "STL contained no valid triangles." }
        val vArr = normalizeScaleIfHuge(verts.toFloatArray())
        val iArr = inds.toIntArray()
        val nArr = if (norms.size == vArr.size) norms.toFloatArray() else MeshPrimitives.computeSmoothNormals(vArr, iArr)
        return listOf(
            SceneObject(
                id = UUID.randomUUID().toString(),
                name = baseName,
                type = SceneObjectType.MESH,
                mesh = MeshData(vArr, nArr, FloatArray((vArr.size / 3) * 2), iArr)
            )
        )
    }
}
