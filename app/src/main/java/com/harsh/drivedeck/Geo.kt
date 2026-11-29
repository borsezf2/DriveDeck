package com.harsh.drivedeck

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

object Geo {
    private const val R = 6371000.0
    private fun rad(d: Double) = d * PI / 180.0
    private fun deg(r: Double) = r * 180.0 / PI

    fun dist(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = rad(lat2 - lat1); val dLon = rad(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) + cos(rad(lat1)) * cos(rad(lat2)) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * R * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    fun bearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val y = sin(rad(lon2 - lon1)) * cos(rad(lat2))
        val x = cos(rad(lat1)) * sin(rad(lat2)) - sin(rad(lat1)) * cos(rad(lat2)) * cos(rad(lon2 - lon1))
        return (deg(atan2(y, x)) + 360) % 360
    }

    /** Smallest absolute difference between two bearings, 0..180 */
    fun angleDiff(a: Double, b: Double): Double {
        val d = abs((a - b + 540) % 360 - 180)
        return d
    }

    fun offset(lat: Double, lon: Double, bearingDeg: Double, meters: Double): Pair<Double, Double> {
        val br = rad(bearingDeg); val dr = meters / R
        val la1 = rad(lat); val lo1 = rad(lon)
        val la2 = asin(sin(la1) * cos(dr) + cos(la1) * sin(dr) * cos(br))
        val lo2 = lo1 + atan2(sin(br) * sin(dr) * cos(la1), cos(dr) - sin(la1) * sin(la2))
        return deg(la2) to deg(lo2)
    }

    /** Local east/north metres of (lat,lon) relative to an origin. */
    fun local(lat0: Double, lon0: Double, lat: Double, lon: Double): Pair<Double, Double> {
        val x = rad(lon - lon0) * R * cos(rad(lat0))
        val y = rad(lat - lat0) * R
        return x to y
    }

    /** Degrees of latitude/longitude spanned by `m` metres around `lat` (for bounding boxes). */
    fun latSpan(m: Double) = m / 111320.0
    fun lonSpan(lat: Double, m: Double) = m / (111320.0 * cos(rad(lat)).coerceAtLeast(0.01))

    fun fmtCoord(lat: Double, lon: Double) = String.format(java.util.Locale.US, "%.5f, %.5f", lat, lon)
}

/** Tiny vector helpers for 3-element float arrays. */
object V3 {
    fun dot(a: FloatArray, b: FloatArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
    fun norm(a: FloatArray) = sqrt(dot(a, a))
    fun unit(a: FloatArray): FloatArray { val n = norm(a).coerceAtLeast(1e-6f); return floatArrayOf(a[0] / n, a[1] / n, a[2] / n) }
    fun cross(a: FloatArray, b: FloatArray) = floatArrayOf(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])
    fun sub(a: FloatArray, b: FloatArray) = floatArrayOf(a[0] - b[0], a[1] - b[1], a[2] - b[2])
    fun scale(a: FloatArray, s: Float) = floatArrayOf(a[0] * s, a[1] * s, a[2] * s)
    /** Component of v perpendicular to unit vector u */
    fun reject(v: FloatArray, u: FloatArray) = sub(v, scale(u, dot(v, u)))
}
