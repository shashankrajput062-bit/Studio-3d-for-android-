package com.example.engine.math

import android.opengl.Matrix
import kotlin.math.*

data class Vec2(val x: Float = 0f, val y: Float = 0f)

data class Vec3(val x: Float = 0f, val y: Float = 0f, val z: Float = 0f) {
    operator fun plus(other: Vec3) = Vec3(x + other.x, y + other.y, z + other.z)
    operator fun minus(other: Vec3) = Vec3(x - other.x, y - other.y, z - other.z)
    operator fun times(scalar: Float) = Vec3(x * scalar, y * scalar, z * scalar)
    operator fun div(scalar: Float) = Vec3(x / scalar, y / scalar, z / scalar)
    operator fun unaryMinus() = Vec3(-x, -y, -z)

    fun dot(other: Vec3): Float = x * other.x + y * other.y + z * other.z

    fun cross(other: Vec3): Vec3 = Vec3(
        y * other.z - z * other.y,
        z * other.x - x * other.z,
        x * other.y - y * other.x
    )

    fun lengthSquared(): Float = x * x + y * y + z * z
    fun length(): Float = sqrt(lengthSquared())

    fun normalized(): Vec3 {
        val len = length()
        return if (len > 1e-6f) Vec3(x / len, y / len, z / len) else Vec3(0f, 1f, 0f)
    }

    fun distanceTo(other: Vec3): Float = (this - other).length()

    fun lerp(target: Vec3, t: Float): Vec3 = Vec3(
        x + (target.x - x) * t,
        y + (target.y - y) * t,
        z + (target.z - z) * t
    )

    companion object {
        val ZERO = Vec3(0f, 0f, 0f)
        val ONE = Vec3(1f, 1f, 1f)
        val UNIT_X = Vec3(1f, 0f, 0f)
        val UNIT_Y = Vec3(0f, 1f, 0f)
        val UNIT_Z = Vec3(0f, 0f, 1f)
    }
}

class Mat4(val data: FloatArray = FloatArray(16).also { Matrix.setIdentityM(it, 0) }) {

    operator fun times(other: Mat4): Mat4 {
        val out = FloatArray(16)
        Matrix.multiplyMM(out, 0, this.data, 0, other.data, 0)
        return Mat4(out)
    }

    fun inverse(): Mat4 {
        val out = FloatArray(16)
        val ok = Matrix.invertM(out, 0, data, 0)
        return if (ok) Mat4(out) else identity()
    }

    fun transformPoint(p: Vec3): Vec3 {
        val x = data[0] * p.x + data[4] * p.y + data[8] * p.z + data[12]
        val y = data[1] * p.x + data[5] * p.y + data[9] * p.z + data[13]
        val z = data[2] * p.x + data[6] * p.y + data[10] * p.z + data[14]
        val w = data[3] * p.x + data[7] * p.y + data[11] * p.z + data[15]
        return if (abs(w) > 1e-6f && abs(w - 1f) > 1e-6f) Vec3(x / w, y / w, z / w) else Vec3(x, y, z)
    }

    fun transformDirection(d: Vec3): Vec3 {
        val x = data[0] * d.x + data[4] * d.y + data[8] * d.z
        val y = data[1] * d.x + data[5] * d.y + data[9] * d.z
        val z = data[2] * d.x + data[6] * d.y + data[10] * d.z
        return Vec3(x, y, z)
    }

    companion object {
        fun identity(): Mat4 = Mat4()

        fun translation(t: Vec3): Mat4 {
            val m = FloatArray(16)
            Matrix.setIdentityM(m, 0)
            Matrix.translateM(m, 0, t.x, t.y, t.z)
            return Mat4(m)
        }

        fun trs(location: Vec3, rotationDeg: Vec3, scale: Vec3): Mat4 {
            val m = FloatArray(16)
            Matrix.setIdentityM(m, 0)
            Matrix.translateM(m, 0, location.x, location.y, location.z)
            Matrix.rotateM(m, 0, rotationDeg.z, 0f, 0f, 1f)
            Matrix.rotateM(m, 0, rotationDeg.y, 0f, 1f, 0f)
            Matrix.rotateM(m, 0, rotationDeg.x, 1f, 0f, 0f)
            Matrix.scaleM(m, 0, scale.x, scale.y, scale.z)
            return Mat4(m)
        }

        fun perspective(fovDeg: Float, aspect: Float, near: Float, far: Float): Mat4 {
            val m = FloatArray(16)
            Matrix.perspectiveM(m, 0, fovDeg, aspect, near, far)
            return Mat4(m)
        }

        fun lookAt(eye: Vec3, target: Vec3, up: Vec3): Mat4 {
            val m = FloatArray(16)
            Matrix.setLookAtM(m, 0, eye.x, eye.y, eye.z, target.x, target.y, target.z, up.x, up.y, up.z)
            return Mat4(m)
        }

        fun fromAxisAngle(axis: Vec3, angleDeg: Float): Mat4 {
            val m = FloatArray(16)
            Matrix.setIdentityM(m, 0)
            val norm = axis.normalized()
            Matrix.rotateM(m, 0, angleDeg, norm.x, norm.y, norm.z)
            return Mat4(m)
        }
    }
}

data class Ray(val origin: Vec3, val direction: Vec3) {

    fun intersectTriangle(v0: Vec3, v1: Vec3, v2: Vec3): Float? {
        val eps = 1e-6f
        val edge1 = v1 - v0
        val edge2 = v2 - v0
        val h = direction.cross(edge2)
        val a = edge1.dot(h)
        if (a > -eps && a < eps) return null
        val f = 1f / a
        val s = origin - v0
        val u = f * s.dot(h)
        if (u < 0f || u > 1f) return null
        val q = s.cross(edge1)
        val v = f * direction.dot(q)
        if (v < 0f || u + v > 1f) return null
        val t = f * edge2.dot(q)
        return if (t > eps) t else null
    }

    fun intersectSphere(center: Vec3, radius: Float): Float? {
        val oc = origin - center
        val b = oc.dot(direction)
        val c = oc.dot(oc) - radius * radius
        val disc = b * b - c
        if (disc < 0f) return null
        val sqrtD = sqrt(disc)
        val t1 = -b - sqrtD
        if (t1 > 0f) return t1
        val t2 = -b + sqrtD
        return if (t2 > 0f) t2 else null
    }

    fun intersectPlane(planePoint: Vec3, planeNormal: Vec3): Vec3? {
        val denom = planeNormal.dot(direction)
        if (abs(denom) < 1e-5f) return null
        val t = (planePoint - origin).dot(planeNormal) / denom
        if (t < 0f) return null
        return origin + direction * t
    }

    fun distanceToSegment(a: Vec3, b: Vec3): Pair<Float, Float> {
        val u = direction.normalized()
        val v = b - a
        val w = origin - a
        val aDot = u.dot(u)
        val bDot = u.dot(v)
        val cDot = v.dot(v)
        val dDot = u.dot(w)
        val eDot = v.dot(w)
        val denom = aDot * cDot - bDot * bDot
        var sc: Float
        var tc: Float
        if (denom < 1e-6f) {
            sc = 0f
            tc = if (bDot > cDot) dDot / bDot else eDot / cDot
        } else {
            sc = (bDot * eDot - cDot * dDot) / denom
            tc = (aDot * eDot - bDot * dDot) / denom
        }
        tc = tc.coerceIn(0f, 1f)
        val pRay = origin + u * sc.coerceAtLeast(0f)
        val pSeg = a + v * tc
        return pRay.distanceTo(pSeg) to sc
    }
}

fun screenPointToRay(
    screenX: Float,
    screenY: Float,
    viewportWidth: Float,
    viewportHeight: Float,
    viewMatrix: Mat4,
    projMatrix: Mat4
): Ray {
    val ndcX = (2f * screenX) / viewportWidth - 1f
    val ndcY = 1f - (2f * screenY) / viewportHeight
    val invVP = (projMatrix * viewMatrix).inverse()
    val nearPt = unprojectNdc(ndcX, ndcY, -1f, invVP)
    val farPt = unprojectNdc(ndcX, ndcY, 1f, invVP)
    return Ray(nearPt, (farPt - nearPt).normalized())
}

private fun unprojectNdc(x: Float, y: Float, z: Float, invVP: Mat4): Vec3 {
    val d = invVP.data
    val rx = d[0] * x + d[4] * y + d[8] * z + d[12]
    val ry = d[1] * x + d[5] * y + d[9] * z + d[13]
    val rz = d[2] * x + d[6] * y + d[10] * z + d[14]
    val rw = d[3] * x + d[7] * y + d[11] * z + d[15]
    return if (abs(rw) > 1e-6f) Vec3(rx / rw, ry / rw, rz / rw) else Vec3(rx, ry, rz)
}
