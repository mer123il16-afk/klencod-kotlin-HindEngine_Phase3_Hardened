package com.hindstudio.hindengine.importer

import kotlin.math.*

typealias M3 = Array<DoubleArray>

/** 3x3 rotation helpers matching the engine's convention: R = Ry * Rx * Rz (degrees), right-handed, -Z forward. */
object RotMath {
    fun ident(): M3 = arrayOf(doubleArrayOf(1.0, 0.0, 0.0), doubleArrayOf(0.0, 1.0, 0.0), doubleArrayOf(0.0, 0.0, 1.0))
    fun mul(a: M3, b: M3): M3 = Array(3) { r -> DoubleArray(3) { c -> a[r][0] * b[0][c] + a[r][1] * b[1][c] + a[r][2] * b[2][c] } }
    fun rx(deg: Double): M3 { val c = cos(Math.toRadians(deg)); val s = sin(Math.toRadians(deg)); return arrayOf(doubleArrayOf(1.0, 0.0, 0.0), doubleArrayOf(0.0, c, -s), doubleArrayOf(0.0, s, c)) }
    fun ry(deg: Double): M3 { val c = cos(Math.toRadians(deg)); val s = sin(Math.toRadians(deg)); return arrayOf(doubleArrayOf(c, 0.0, s), doubleArrayOf(0.0, 1.0, 0.0), doubleArrayOf(-s, 0.0, c)) }
    fun rz(deg: Double): M3 { val c = cos(Math.toRadians(deg)); val s = sin(Math.toRadians(deg)); return arrayOf(doubleArrayOf(c, -s, 0.0), doubleArrayOf(s, c, 0.0), doubleArrayOf(0.0, 0.0, 1.0)) }
    fun fromEuler(x: Double, y: Double, z: Double): M3 = mul(ry(y), mul(rx(x), rz(z)))

    fun toEuler(r: M3): DoubleArray {
        val ex = asin((-r[1][2]).coerceIn(-1.0, 1.0))
        val cx = cos(ex)
        val ey: Double; val ez: Double
        if (cx > 1e-4) { ez = atan2(r[1][0], r[1][1]); ey = atan2(r[0][2], r[2][2]) } else { ez = 0.0; ey = atan2(-r[2][0], r[0][0]) }
        return doubleArrayOf(Math.toDegrees(ex), Math.toDegrees(ey), Math.toDegrees(ez))
    }

    fun fromQuat(x: Double, y: Double, z: Double, w: Double): M3 {
        val n = sqrt(x * x + y * y + z * z + w * w).let { if (it < 1e-12) 1.0 else it }
        val qx = x / n; val qy = y / n; val qz = z / n; val qw = w / n
        return arrayOf(
            doubleArrayOf(1 - 2 * (qy * qy + qz * qz), 2 * (qx * qy - qz * qw), 2 * (qx * qz + qy * qw)),
            doubleArrayOf(2 * (qx * qy + qz * qw), 1 - 2 * (qx * qx + qz * qz), 2 * (qy * qz - qx * qw)),
            doubleArrayOf(2 * (qx * qz - qy * qw), 2 * (qy * qz + qx * qw), 1 - 2 * (qx * qx + qy * qy)))
    }

    /** Unity is left-handed (+Z forward). Mirroring Z turns it into our right-handed space. */
    fun unityRotation(qx: Double, qy: Double, qz: Double, qw: Double): M3 = fromQuat(-qx, -qy, qz, qw)

    /** Basis rows -> (euler degrees, scale). Columns of the basis are the scaled axes. */
    fun decompose(m: M3): Pair<DoubleArray, DoubleArray> {
        val sx0 = sqrt(m[0][0].pow(2) + m[1][0].pow(2) + m[2][0].pow(2)).coerceAtLeast(1e-9)
        val sy = sqrt(m[0][1].pow(2) + m[1][1].pow(2) + m[2][1].pow(2)).coerceAtLeast(1e-9)
        val sz = sqrt(m[0][2].pow(2) + m[1][2].pow(2) + m[2][2].pow(2)).coerceAtLeast(1e-9)
        val det = m[0][0] * (m[1][1] * m[2][2] - m[1][2] * m[2][1]) - m[0][1] * (m[1][0] * m[2][2] - m[1][2] * m[2][0]) + m[0][2] * (m[1][0] * m[2][1] - m[1][1] * m[2][0])
        val sx = if (det < 0) -sx0 else sx0
        val r = Array(3) { i -> doubleArrayOf(m[i][0] / sx, m[i][1] / sy, m[i][2] / sz) }
        return toEuler(r) to doubleArrayOf(sx, sy, sz)
    }

    /** Extra rotation that makes our lights (which shine along local -Y) shine along the source engine's forward axis (-Z after conversion). */
    val LIGHT_FIX: M3 get() = rx(90.0)
}
