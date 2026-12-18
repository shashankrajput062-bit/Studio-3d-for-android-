package com.example.engine.model

import com.example.engine.math.Vec3
import kotlin.math.*

object MeshPrimitives {

    fun createCube(size: Float = 2f): MeshData {
        val h = size * 0.5f
        val vertices = floatArrayOf(
            -h, -h,  h, // 0 front-bottom-left
             h, -h,  h, // 1 front-bottom-right
             h,  h,  h, // 2 front-top-right
            -h,  h,  h, // 3 front-top-left
            -h, -h, -h, // 4 back-bottom-left
             h, -h, -h, // 5 back-bottom-right
             h,  h, -h, // 6 back-top-right
            -h,  h, -h  // 7 back-top-left
        )
        val uvs = floatArrayOf(
            0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f,
            1f, 0f, 0f, 0f, 0f, 1f, 1f, 1f
        )
        val indices = intArrayOf(
            0, 1, 2, 0, 2, 3, // Front
            5, 4, 7, 5, 7, 6, // Back
            4, 0, 3, 4, 3, 7, // Left
            1, 5, 6, 1, 6, 2, // Right
            3, 2, 6, 3, 6, 7, // Top
            4, 5, 1, 4, 1, 0  // Bottom
        )
        val normals = computeSmoothNormals(vertices, indices)
        return MeshData(vertices, normals, uvs, indices)
    }

    fun createUvSphere(radius: Float = 1f, segments: Int = 24, rings: Int = 16): MeshData {
        val verts = ArrayList<Float>()
        val uvs = ArrayList<Float>()
        val inds = ArrayList<Int>()

        for (r in 0..rings) {
            val v = r.toFloat() / rings
            val phi = v * PI.toFloat()
            val y = cos(phi) * radius
            val ringRadius = sin(phi) * radius
            for (s in 0..segments) {
                val u = s.toFloat() / segments
                val theta = u * 2f * PI.toFloat()
                val x = cos(theta) * ringRadius
                val z = sin(theta) * ringRadius
                verts.add(x); verts.add(y); verts.add(z)
                uvs.add(u); uvs.add(1f - v)
            }
        }

        val stride = segments + 1
        for (r in 0 until rings) {
            for (s in 0 until segments) {
                val a = r * stride + s
                val b = a + stride
                val c = b + 1
                val d = a + 1
                if (r != 0) {
                    inds.add(a); inds.add(d); inds.add(b)
                }
                if (r != rings - 1) {
                    inds.add(d); inds.add(c); inds.add(b)
                }
            }
        }
        val vArr = verts.toFloatArray()
        val iArr = inds.toIntArray()
        return MeshData(vArr, computeSmoothNormals(vArr, iArr), uvs.toFloatArray(), iArr)
    }

    fun createIcosphere(radius: Float = 1f, subdivisions: Int = 2): MeshData {
        val t = (1f + sqrt(5f)) / 2f
        val baseVerts = mutableListOf(
            Vec3(-1f, t, 0f), Vec3(1f, t, 0f), Vec3(-1f, -t, 0f), Vec3(1f, -t, 0f),
            Vec3(0f, -1f, t), Vec3(0f, 1f, t), Vec3(0f, -1f, -t), Vec3(0f, 1f, -t),
            Vec3(t, 0f, -1f), Vec3(t, 0f, 1f), Vec3(-t, 0f, -1f), Vec3(-t, 0f, 1f)
        ).map { it.normalized() * radius }.toMutableList()

        var faces = mutableListOf(
            0, 11, 5, 0, 5, 1, 0, 1, 7, 0, 7, 10, 0, 10, 11,
            1, 5, 9, 5, 11, 4, 11, 10, 2, 10, 7, 6, 7, 1, 8,
            3, 9, 4, 3, 4, 2, 3, 2, 6, 3, 6, 8, 3, 8, 9,
            4, 9, 5, 2, 4, 11, 6, 2, 10, 8, 6, 7, 9, 8, 1
        )

        repeat(subdivisions.coerceIn(0, 3)) {
            val midCache = HashMap<Long, Int>()
            fun midpoint(a: Int, b: Int): Int {
                val min = min(a, b).toLong()
                val max = max(a, b).toLong()
                val key = (min shl 32) or max
                return midCache.getOrPut(key) {
                    val mid = ((baseVerts[a] + baseVerts[b]) * 0.5f).normalized() * radius
                    baseVerts.add(mid)
                    baseVerts.size - 1
                }
            }
            val nextFaces = ArrayList<Int>(faces.size * 4)
            var i = 0
            while (i < faces.size) {
                val a = faces[i]
                val b = faces[i + 1]
                val c = faces[i + 2]
                val ab = midpoint(a, b)
                val bc = midpoint(b, c)
                val ca = midpoint(c, a)
                nextFaces.addAll(listOf(a, ab, ca, b, bc, ab, c, ca, bc, ab, bc, ca))
                i += 3
            }
            faces = nextFaces
        }

        val vArr = FloatArray(baseVerts.size * 3)
        val uvArr = FloatArray(baseVerts.size * 2)
        baseVerts.forEachIndexed { idx, v ->
            vArr[idx * 3] = v.x
            vArr[idx * 3 + 1] = v.y
            vArr[idx * 3 + 2] = v.z
            uvArr[idx * 2] = 0.5f + atan2(v.z, v.x) / (2f * PI.toFloat())
            uvArr[idx * 2 + 1] = 0.5f - asin((v.y / radius).coerceIn(-1f, 1f)) / PI.toFloat()
        }
        val iArr = faces.toIntArray()
        return MeshData(vArr, computeSmoothNormals(vArr, iArr), uvArr, iArr)
    }

    fun createCylinder(radius: Float = 1f, height: Float = 2f, segments: Int = 24): MeshData {
        val verts = ArrayList<Float>()
        val uvs = ArrayList<Float>()
        val inds = ArrayList<Int>()
        val halfH = height * 0.5f

        // Top & bottom center vertices
        verts.addAll(listOf(0f, halfH, 0f)) // 0
        uvs.addAll(listOf(0.5f, 0.5f))
        verts.addAll(listOf(0f, -halfH, 0f)) // 1
        uvs.addAll(listOf(0.5f, 0.5f))

        val ringStart = 2
        for (i in 0 until segments) {
            val angle = (i.toFloat() / segments) * 2f * PI.toFloat()
            val x = cos(angle) * radius
            val z = sin(angle) * radius
            val u = i.toFloat() / segments
            verts.addAll(listOf(x, halfH, z))
            uvs.addAll(listOf(u, 1f))
            verts.addAll(listOf(x, -halfH, z))
            uvs.addAll(listOf(u, 0f))
        }

        for (i in 0 until segments) {
            val next = (i + 1) % segments
            val t0 = ringStart + i * 2
            val b0 = t0 + 1
            val t1 = ringStart + next * 2
            val b1 = t1 + 1

            // Side quad
            inds.addAll(listOf(t0, t1, b0, t1, b1, b0))
            // Top cap
            inds.addAll(listOf(0, t1, t0))
            // Bottom cap
            inds.addAll(listOf(1, b0, b1))
        }

        val vArr = verts.toFloatArray()
        val iArr = inds.toIntArray()
        return MeshData(vArr, computeSmoothNormals(vArr, iArr), uvs.toFloatArray(), iArr)
    }

    fun createCone(radius: Float = 1f, height: Float = 2f, segments: Int = 24): MeshData {
        val verts = ArrayList<Float>()
        val uvs = ArrayList<Float>()
        val inds = ArrayList<Int>()
        val halfH = height * 0.5f

        verts.addAll(listOf(0f, halfH, 0f)) // 0: apex
        uvs.addAll(listOf(0.5f, 1f))
        verts.addAll(listOf(0f, -halfH, 0f)) // 1: bottom center
        uvs.addAll(listOf(0.5f, 0.5f))

        for (i in 0 until segments) {
            val angle = (i.toFloat() / segments) * 2f * PI.toFloat()
            val x = cos(angle) * radius
            val z = sin(angle) * radius
            verts.addAll(listOf(x, -halfH, z))
            uvs.addAll(listOf(i.toFloat() / segments, 0f))
        }

        for (i in 0 until segments) {
            val next = (i + 1) % segments
            val c0 = 2 + i
            val c1 = 2 + next
            inds.addAll(listOf(0, c1, c0))
            inds.addAll(listOf(1, c0, c1))
        }

        val vArr = verts.toFloatArray()
        val iArr = inds.toIntArray()
        return MeshData(vArr, computeSmoothNormals(vArr, iArr), uvs.toFloatArray(), iArr)
    }

    fun createPlane(size: Float = 3f, subdivisions: Int = 4): MeshData {
        val n = subdivisions.coerceIn(1, 16)
        val half = size * 0.5f
        val verts = ArrayList<Float>()
        val uvs = ArrayList<Float>()
        val inds = ArrayList<Int>()

        for (z in 0..n) {
            val fz = z.toFloat() / n
            val pz = -half + fz * size
            for (x in 0..n) {
                val fx = x.toFloat() / n
                val px = -half + fx * size
                verts.addAll(listOf(px, 0f, pz))
                uvs.addAll(listOf(fx, fz))
            }
        }
        val stride = n + 1
        for (z in 0 until n) {
            for (x in 0 until n) {
                val a = z * stride + x
                val b = a + 1
                val c = a + stride
                val d = c + 1
                inds.addAll(listOf(a, c, b, b, c, d))
            }
        }
        val vArr = verts.toFloatArray()
        val iArr = inds.toIntArray()
        return MeshData(vArr, computeSmoothNormals(vArr, iArr), uvs.toFloatArray(), iArr)
    }

    fun createTorus(
        majorRadius: Float = 1f,
        minorRadius: Float = 0.35f,
        majorSegments: Int = 28,
        minorSegments: Int = 16
    ): MeshData {
        val verts = ArrayList<Float>()
        val uvs = ArrayList<Float>()
        val inds = ArrayList<Int>()

        for (i in 0..majorSegments) {
            val u = i.toFloat() / majorSegments
            val theta = u * 2f * PI.toFloat()
            val cosT = cos(theta)
            val sinT = sin(theta)
            for (j in 0..minorSegments) {
                val v = j.toFloat() / minorSegments
                val phi = v * 2f * PI.toFloat()
                val cosP = cos(phi)
                val sinP = sin(phi)
                val r = majorRadius + minorRadius * cosP
                val x = r * cosT
                val y = minorRadius * sinP
                val z = r * sinT
                verts.addAll(listOf(x, y, z))
                uvs.addAll(listOf(u, v))
            }
        }
        val stride = minorSegments + 1
        for (i in 0 until majorSegments) {
            for (j in 0 until minorSegments) {
                val a = i * stride + j
                val b = a + stride
                val c = b + 1
                val d = a + 1
                inds.addAll(listOf(a, b, d, d, b, c))
            }
        }
        val vArr = verts.toFloatArray()
        val iArr = inds.toIntArray()
        return MeshData(vArr, computeSmoothNormals(vArr, iArr), uvs.toFloatArray(), iArr)
    }

    fun createGear(teeth: Int = 12, radius: Float = 1.2f, thickness: Float = 0.4f): MeshData {
        val verts = ArrayList<Float>()
        val uvs = ArrayList<Float>()
        val inds = ArrayList<Int>()
        val steps = teeth * 4
        val halfT = thickness * 0.5f
        val innerR = radius * 0.35f

        for (i in 0 until steps) {
            val angle = (i.toFloat() / steps) * 2f * PI.toFloat()
            val phase = i % 4
            val outerR = if (phase == 1 || phase == 2) radius * 1.22f else radius * 0.9f
            val cx = cos(angle)
            val cz = sin(angle)
            val u = i.toFloat() / steps
            // 0: top outer, 1: bottom outer, 2: top inner, 3: bottom inner
            verts.addAll(listOf(cx * outerR, halfT, cz * outerR)); uvs.addAll(listOf(u, 1f))
            verts.addAll(listOf(cx * outerR, -halfT, cz * outerR)); uvs.addAll(listOf(u, 0f))
            verts.addAll(listOf(cx * innerR, halfT, cz * innerR)); uvs.addAll(listOf(u, 0.5f))
            verts.addAll(listOf(cx * innerR, -halfT, cz * innerR)); uvs.addAll(listOf(u, 0.5f))
        }
        for (i in 0 until steps) {
            val next = (i + 1) % steps
            val a = i * 4
            val b = next * 4
            // outer wall
            inds.addAll(listOf(a, b, a + 1, b, b + 1, a + 1))
            // inner bore
            inds.addAll(listOf(a + 2, a + 3, b + 2, b + 2, a + 3, b + 3))
            // top ring
            inds.addAll(listOf(a, a + 2, b, b, a + 2, b + 2))
            // bottom ring
            inds.addAll(listOf(a + 1, b + 1, a + 3, b + 1, b + 3, a + 3))
        }
        val vArr = verts.toFloatArray()
        val iArr = inds.toIntArray()
        return MeshData(vArr, computeSmoothNormals(vArr, iArr), uvs.toFloatArray(), iArr)
    }

    fun createSuzanne(): MeshData {
        // Stylized sculpted monkey head composed of deformed icosphere + ears + snout
        val head = createIcosphere(0.85f, 2)
        val v = head.vertices.copyOf()
        for (i in 0 until v.size / 3) {
            var x = v[i * 3]
            var y = v[i * 3 + 1]
            var z = v[i * 3 + 2]
            // Elongate snout forward (+Z, lower Y)
            if (z > 0.25f && y < 0.2f && abs(x) < 0.45f) {
                z += 0.35f * (z - 0.25f)
                y -= 0.1f
            }
            // Brow ridge
            if (z > 0.3f && y in 0.15f..0.48f) {
                z += 0.12f
            }
            // Flared ears on X sides
            if (abs(x) > 0.62f && y in -0.25f..0.45f && z < 0.2f) {
                x *= 1.48f
                y *= 1.15f
            }
            // Slight chin taper
            if (y < -0.35f) {
                x *= 0.85f
            }
            v[i * 3] = x
            v[i * 3 + 1] = y
            v[i * 3 + 2] = z
        }
        return MeshData(v, computeSmoothNormals(v, head.indices), head.uvs, head.indices)
    }

    fun createHumanoidRig(): List<BoneData> = listOf(
        BoneData("bone_root", "Root", null, Vec3(0f, -1.0f, 0f), Vec3(0f, -0.3f, 0f)),
        BoneData("bone_spine", "Spine", "bone_root", Vec3(0f, -0.3f, 0f), Vec3(0f, 0.45f, 0f)),
        BoneData("bone_head", "Head", "bone_spine", Vec3(0f, 0.45f, 0f), Vec3(0f, 1.15f, 0f)),
        BoneData("bone_arm_l", "Arm.L", "bone_spine", Vec3(0.25f, 0.35f, 0f), Vec3(1.1f, 0.2f, 0f)),
        BoneData("bone_arm_r", "Arm.R", "bone_spine", Vec3(-0.25f, 0.35f, 0f), Vec3(-1.1f, 0.2f, 0f))
    )

    fun computeSmoothNormals(vertices: FloatArray, indices: IntArray): FloatArray {
        val normals = FloatArray(vertices.size)
        var i = 0
        while (i + 2 < indices.size) {
            val i0 = indices[i] * 3
            val i1 = indices[i + 1] * 3
            val i2 = indices[i + 2] * 3
            if (i0 + 2 < vertices.size && i1 + 2 < vertices.size && i2 + 2 < vertices.size) {
                val ax = vertices[i0]; val ay = vertices[i0 + 1]; val az = vertices[i0 + 2]
                val bx = vertices[i1]; val by = vertices[i1 + 1]; val bz = vertices[i1 + 2]
                val cx = vertices[i2]; val cy = vertices[i2 + 1]; val cz = vertices[i2 + 2]
                val ux = bx - ax; val uy = by - ay; val uz = bz - az
                val vx = cx - ax; val vy = cy - ay; val vz = cz - az
                val nx = uy * vz - uz * vy
                val ny = uz * vx - ux * vz
                val nz = ux * vy - uy * vx
                normals[i0] += nx; normals[i0 + 1] += ny; normals[i0 + 2] += nz
                normals[i1] += nx; normals[i1 + 1] += ny; normals[i1 + 2] += nz
                normals[i2] += nx; normals[i2 + 1] += ny; normals[i2 + 2] += nz
            }
            i += 3
        }
        var v = 0
        while (v + 2 < normals.size) {
            val nx = normals[v]; val ny = normals[v + 1]; val nz = normals[v + 2]
            val len = sqrt(nx * nx + ny * ny + nz * nz)
            if (len > 1e-6f) {
                normals[v] = nx / len
                normals[v + 1] = ny / len
                normals[v + 2] = nz / len
            } else {
                normals[v] = 0f; normals[v + 1] = 1f; normals[v + 2] = 0f
            }
            v += 3
        }
        return normals
    }
}
