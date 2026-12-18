package com.example.engine.model

import com.example.engine.math.Mat4
import com.example.engine.math.Vec3
import kotlin.math.*

object MeshOperations {

    fun evaluateDisplayMesh(
        obj: SceneObject,
        armature: SceneObject?
    ): MeshData? {
        var mesh = obj.mesh ?: return null
        if (armature != null && obj.boundArmatureId == armature.id && armature.bones.isNotEmpty()) {
            mesh = computeSkinnedMesh(mesh, obj, armature)
        }
        if (obj.modifiers.any { it.enabled }) {
            mesh = applyModifierStack(mesh, obj.modifiers)
        }
        return mesh
    }

    fun applyModifierStack(base: MeshData, modifiers: List<SceneModifier>): MeshData {
        var current = base
        for (mod in modifiers) {
            if (!mod.enabled) continue
            current = when (mod.type) {
                ModifierType.SUBDIVISION -> subdivideMesh(current, mod.levels.coerceIn(1, 3), smooth = true)
                ModifierType.MIRROR -> mirrorMesh(current, mod.mirrorX, mod.mirrorY, mod.mirrorZ)
                ModifierType.ARRAY -> arrayMesh(current, mod.arrayCount.coerceIn(1, 12), mod.arrayOffset)
                ModifierType.SOLIDIFY -> solidifyMesh(current, mod.thickness)
                ModifierType.BEVEL -> bevelMesh(current, mod.thickness.coerceIn(0.02f, 0.35f))
            }
        }
        return current
    }

    fun subdivideMesh(mesh: MeshData, levels: Int = 1, smooth: Boolean = true): MeshData {
        var curr = mesh
        repeat(levels) {
            val verts = curr.vertices.toMutableList()
            val uvs = curr.uvs.toMutableList()
            val midCache = HashMap<Long, Int>()
            val oldVertCount = curr.vertexCount

            fun getMid(a: Int, b: Int): Int {
                val min = min(a, b).toLong()
                val max = max(a, b).toLong()
                val key = (min shl 32) or max
                return midCache.getOrPut(key) {
                    val ax = verts[a * 3]; val ay = verts[a * 3 + 1]; val az = verts[a * 3 + 2]
                    val bx = verts[b * 3]; val by = verts[b * 3 + 1]; val bz = verts[b * 3 + 2]
                    verts.add((ax + bx) * 0.5f)
                    verts.add((ay + by) * 0.5f)
                    verts.add((az + bz) * 0.5f)
                    val ua = if (a * 2 + 1 < uvs.size) uvs[a * 2] to uvs[a * 2 + 1] else 0f to 0f
                    val ub = if (b * 2 + 1 < uvs.size) uvs[b * 2] to uvs[b * 2 + 1] else 0f to 0f
                    uvs.add((ua.first + ub.first) * 0.5f)
                    uvs.add((ua.second + ub.second) * 0.5f)
                    (verts.size / 3) - 1
                }
            }

            val newIndices = ArrayList<Int>(curr.indices.size * 4)
            var i = 0
            while (i + 2 < curr.indices.size) {
                val a = curr.indices[i]
                val b = curr.indices[i + 1]
                val c = curr.indices[i + 2]
                val ab = getMid(a, b)
                val bc = getMid(b, c)
                val ca = getMid(c, a)
                newIndices.addAll(listOf(a, ab, ca, b, bc, ab, c, ca, bc, ab, bc, ca))
                i += 3
            }

            val vArr = verts.toFloatArray()
            val iArr = newIndices.toIntArray()
            if (smooth) {
                // Gentle Laplacian relaxation pass for organic Catmull-like rounding
                val accum = FloatArray(vArr.size)
                val counts = IntArray(vArr.size / 3)
                var t = 0
                while (t + 2 < iArr.size) {
                    val i0 = iArr[t]; val i1 = iArr[t + 1]; val i2 = iArr[t + 2]
                    addNeighbor(vArr, accum, counts, i0, i1)
                    addNeighbor(vArr, accum, counts, i1, i2)
                    addNeighbor(vArr, accum, counts, i2, i0)
                    t += 3
                }
                for (vi in counts.indices) {
                    val c = counts[vi]
                    if (c > 0) {
                        val factor = if (vi < oldVertCount) 0.45f else 0.25f
                        vArr[vi * 3] = vArr[vi * 3] * (1f - factor) + (accum[vi * 3] / c) * factor
                        vArr[vi * 3 + 1] = vArr[vi * 3 + 1] * (1f - factor) + (accum[vi * 3 + 1] / c) * factor
                        vArr[vi * 3 + 2] = vArr[vi * 3 + 2] * (1f - factor) + (accum[vi * 3 + 2] / c) * factor
                    }
                }
            }
            curr = MeshData(vArr, MeshPrimitives.computeSmoothNormals(vArr, iArr), uvs.toFloatArray(), iArr)
        }
        return curr
    }

    private fun addNeighbor(vArr: FloatArray, accum: FloatArray, counts: IntArray, a: Int, b: Int) {
        accum[a * 3] += vArr[b * 3]; accum[a * 3 + 1] += vArr[b * 3 + 1]; accum[a * 3 + 2] += vArr[b * 3 + 2]
        counts[a]++
        accum[b * 3] += vArr[a * 3]; accum[b * 3 + 1] += vArr[a * 3 + 1]; accum[b * 3 + 2] += vArr[a * 3 + 2]
        counts[b]++
    }

    fun mirrorMesh(mesh: MeshData, mx: Boolean, my: Boolean, mz: Boolean): MeshData {
        var curr = mesh
        if (mx) curr = mirrorAxis(curr, 0)
        if (my) curr = mirrorAxis(curr, 1)
        if (mz) curr = mirrorAxis(curr, 2)
        return curr
    }

    private fun mirrorAxis(mesh: MeshData, axis: Int): MeshData {
        val vCount = mesh.vertexCount
        val verts = FloatArray(mesh.vertices.size * 2)
        System.arraycopy(mesh.vertices, 0, verts, 0, mesh.vertices.size)
        for (i in 0 until vCount) {
            val base = i * 3
            val dest = (vCount + i) * 3
            verts[dest] = if (axis == 0) -mesh.vertices[base] else mesh.vertices[base]
            verts[dest + 1] = if (axis == 1) -mesh.vertices[base + 1] else mesh.vertices[base + 1]
            verts[dest + 2] = if (axis == 2) -mesh.vertices[base + 2] else mesh.vertices[base + 2]
        }
        val uvs = FloatArray(mesh.uvs.size * 2)
        System.arraycopy(mesh.uvs, 0, uvs, 0, mesh.uvs.size)
        System.arraycopy(mesh.uvs, 0, uvs, mesh.uvs.size, mesh.uvs.size)

        val inds = IntArray(mesh.indices.size * 2)
        System.arraycopy(mesh.indices, 0, inds, 0, mesh.indices.size)
        var i = 0
        while (i + 2 < mesh.indices.size) {
            val dest = mesh.indices.size + i
            inds[dest] = mesh.indices[i] + vCount
            inds[dest + 1] = mesh.indices[i + 2] + vCount
            inds[dest + 2] = mesh.indices[i + 1] + vCount
            i += 3
        }
        return MeshData(verts, MeshPrimitives.computeSmoothNormals(verts, inds), uvs, inds)
    }

    fun arrayMesh(mesh: MeshData, count: Int, offset: Vec3): MeshData {
        if (count <= 1) return mesh
        val vCount = mesh.vertexCount
        val verts = FloatArray(mesh.vertices.size * count)
        val uvs = FloatArray(mesh.uvs.size * count)
        val inds = IntArray(mesh.indices.size * count)
        for (c in 0 until count) {
            val dx = offset.x * c; val dy = offset.y * c; val dz = offset.z * c
            val vBase = c * mesh.vertices.size
            for (i in 0 until vCount) {
                verts[vBase + i * 3] = mesh.vertices[i * 3] + dx
                verts[vBase + i * 3 + 1] = mesh.vertices[i * 3 + 1] + dy
                verts[vBase + i * 3 + 2] = mesh.vertices[i * 3 + 2] + dz
            }
            System.arraycopy(mesh.uvs, 0, uvs, c * mesh.uvs.size, mesh.uvs.size)
            val iBase = c * mesh.indices.size
            val vertOffset = c * vCount
            for (k in mesh.indices.indices) {
                inds[iBase + k] = mesh.indices[k] + vertOffset
            }
        }
        return MeshData(verts, MeshPrimitives.computeSmoothNormals(verts, inds), uvs, inds)
    }

    fun solidifyMesh(mesh: MeshData, thickness: Float): MeshData {
        val vCount = mesh.vertexCount
        val verts = FloatArray(mesh.vertices.size * 2)
        System.arraycopy(mesh.vertices, 0, verts, 0, mesh.vertices.size)
        for (i in 0 until vCount) {
            val b = i * 3
            val d = (vCount + i) * 3
            verts[d] = mesh.vertices[b] + mesh.normals[b] * thickness
            verts[d + 1] = mesh.vertices[b + 1] + mesh.normals[b + 1] * thickness
            verts[d + 2] = mesh.vertices[b + 2] + mesh.normals[b + 2] * thickness
        }
        val uvs = FloatArray(mesh.uvs.size * 2)
        System.arraycopy(mesh.uvs, 0, uvs, 0, mesh.uvs.size)
        System.arraycopy(mesh.uvs, 0, uvs, mesh.uvs.size, mesh.uvs.size)
        val inds = IntArray(mesh.indices.size * 2)
        System.arraycopy(mesh.indices, 0, inds, 0, mesh.indices.size)
        var i = 0
        while (i + 2 < mesh.indices.size) {
            val d = mesh.indices.size + i
            inds[d] = mesh.indices[i] + vCount
            inds[d + 1] = mesh.indices[i + 2] + vCount
            inds[d + 2] = mesh.indices[i + 1] + vCount
            i += 3
        }
        return MeshData(verts, MeshPrimitives.computeSmoothNormals(verts, inds), uvs, inds)
    }

    fun bevelMesh(mesh: MeshData, amount: Float): MeshData {
        // Subdivide once and contract sharp corners slightly along inward normal
        val sub = subdivideMesh(mesh, 1, smooth = true)
        val v = sub.vertices.copyOf()
        for (i in 0 until sub.vertexCount) {
            val b = i * 3
            v[b] -= sub.normals[b] * (amount * 0.15f)
            v[b + 1] -= sub.normals[b + 1] * (amount * 0.15f)
            v[b + 2] -= sub.normals[b + 2] * (amount * 0.15f)
        }
        return MeshData(v, MeshPrimitives.computeSmoothNormals(v, sub.indices), sub.uvs, sub.indices)
    }

    // --- Edit Mode Operations ---

    fun extrudeSelectedFace(mesh: MeshData, faceIdx: Int, distance: Float = 0.45f): MeshData {
        if (faceIdx < 0 || faceIdx * 3 + 2 >= mesh.indices.size) return mesh
        val i0 = mesh.indices[faceIdx * 3]
        val i1 = mesh.indices[faceIdx * 3 + 1]
        val i2 = mesh.indices[faceIdx * 3 + 2]

        val p0 = Vec3(mesh.vertices[i0 * 3], mesh.vertices[i0 * 3 + 1], mesh.vertices[i0 * 3 + 2])
        val p1 = Vec3(mesh.vertices[i1 * 3], mesh.vertices[i1 * 3 + 1], mesh.vertices[i1 * 3 + 2])
        val p2 = Vec3(mesh.vertices[i2 * 3], mesh.vertices[i2 * 3 + 1], mesh.vertices[i2 * 3 + 2])
        val faceNormal = (p1 - p0).cross(p2 - p0).normalized()
        val offset = faceNormal * distance

        val verts = mesh.vertices.toMutableList()
        val uvs = mesh.uvs.toMutableList()
        val baseIdx = mesh.vertexCount

        listOf(p0 + offset, p1 + offset, p2 + offset).forEach { p ->
            verts.addAll(listOf(p.x, p.y, p.z))
            uvs.addAll(listOf(0.5f, 0.5f))
        }
        val n0 = baseIdx; val n1 = baseIdx + 1; val n2 = baseIdx + 2
        val inds = mesh.indices.toMutableList()
        // Replace cap face with extruded cap
        inds[faceIdx * 3] = n0
        inds[faceIdx * 3 + 1] = n1
        inds[faceIdx * 3 + 2] = n2
        // Add 3 side quads (6 triangles)
        inds.addAll(listOf(i0, i1, n0, i1, n1, n0))
        inds.addAll(listOf(i1, i2, n1, i2, n2, n1))
        inds.addAll(listOf(i2, i0, n2, i0, n0, n2))

        val vArr = verts.toFloatArray()
        val iArr = inds.toIntArray()
        return mesh.copy(
            vertices = vArr,
            normals = MeshPrimitives.computeSmoothNormals(vArr, iArr),
            uvs = uvs.toFloatArray(),
            indices = iArr
        )
    }

    fun insetSelectedFace(mesh: MeshData, faceIdx: Int, insetFactor: Float = 0.28f): MeshData {
        if (faceIdx < 0 || faceIdx * 3 + 2 >= mesh.indices.size) return mesh
        val i0 = mesh.indices[faceIdx * 3]
        val i1 = mesh.indices[faceIdx * 3 + 1]
        val i2 = mesh.indices[faceIdx * 3 + 2]

        val p0 = Vec3(mesh.vertices[i0 * 3], mesh.vertices[i0 * 3 + 1], mesh.vertices[i0 * 3 + 2])
        val p1 = Vec3(mesh.vertices[i1 * 3], mesh.vertices[i1 * 3 + 1], mesh.vertices[i1 * 3 + 2])
        val p2 = Vec3(mesh.vertices[i2 * 3], mesh.vertices[i2 * 3 + 1], mesh.vertices[i2 * 3 + 2])
        val center = (p0 + p1 + p2) / 3f

        val verts = mesh.vertices.toMutableList()
        val uvs = mesh.uvs.toMutableList()
        val baseIdx = mesh.vertexCount
        listOf(p0.lerp(center, insetFactor), p1.lerp(center, insetFactor), p2.lerp(center, insetFactor)).forEach { p ->
            verts.addAll(listOf(p.x, p.y, p.z))
            uvs.addAll(listOf(0.5f, 0.5f))
        }
        val n0 = baseIdx; val n1 = baseIdx + 1; val n2 = baseIdx + 2
        val inds = mesh.indices.toMutableList()
        inds[faceIdx * 3] = n0
        inds[faceIdx * 3 + 1] = n1
        inds[faceIdx * 3 + 2] = n2
        inds.addAll(listOf(i0, i1, n0, i1, n1, n0))
        inds.addAll(listOf(i1, i2, n1, i2, n2, n1))
        inds.addAll(listOf(i2, i0, n2, i0, n0, n2))

        val vArr = verts.toFloatArray()
        val iArr = inds.toIntArray()
        return mesh.copy(
            vertices = vArr,
            normals = MeshPrimitives.computeSmoothNormals(vArr, iArr),
            uvs = uvs.toFloatArray(),
            indices = iArr
        )
    }

    fun moveVertex(mesh: MeshData, vertexIdx: Int, deltaLocal: Vec3): MeshData {
        if (vertexIdx < 0 || vertexIdx >= mesh.vertexCount) return mesh
        val v = mesh.vertices.copyOf()
        v[vertexIdx * 3] += deltaLocal.x
        v[vertexIdx * 3 + 1] += deltaLocal.y
        v[vertexIdx * 3 + 2] += deltaLocal.z
        return mesh.copy(vertices = v, normals = MeshPrimitives.computeSmoothNormals(v, mesh.indices))
    }

    // --- Sculpting ---

    fun applySculptBrush(
        mesh: MeshData,
        hitLocal: Vec3,
        brush: SculptBrush,
        radius: Float,
        strength: Float,
        grabDeltaLocal: Vec3 = Vec3.ZERO
    ): MeshData {
        val v = mesh.vertices.copyOf()
        val n = mesh.normals
        val rSq = radius * radius
        var modified = false

        // Compute average normal inside brush for Clay brush
        var avgN = Vec3.ZERO
        if (brush == SculptBrush.CLAY || brush == SculptBrush.INFLATE || brush == SculptBrush.CREASE) {
            var count = 0
            for (i in 0 until mesh.vertexCount) {
                val px = v[i * 3]; val py = v[i * 3 + 1]; val pz = v[i * 3 + 2]
                val dx = px - hitLocal.x; val dy = py - hitLocal.y; val dz = pz - hitLocal.z
                if (dx * dx + dy * dy + dz * dz <= rSq) {
                    avgN += Vec3(n[i * 3], n[i * 3 + 1], n[i * 3 + 2])
                    count++
                }
            }
            if (count > 0) avgN = avgN.normalized()
        }

        for (i in 0 until mesh.vertexCount) {
            val b = i * 3
            val p = Vec3(v[b], v[b + 1], v[b + 2])
            val dist = p.distanceTo(hitLocal)
            if (dist < radius) {
                modified = true
                val t = 1f - (dist / radius)
                val falloff = t * t * (3f - 2f * t) // smoothstep falloff
                val vn = Vec3(n[b], n[b + 1], n[b + 2])
                val disp = when (brush) {
                    SculptBrush.CLAY -> avgN * (strength * 0.14f * falloff)
                    SculptBrush.INFLATE -> vn * (strength * 0.14f * falloff)
                    SculptBrush.CREASE -> -avgN * (strength * 0.15f * falloff * falloff)
                    SculptBrush.GRAB -> grabDeltaLocal * falloff
                    SculptBrush.SMOOTH -> {
                        val target = hitLocal.lerp(p, 0.85f)
                        (target - p) * (strength * 0.25f * falloff)
                    }
                }
                v[b] += disp.x
                v[b + 1] += disp.y
                v[b + 2] += disp.z
            }
        }
        return if (modified) {
            mesh.copy(vertices = v, normals = MeshPrimitives.computeSmoothNormals(v, mesh.indices))
        } else mesh
    }

    // --- Rigging & Linear Blend Skinning ---

    fun autoBindMeshToArmature(mesh: MeshData, meshObj: SceneObject, armature: SceneObject): MeshData {
        if (armature.bones.isEmpty()) return mesh
        val meshToWorld = Mat4.trs(meshObj.location, meshObj.rotationDeg, meshObj.scale)
        val armToWorld = Mat4.trs(armature.location, armature.rotationDeg, armature.scale)
        val worldToArm = armToWorld.inverse()

        val vCount = mesh.vertexCount
        val skinIndices = IntArray(vCount * 4)
        val skinWeights = FloatArray(vCount * 4)

        for (i in 0 until vCount) {
            val localP = Vec3(mesh.vertices[i * 3], mesh.vertices[i * 3 + 1], mesh.vertices[i * 3 + 2])
            val armSpaceP = worldToArm.transformPoint(meshToWorld.transformPoint(localP))

            val boneScores = armature.bones.mapIndexed { bIdx, bone ->
                val seg = bone.tailLocal - bone.headLocal
                val segLenSq = seg.lengthSquared().coerceAtLeast(1e-5f)
                val proj = ((armSpaceP - bone.headLocal).dot(seg) / segLenSq).coerceIn(0f, 1f)
                val closest = bone.headLocal + seg * proj
                val d = armSpaceP.distanceTo(closest).coerceAtLeast(0.03f)
                bIdx to (1f / (d * d))
            }.sortedByDescending { it.second }.take(4)

            val total = boneScores.sumOf { it.second.toDouble() }.toFloat().coerceAtLeast(1e-6f)
            for (k in 0 until 4) {
                val entry = boneScores.getOrNull(k)
                skinIndices[i * 4 + k] = entry?.first ?: 0
                skinWeights[i * 4 + k] = if (entry != null) entry.second / total else 0f
            }
        }
        return mesh.copy(skinIndices = skinIndices, skinWeights = skinWeights)
    }

    fun computeBonePoseMatrices(bones: List<BoneData>): Map<String, Mat4> {
        val byId = bones.associateBy { it.id }
        val deltaCache = HashMap<String, Mat4>()

        fun getDelta(bone: BoneData): Mat4 {
            deltaCache[bone.id]?.let { return it }
            val parentDelta = bone.parentId?.let { byId[it] }?.let { getDelta(it) } ?: Mat4.identity()
            val pivot = bone.headLocal
            val localPose = Mat4.translation(pivot + bone.poseOffset) *
                Mat4.trs(Vec3.ZERO, bone.poseRotationDeg, Vec3.ONE) *
                Mat4.translation(-pivot)
            val total = parentDelta * localPose
            deltaCache[bone.id] = total
            return total
        }
        bones.forEach { getDelta(it) }
        return deltaCache
    }

    fun computeSkinnedMesh(mesh: MeshData, meshObj: SceneObject, armature: SceneObject): MeshData {
        if (mesh.skinWeights.size < mesh.vertexCount * 4 || armature.bones.isEmpty()) return mesh
        val boneDeltas = computeBonePoseMatrices(armature.bones)
        val deltaList = armature.bones.map { boneDeltas[it.id] ?: Mat4.identity() }

        val meshToWorld = Mat4.trs(meshObj.location, meshObj.rotationDeg, meshObj.scale)
        val worldToMesh = meshToWorld.inverse()
        val armToWorld = Mat4.trs(armature.location, armature.rotationDeg, armature.scale)
        val worldToArm = armToWorld.inverse()

        val outVerts = FloatArray(mesh.vertices.size)
        for (i in 0 until mesh.vertexCount) {
            val pLocal = Vec3(mesh.vertices[i * 3], mesh.vertices[i * 3 + 1], mesh.vertices[i * 3 + 2])
            val pArm = worldToArm.transformPoint(meshToWorld.transformPoint(pLocal))
            var accum = Vec3.ZERO
            var wSum = 0f
            for (k in 0 until 4) {
                val w = mesh.skinWeights[i * 4 + k]
                val bIdx = mesh.skinIndices[i * 4 + k]
                if (w > 1e-4f && bIdx in deltaList.indices) {
                    accum += deltaList[bIdx].transformPoint(pArm) * w
                    wSum += w
                }
            }
            val finalArm = if (wSum > 1e-4f) accum / wSum else pArm
            val finalLocal = worldToMesh.transformPoint(armToWorld.transformPoint(finalArm))
            outVerts[i * 3] = finalLocal.x
            outVerts[i * 3 + 1] = finalLocal.y
            outVerts[i * 3 + 2] = finalLocal.z
        }
        return mesh.copy(vertices = outVerts, normals = MeshPrimitives.computeSmoothNormals(outVerts, mesh.indices))
    }
}
