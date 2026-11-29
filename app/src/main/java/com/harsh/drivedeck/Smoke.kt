package com.harsh.drivedeck

import android.app.Activity
import android.content.Intent
import android.content.pm.ApplicationInfo
import kotlin.math.sin

/**
 * Test hooks for the automated emulator check. Only active in debuggable builds and only
 * when started with the "smoke" extra, so normal use never touches this.
 */
object Smoke {
    fun handle(a: Activity, i: Intent?) {
        if (i == null || !i.hasExtra("smoke")) return
        if (a.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return
        App.settings.setupDone = true
        if (i.getBooleanExtra("seed", false)) seed()
        Live.lat = 22.7533; Live.lon = 75.8937; Live.hasFix = true; Live.speedKmh = 42f; Live.heading = 40f
        val open = i.getStringExtra("open") ?: return
        var id = i.getLongExtra("id", 0)
        if (id == 0L && (open == "EventDetailActivity")) id = App.db.events("source='auto'").firstOrNull()?.id ?: 0
        if (id == 0L && (open == "ClusterDetailActivity")) id = App.db.clusters().maxByOrNull { it.hits }?.id ?: 0
        a.startActivity(Intent().setClassName(a, "com.harsh.drivedeck.$open").putExtra("id", id))
    }

    /** A fake drive near Vijay Nagar with jerks, repeat passes and clusters. */
    fun seed() {
        val db = App.db
        if (db.count("SELECT COUNT(*) FROM drives") > 0) return
        val start = System.currentTimeMillis() - 3_600_000
        val drive = db.newDrive(start)
        var lat = 22.7480; var lon = 75.8880
        for (k in 0 until 600) {
            lat += 0.000045; lon += 0.000040
            db.addTrack(drive, TrackPt(start + k * 1000L, lat, lon, 35f + 10 * sin(k / 30.0).toFloat(), 40f, (0.04 + 0.1 * (if (k in 200..260) 1 else 0) + 0.02 * sin(k / 7.0)).toFloat(), 0.3f))
        }
        db.updateDrive(drive, start + 600_000, 3200.0, 9, 3, 2, null, 0)
        db.renameDrive(drive, "Home → Office")
        val spots = listOf(Triple(22.7533, 75.8937, HazardType.BUMP), Triple(22.7560, 75.8965, HazardType.HOLE), Triple(22.7590, 75.8992, HazardType.ROUGH), Triple(22.7610, 75.9010, HazardType.BUMP))
        for ((n, sp) in spots.withIndex()) {
            repeat(if (n == 0) 6 else 2) { r ->
                val e = Event(driveId = drive, t = start + (n * 60 + r) * 10_000L, lat = sp.first + r * 0.00002, lon = sp.second - r * 0.00002, acc = 6f, speed = 32f, bearing = 40f,
                    type = sp.third, autoType = sp.third, pBump = if (sp.third == HazardType.BUMP) 0.82f else 0.1f, pHole = if (sp.third == HazardType.HOLE) 0.7f else 0.1f,
                    pRough = if (sp.third == HazardType.ROUGH) 0.8f else 0.08f, severity = 1, peakUp = 1.4f, peakDown = -0.6f, duration = 0.38f, peaks = 2, slowed = 9f, lengthM = if (sp.third == HazardType.ROUGH) 140f else 0f)
                db.insertEvent(e)
                val v = FloatArray(600) { (if (it in 290..330) 1.3 * sin((it - 290) / 4.0) else 0.03 * sin(it / 3.0)).toFloat() }
                EventWindow(100, v, FloatArray(600) { 0.05f }, FloatArray(600) { v[it] * 20 }, FloatArray(600) { 32f }, 290, 330).save(EventWindow.file(e.id))
                Clusterer.add(e, drive)
            }
        }
        db.clusters().firstOrNull { it.type == HazardType.HOLE }?.let { Clusterer.voiceLabel(it, HazardType.HOLE) }
    }
}
