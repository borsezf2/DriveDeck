package com.harsh.drivedeck

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sqrt

/** Detection thresholds, shared by live detection and by re-scoring old data when sensitivity changes. */
object Thresholds {
    fun vehicle(s: Settings) = when (s.vehicle) { 1 -> 1.0f; 2 -> 1.15f; 3 -> 1.4f; else -> 0.95f }
    /** 0.6 (most sensitive) .. 1.6 (least), 1.0 at the default 55. */
    fun sensitivityScale(s: Settings) = (0.75f - 0.5f * (s.sensitivity / 100f)) / (0.75f - 0.5f * 0.55f)
    fun jerk(s: Settings, speedKmh: Float): Float {
        val base = 0.75f - 0.5f * (s.sensitivity / 100f)
        val tune = if (s.autoTuned > 0) s.autoTuned else 1f
        val speedScale = 0.7f + 0.3f * (speedKmh / 40f).coerceIn(0.5f, 2f)
        return base * tune * speedScale * vehicle(s)
    }
    fun rough(s: Settings, speedKmh: Float) = 0.10f * vehicle(s) * sensitivityScale(s) * (0.8f + 0.2f * (speedKmh / 40f).coerceIn(0.5f, 2f))
    /** A "big" jerk worth asking about: clearly above the line. */
    fun big(s: Settings, speedKmh: Float) = jerk(s, speedKmh) * 1.6f
}

/** A finished jerk, before it is stored. Window arrays cover 3 s before to 3 s after. */
class Jerk(
    val t: Long, val speedKmh: Float, val slowed: Float, val peakUp: Float, val peakDown: Float, val duration: Float,
    val peaks: Int, val firstUp: Boolean, val ignoredReason: String?, val window: EventWindow,
    val rough: Boolean = false, val lengthM: Float = 0f
)

class EventWindow(val rate: Int, val vertical: FloatArray, val forward: FloatArray, val pitch: FloatArray, val speed: FloatArray, val markStart: Int, val markEnd: Int) {
    fun save(f: File) {
        f.parentFile?.mkdirs()
        DataOutputStream(f.outputStream().buffered()).use { o ->
            o.writeInt(rate); o.writeInt(vertical.size); o.writeInt(markStart); o.writeInt(markEnd)
            for (arr in listOf(vertical, forward, pitch, speed)) for (v in arr) o.writeFloat(v)
        }
    }
    companion object {
        fun load(f: File): EventWindow? = try {
            DataInputStream(f.inputStream().buffered()).use { i ->
                val rate = i.readInt(); val n = i.readInt(); val ms = i.readInt(); val me = i.readInt()
                val a = Array(4) { FloatArray(n) { i.readFloat() } }
                EventWindow(rate, a[0], a[1], a[2], a[3], ms, me)
            }
        } catch (e: Exception) { null }
        fun file(eventId: Long) = File(App.instance.filesDir, "windows/$eventId.bin")
    }
}

/**
 * Finds jerks in the car-frame vertical acceleration.
 * Threshold-based (like Z-THRESH / Z-DIFF) with a moving baseline, speed scaling,
 * a separate rough-road tracker (rolling RMS), and simple noise rejection.
 */
class Detector(private val s: Settings, val rate: Int, private val onJerk: (Jerk) -> Unit) {
    private val n = rate * 6
    private val vBuf = FloatArray(n); private val fBuf = FloatArray(n); private val pBuf = FloatArray(n); private val sBuf = FloatArray(n)
    private var head = 0; private var filled = 0
    private var baseline = 0f
    private var sample = 0L

    // active jerk
    private var active = false
    private var startSample = 0L; private var lastAbove = 0L
    private var peakUp = 0f; private var peakDown = 0f; private var firstSign = 0; private var peaks = 0; private var lastBurst = 0L
    private var peakPitch = 0f
    private var finalizeAt = -1L; private var pending: (() -> Unit)? = null

    // rough tracker
    private val rmsWin = FloatArray(rate * 2); private var rmsI = 0; private var rmsSum = 0f
    private var roughSince = -1L; private var roughQuietSince = -1L; private var roughMeters = 0.0; private var roughStartSample = 0L

    val rms get() = sqrt(rmsSum / rmsWin.size).toFloat()

    private fun vehicleFactor() = Thresholds.vehicle(s)
    fun threshold(speedKmh: Float): Float = Thresholds.jerk(s, speedKmh)

    /** One car-frame sample. */
    fun add(v: Float, fwd: Float, pitch: Float, speedKmh: Float, speedMs: Double) {
        baseline += (v - baseline) / rate.toFloat()          // ~1 s moving baseline
        val d = v - baseline
        vBuf[head] = d; fBuf[head] = fwd; pBuf[head] = pitch; sBuf[head] = speedKmh
        head = (head + 1) % n; if (filled < n) filled++
        sample++

        // rolling RMS for rough roads
        rmsSum -= rmsWin[rmsI] * rmsWin[rmsI]; rmsWin[rmsI] = d; rmsSum += d * d; rmsI = (rmsI + 1) % rmsWin.size
        if (rmsSum < 0) rmsSum = 0f
        if (sample % (rate / 20).coerceAtLeast(1) == 0L) Live.pushTrace(d)

        if (sample == finalizeAt) { pending?.invoke(); pending = null; finalizeAt = -1 }
        if (!s.autoDetect || filled < n) return

        val moving = speedKmh >= s.minSpeed
        val thr = threshold(speedKmh)
        val ad = abs(d)

        if (!active && ad > thr && moving && finalizeAt < 0) {
            active = true; startSample = sample; lastAbove = sample; lastBurst = sample
            peakUp = 0f; peakDown = 0f; firstSign = if (d > 0) 1 else -1; peaks = 1; peakPitch = 0f
        }
        if (active) {
            if (d > peakUp) peakUp = d
            if (d < peakDown) peakDown = d
            if (abs(pitch) > peakPitch) peakPitch = abs(pitch)
            if (ad > thr * 0.6f) {
                if (sample - lastAbove > rate * 0.12) peaks++
                lastAbove = sample
            }
            val quiet = sample - lastAbove > rate / 2
            val tooLong = sample - startSample > rate * 2
            if (quiet || tooLong) {
                active = false
                if (!tooLong) scheduleFinalize(speedKmh)
            }
        }

        // rough road: sustained high RMS for 3 s
        val rr = rms
        val roughThr = Thresholds.rough(s, speedKmh)
        if (moving && rr > roughThr) {
            if (roughSince < 0) { roughSince = sample; roughMeters = 0.0; roughStartSample = sample }
            roughQuietSince = -1
        } else if (roughSince >= 0) {
            if (roughQuietSince < 0) roughQuietSince = sample
            if (sample - roughQuietSince > rate * 2) {
                val dur = (roughQuietSince - roughSince) / rate.toFloat()
                if (dur >= 3f && finalizeAt < 0) finishRough(dur, speedKmh)
                roughSince = -1
            }
        }
        if (roughSince >= 0) roughMeters += speedMs / rate
    }

    private fun scheduleFinalize(speedKmh: Float) {
        val st = startSample; val en = lastAbove
        val up = peakUp; val dn = peakDown; val fs = firstSign; val pk = peaks; val pp = peakPitch
        finalizeAt = sample + rate * 3 - (sample - en)
        pending = {
            val w = window(st, en)
            val dur = (en - st) / rate.toFloat()
            val before = w.speed.getOrElse(0) { speedKmh }
            val at = w.speed.getOrElse(w.markStart) { speedKmh }
            var reason: String? = null
            if (s.ignoreNoise) {
                val now = System.currentTimeMillis()
                if (now - Live.lastTouch < 2500) reason = "screen touched"
                else if (pp < 1.5f && max(up, -dn) > 0.8f) reason = "holder knock (no car pitch)"
            }
            onJerk(Jerk(System.currentTimeMillis() - 3000, at, (before - at).coerceAtLeast(0f), up, dn, dur, pk, fs > 0, reason, w))
        }
    }

    private fun finishRough(dur: Float, speedKmh: Float) {
        val st = roughStartSample; val en = roughQuietSince
        val w = window(st, en)
        var up = 0f; var dn = 0f
        for (i in w.markStart until w.markEnd.coerceAtMost(w.vertical.size)) { up = max(up, w.vertical[i]); dn = minOf(dn, w.vertical[i]) }
        onJerk(Jerk(System.currentTimeMillis() - (dur * 500).toLong(), speedKmh, 0f, up, dn, dur, 6, true, null, w, rough = true, lengthM = roughMeters.toFloat()))
    }

    /** Copy the ring buffer (last 6 s) into a window, marking the event span. */
    private fun window(stSample: Long, enSample: Long): EventWindow {
        val out = Array(4) { FloatArray(n) }
        for (k in 0 until n) {
            val idx = (head + k) % n
            out[0][k] = vBuf[idx]; out[1][k] = fBuf[idx]; out[2][k] = pBuf[idx]; out[3][k] = sBuf[idx]
        }
        val oldest = sample - n
        val ms = (stSample - oldest).toInt().coerceIn(0, n - 1); val me = (enSample - oldest).toInt().coerceIn(ms, n - 1)
        return EventWindow(rate, out[0], out[1], out[2], out[3], ms, me)
    }

    companion object {
        /** Turns jerk features into probabilities for bump / pothole / rough. */
        fun classify(j: Jerk): FloatArray {
            if (j.rough) return floatArrayOf(0.08f, 0.07f, 0.85f)
            val tot = (j.peakUp - j.peakDown).coerceAtLeast(1e-3f)
            val r = j.peakUp / tot
            val sb = 1.2f * (if (j.firstUp) 1 else -1) + 2f * (r - 0.5f) + (if (j.slowed >= 5) 1f else 0f) +
                    (if (j.duration > 0.25f) 0.4f else -0.2f) + (if (j.speedKmh < 30) 0.3f else 0f)
            val sh = 1.2f * (if (j.firstUp) -1 else 1) - 2f * (r - 0.5f) + (if (j.slowed < 3) 0.4f else 0f) +
                    (if (j.duration < 0.3f) 0.3f else 0f) + (if (j.speedKmh >= 30) 0.3f else 0f)
            val sr = (if (j.peaks >= 4) 1f else -0.6f) + (if (j.duration > 1f) 0.8f else -0.6f)
            val e = floatArrayOf(exp(sb), exp(sh), exp(sr)); val z = e.sum()
            return floatArrayOf(e[0] / z, e[1] / z, e[2] / z)
        }

        fun severity(j: Jerk): Int {
            val m = max(j.peakUp, -j.peakDown) / (0.7f + 0.3f * (j.speedKmh / 40f).coerceIn(0.5f, 2f))
            return when { m < 0.55f -> 0; m < 1.0f -> 1; else -> 2 }
        }
    }
}

/**
 * Learns from your reviews:
 *  - a confusion table (what the app guessed vs what you said) reweights future guesses,
 *  - confirmed vs rejected peak sizes auto-tune the detection threshold.
 */
class Learner(private val s: Settings) {
    private val types = listOf(HazardType.BUMP, HazardType.HOLE, HazardType.ROUGH)

    private fun key(a: String, b: String) = "conf_${a}_$b"
    fun count(a: String, b: String) = s.sp.getInt(key(a, b), if (a == b) 3 else 0)

    fun adjust(p: FloatArray): FloatArray {
        val out = FloatArray(3)
        for ((bi, b) in types.withIndex()) {
            var v = 0f
            for ((ai, a) in types.withIndex()) {
                val row = types.sumOf { count(a, it) + 0.0 }.toFloat() + 0.5f
                v += p[ai] * (count(a, b) + 0.15f) / row
            }
            out[bi] = v
        }
        val z = out.sum().coerceAtLeast(1e-6f)
        return FloatArray(3) { out[it] / z }
    }

    /** Record a review. userType null = "not a hazard". */
    fun record(e: Event, userType: String?) {
        if (e.source != "auto") return
        if (userType != null && userType in types && e.autoType in types) {
            s.put(key(e.autoType, userType), count(e.autoType, userType) + 1)
        }
        val mag = max(e.peakUp, -e.peakDown)
        val listKey = if (userType == null) "tune_false" else "tune_true"
        val list = (s.sp.getString(listKey, "") ?: "").split(",").mapNotNull { it.toFloatOrNull() }.takeLast(60) + mag
        s.put(listKey, list.joinToString(","))
        retune()
    }

    private fun retune() {
        val t = (s.sp.getString("tune_true", "") ?: "").split(",").mapNotNull { it.toFloatOrNull() }.sorted()
        val f = (s.sp.getString("tune_false", "") ?: "").split(",").mapNotNull { it.toFloatOrNull() }.sorted()
        if (t.size < 5 || f.size < 3) return
        val p20 = t[(t.size * 0.2).toInt()]
        val fMed = f[f.size / 2]
        val target = ((p20 + fMed) / 2f)
        val base = 0.75f - 0.5f * (s.sensitivity / 100f)
        s.autoTuned = (target / base).coerceIn(0.6f, 1.6f)
    }

    /** Accuracy per type from reviews: confirmed-as-same / all reviewed of that guessed type. */
    fun accuracy(type: String): Pair<Float, Int> {
        val same = count(type, type) - 3
        val total = types.sumOf { count(type, it) } - 3
        val rejected = App.db.count("SELECT COUNT(*) FROM events WHERE source='auto' AND autoType=? AND status='rejected'", arrayOf(type))
        val all = total + rejected
        return if (all <= 0) 0f to 0 else (same.toFloat() / all) to all
    }
}
