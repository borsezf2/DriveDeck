package com.harsh.drivedeck

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sqrt

/**
 * Works out how the tablet sits in the car:
 *  - "up" (gravity direction) is learnt whenever the car is parked and still,
 *  - "forward" is learnt from braking / accelerating in a straight line (GPS speed change gives the sign).
 * Then converts raw accelerometer/gyro readings into the car's frame.
 */
class Calibrator(private val s: Settings) {
    var up: FloatArray? = s.upVec
    var fwd: FloatArray? = s.fwdVec
    private var fwdSum = (s.fwdVec ?: floatArrayOf(0f, 0f, 0f)).let { V3.scale(it, s.fwdSamples.toFloat()) }
    private var fwdN = s.fwdSamples

    // stillness detection
    private val win = FloatArray(200); private var wi = 0; private var wn = 0
    private val gsum = floatArrayOf(0f, 0f, 0f); private var gcount = 0
    private var gyroMag = 0f
    private var lowAcc = floatArrayOf(0f, 0f, 0f)
    private var lastSave = 0L

    val calibratedUp get() = up != null
    val calibratedFwd get() = fwd != null && fwdN >= 20
    val fwdProgress get() = (fwdN / 20f).coerceIn(0f, 1f)

    fun reset() {
        up = null; fwd = null; fwdN = 0; fwdSum = floatArrayOf(0f, 0f, 0f)
        s.upVec = null; s.fwdVec = null; s.fwdSamples = 0
    }

    fun onGyro(g: FloatArray) { gyroMag = 0.9f * gyroMag + 0.1f * V3.norm(g) }

    /** Feed every accelerometer sample (m/s², device frame). */
    fun onAccel(a: FloatArray, speedKmh: Float, now: Long) {
        for (k in 0..2) lowAcc[k] = 0.95f * lowAcc[k] + 0.05f * a[k]
        val mag = V3.norm(a)
        win[wi] = mag; wi = (wi + 1) % win.size; if (wn < win.size) wn++
        if (wn == win.size && speedKmh < 1.5f && gyroMag < 0.04f) {
            var m = 0f; for (v in win) m += v; m /= win.size
            var varr = 0f; for (v in win) varr += (v - m) * (v - m); varr /= win.size
            val std = sqrt(varr)
            Live.wobble = std / 9.81f
            if (std < 0.06f) {
                for (k in 0..2) gsum[k] += a[k]; gcount++
                if (gcount >= 150) {
                    val g = V3.unit(gsum)
                    up = up?.let { V3.unit(floatArrayOf(0.7f * it[0] + 0.3f * g[0], 0.7f * it[1] + 0.3f * g[1], 0.7f * it[2] + 0.3f * g[2])) } ?: g
                    Live.gravityG = (V3.norm(gsum) / gcount) / 9.81f
                    gsum[0] = 0f; gsum[1] = 0f; gsum[2] = 0f; gcount = 0
                    if (now - lastSave > 30_000) { s.upVec = up; lastSave = now }
                }
            }
        } else { gsum[0] = 0f; gsum[1] = 0f; gsum[2] = 0f; gcount = 0 }
        updateReadouts()
    }

    /** Called about once a second with the GPS speed change (m/s²) while driving straight. */
    fun onLongitudinal(dvdt: Float, straight: Boolean) {
        val u = up ?: return
        if (!straight || abs(dvdt) < 0.8f || gyroMag > 0.12f) return
        val h = V3.reject(lowAcc, u)
        val n = V3.norm(h); if (n < 0.4f) return
        // Accelerometer reads the reaction: when braking (dvdt<0) the measured horizontal vector points forward.
        val dir = V3.scale(V3.unit(h), if (dvdt < 0) 1f else -1f)
        fwdSum = floatArrayOf(fwdSum[0] + dir[0], fwdSum[1] + dir[1], fwdSum[2] + dir[2])
        fwdN++
        fwd = V3.unit(V3.reject(fwdSum, u))
        if (fwdN % 5 == 0) { s.fwdVec = fwd; s.fwdSamples = fwdN }
    }

    private fun updateReadouts() {
        val u = up ?: return
        Live.upOk = true
        // tilt: angle between screen-up (device +Y) and true up
        Live.tiltDeg = Math.toDegrees(acos(u[1].toDouble().coerceIn(-1.0, 1.0))).toFloat()
        val f = fwd
        Live.fwdProgress = fwdProgress
        if (f != null) {
            // device -Z (out of the back of the screen) projected horizontal vs forward
            val back = V3.unit(V3.reject(floatArrayOf(0f, 0f, -1f), u))
            Live.turnDeg = Math.toDegrees(acos(V3.dot(back, f).toDouble().coerceIn(-1.0, 1.0))).toFloat()
        }
    }

    /** Vertical dynamic acceleration in g (0 when still). Falls back to device magnitude if not calibrated. */
    fun vertical(a: FloatArray): Float {
        val u = up ?: return (V3.norm(a) - 9.81f) / 9.81f
        return V3.dot(a, u) / 9.81f - 1f
    }

    fun forward(a: FloatArray): Float { val f = fwd ?: return 0f; return V3.dot(a, f) / 9.81f }

    /** Pitch rate in deg/s around the car's lateral axis. */
    fun pitch(g: FloatArray): Float {
        val u = up ?: return Math.toDegrees(V3.norm(g).toDouble()).toFloat()
        val f = fwd ?: return Math.toDegrees(V3.norm(V3.reject(g, u)).toDouble()).toFloat()
        val lat = V3.cross(u, f)
        return Math.toDegrees(V3.dot(g, lat).toDouble()).toFloat()
    }
}
