package com.harsh.drivedeck

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.tts.TextToSpeech
import java.io.DataOutputStream
import java.io.File
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Always-on foreground service (type: location). Keeps recording and alerting while Maps or anything else is on screen.
 */
class RecordingService : Service(), SensorEventListener, LocationListener, ObdManager.Listener {

    private val s get() = App.settings
    private val db get() = App.db
    private lateinit var sm: SensorManager
    private var lm: LocationManager? = null
    private lateinit var sensorThread: HandlerThread
    private lateinit var sensorHandler: Handler
    private val main = Handler(Looper.getMainLooper())
    private lateinit var cal: Calibrator
    private var detector: Detector? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var tone: ToneGenerator? = null
    private var player: AlertFx.Player? = null
    private val reminded = HashSet<Long>()
    private val groupSize = HashMap<Long, Int>()
    private var overlay: Overlay? = null
    private var obd: ObdManager? = null
    private var voice: VoiceAgent? = null
    private val headsUp = HashSet<Long>()

    private val gyro = floatArrayOf(0f, 0f, 0f)
    private var sampleRate = 100

    // drive state
    private var movingFixes = 0
    private var stillSince = 0L
    private var charging = false
    private var unpluggedAt = 0L
    private var rawOut: DataOutputStream? = null
    private var rawFile: File? = null
    private var rawBytes = 0L
    private val rawLock = Any()
    private var driveAlerts = 0
    private var driveNew = 0

    // location history for placing events at the right spot
    private class Fix(val t: Long, val loc: Location)
    private val fixes = ArrayDeque<Fix>()
    private var lastTrackAt = 0L
    private var peakSinceTrack = 0f
    private var lastSpeedMs = 0f
    private var lastSpeedAt = 0L
    private var lastBearing = 0f

    // alert engine
    private var nearby: List<Cluster> = emptyList()
    private var nearbyAt = 0L
    private var nearbyLat = 0.0; private var nearbyLon = 0.0
    private val alerted = HashSet<Long>()
    private val approach = HashMap<Long, Pair<Double, Long>>()   // cluster -> (min distance, time of min)

    private val powerRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_POWER_CONNECTED -> { charging = true; unpluggedAt = 0; if (s.wakeOnCharge) wakeAndOpen() }
                Intent.ACTION_POWER_DISCONNECTED -> { charging = false; unpluggedAt = System.currentTimeMillis() }
                Intent.ACTION_BATTERY_CHANGED -> {
                    Live.batteryTemp = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f
                    val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
                    if (plugged != charging) { charging = plugged; if (!plugged) unpluggedAt = System.currentTimeMillis() }
                    val hot = Live.batteryTemp >= s.heatLimit
                    if (hot != Live.heatPaused) { Live.heatPaused = hot; updateNotification(); Live.changed() }
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Live.serviceRunning = true
        cal = Calibrator(s)
        createChannel()
        startAsForeground()
        sm = getSystemService(SENSOR_SERVICE) as SensorManager
        sensorThread = HandlerThread("sensors").also { it.start() }
        sensorHandler = Handler(sensorThread.looper)
        registerSensors()
        startLocation()
        val f = IntentFilter().apply { addAction(Intent.ACTION_POWER_CONNECTED); addAction(Intent.ACTION_POWER_DISCONNECTED); addAction(Intent.ACTION_BATTERY_CHANGED) }
        registerReceiver(powerRx, f)
        tts = TextToSpeech(this) { st -> ttsReady = st == TextToSpeech.SUCCESS; if (ttsReady) tts?.language = Locale("en", "IN") }
        try { tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90) } catch (_: Exception) {}
        overlay = Overlay(this)
        player = AlertFx.Player(this) { if (ttsReady) tts else null }
        voice = VoiceAgent(this) { if (ttsReady) tts else null }.also { it.micAllowed = { Live.micReady } }
        restartObd()
        refreshToday()
        main.postDelayed(tick, 1000)
        Thread { cleanupRaw() }.start()
        instance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE -> { Live.paused = !Live.paused; updateNotification(); Live.changed() }
            ACTION_END -> endDrive()
            ACTION_OBD -> restartObd()
            ACTION_SENSORS -> { unregisterSensors(); registerSensors() }
            ACTION_CODES -> obd?.codesRequested = true
            ACTION_RECAL -> { cal.reset(); Live.upOk = false; Live.fwdProgress = 0f }
            ACTION_MIC -> startAsForeground()
        }
        startLocation()
        return START_STICKY
    }

    override fun onDestroy() {
        instance = null
        Live.serviceRunning = false
        endDrive()
        unregisterSensors()
        try { lm?.removeUpdates(this) } catch (_: Exception) {}
        try { unregisterReceiver(powerRx) } catch (_: Exception) {}
        obd?.stop()
        voice?.destroy()
        player?.close()
        tts?.shutdown()
        overlay?.hideAll()
        main.removeCallbacks(tick)
        sensorThread.quitSafely()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- notification

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Road recording", NotificationManager.IMPORTANCE_LOW))
        }
    }

    private fun pi(action: String) = PendingIntent.getService(this, action.hashCode(),
        Intent(this, RecordingService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val tag = PendingIntent.getActivity(this, 2, Intent(this, QuickTagActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        val title = when {
            Live.heatPaused -> "Paused · tablet too hot (${Live.batteryTemp.roundToInt()} °C)"
            Live.paused -> "Recording paused"
            Live.recording -> "Recording drive · ${String.format(Locale.US, "%.1f", Live.driveMeters / 1000)} km"
            else -> "Ready · starts when you drive"
        }
        val text = "${Live.driveJerks} jerks found · ${Live.ahead.size} hazards ahead on this road"
        val b = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, CHANNEL) else @Suppress("DEPRECATION") Notification.Builder(this)
        return b.setSmallIcon(R.drawable.ic_road).setContentTitle(title).setContentText(text).setContentIntent(open).setOngoing(true)
            .addAction(Notification.Action.Builder(null, if (Live.paused) "Resume" else "Pause", pi(ACTION_PAUSE)).build())
            .addAction(Notification.Action.Builder(null, "Tag road", tag).build())
            .addAction(Notification.Action.Builder(null, "End drive", pi(ACTION_END)).build())
            .build()
    }

    /** Location always; microphone too when allowed (needed to hear voice answers while Maps is on screen). */
    private fun startAsForeground() {
        val n = buildNotification()
        val hasLoc = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasMic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val loc = if (hasLoc) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        val mic = if (hasMic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        for (types in listOf(loc or mic, loc)) {
            try {
                startForeground(NOTIF_ID, n, types)
                Live.micReady = hasMic && (types and mic) != 0 || (hasMic && Build.VERSION.SDK_INT < Build.VERSION_CODES.R)
                return
            } catch (_: Exception) { }
        }
        Live.micReady = false
        try { startForeground(NOTIF_ID, n) } catch (_: Exception) {}
    }

    private var lastNotif = 0L
    private fun updateNotification() {
        lastNotif = System.currentTimeMillis()
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification())
    }

    // ---------------------------------------------------------------- sensors

    private fun registerSensors() {
        sampleRate = s.sampleRate.coerceIn(25, 200)
        val us = 1_000_000 / sampleRate
        detector = Detector(s, sampleRate) { j -> main.post { onJerk(j) } }
        sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sm.registerListener(this, it, us, sensorHandler) }
        sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let { sm.registerListener(this, it, us, sensorHandler) }
        Live.sensorRate = sampleRate
    }

    private fun unregisterSensors() { try { sm.unregisterListener(this) } catch (_: Exception) {} }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onSensorChanged(e: SensorEvent) {
        val now = System.currentTimeMillis()
        if (e.sensor.type == Sensor.TYPE_GYROSCOPE) {
            gyro[0] = e.values[0]; gyro[1] = e.values[1]; gyro[2] = e.values[2]
            cal.onGyro(gyro)
            writeRaw(2, now, e.values)
            return
        }
        val a = floatArrayOf(e.values[0], e.values[1], e.values[2])
        val speed = Live.speedKmh
        cal.onAccel(a, speed, now)
        writeRaw(1, now, a)
        if (!s.sensing || Live.paused || Live.heatPaused) return
        val v = cal.vertical(a)
        detector?.add(v, cal.forward(a), cal.pitch(gyro), speed, speed / 3.6)
        val d = detector ?: return
        val r = d.rms
        Live.roughNow = r
        if (abs(v) > peakSinceTrack) peakSinceTrack = abs(v)
    }

    private fun writeRaw(type: Int, now: Long, v: FloatArray) {
        val o = rawOut ?: return
        if (!s.recordRaw || Live.paused || Live.heatPaused) return
        synchronized(rawLock) {
            try {
                o.writeByte(type); o.writeInt((now - Live.driveStart).toInt())
                o.writeFloat(v[0]); o.writeFloat(v[1]); o.writeFloat(v[2]); rawBytes += 17
            } catch (_: Exception) {}
        }
    }

    // ---------------------------------------------------------------- location

    @SuppressLint("MissingPermission")
    private fun startLocation() {
        if (lm != null) return
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        val m = getSystemService(LocationManager::class.java) ?: return
        try {
            if (m.allProviders.contains(LocationManager.GPS_PROVIDER)) m.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, Looper.getMainLooper())
            if (m.allProviders.contains(LocationManager.NETWORK_PROVIDER)) m.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 60_000L, 0f, this, Looper.getMainLooper())
            lm = m
            (m.getLastKnownLocation(LocationManager.GPS_PROVIDER) ?: m.getLastKnownLocation(LocationManager.NETWORK_PROVIDER))?.let {
                Live.lat = it.latitude; Live.lon = it.longitude
                s.put("last_lat", it.latitude.toFloat()); s.put("last_lon", it.longitude.toFloat())
            }
            startAsForeground()
        } catch (_: SecurityException) {}
    }

    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}
    @Deprecated("Deprecated in Android")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}

    override fun onLocationChanged(loc: Location) {
        val now = System.currentTimeMillis()
        if (loc.provider != LocationManager.GPS_PROVIDER) {
            if (!Live.hasFix || now - Live.lastFixAt > 30_000) { Live.lat = loc.latitude; Live.lon = loc.longitude }
            return
        }
        var kmh = if (loc.hasSpeed()) loc.speed * 3.6f * (1 + s.speedCorrection / 100f) else 0f
        if (kmh < 1.5f) kmh = 0f
        val prev = fixes.lastOrNull()?.loc
        Live.hasFix = true; Live.lastFixAt = now
        Live.lat = loc.latitude; Live.lon = loc.longitude; Live.acc = loc.accuracy
        Live.speedKmh = obdSpeed() ?: kmh
        if (kmh > 5 && loc.hasBearing()) Live.heading = loc.bearing
        fixes.addLast(Fix(now, loc)); while (fixes.size > 20) fixes.removeFirst()
        if (now % 60 < 2) { s.put("last_lat", loc.latitude.toFloat()); s.put("last_lon", loc.longitude.toFloat()) }

        // forward-axis calibration from GPS speed changes on straight roads
        val ms = loc.speed
        if (lastSpeedAt > 0 && now - lastSpeedAt in 600..2500) {
            val dvdt = (ms - lastSpeedMs) / ((now - lastSpeedAt) / 1000f)
            val straight = Geo.angleDiff(lastBearing.toDouble(), loc.bearing.toDouble()) < 4
            cal.onLongitudinal(dvdt, straight && kmh > 15)
        }
        lastSpeedMs = ms; lastSpeedAt = now; lastBearing = loc.bearing

        // drive start / stop
        if (kmh > s.minSpeed) { movingFixes++; stillSince = 0 } else { movingFixes = 0; if (stillSince == 0L) stillSince = now }
        if (!Live.recording && movingFixes >= 5) startDrive()
        if (Live.recording) {
            if (prev != null && loc.accuracy < 30 && kmh > 2) {
                val d = prev.distanceTo(loc)
                if (d < 300) Live.driveMeters += d
            }
            val stopLong = stillSince > 0 && now - stillSince > 5 * 60_000
            val unplugged = unpluggedAt > 0 && now - unpluggedAt > 60_000 && stillSince > 0 && now - stillSince > 60_000
            if (stopLong || unplugged) endDrive()
            if (now - lastTrackAt >= 1000 && Live.driveId > 0) {
                lastTrackAt = now
                db.addTrack(Live.driveId, TrackPt(now, loc.latitude, loc.longitude, kmh, Live.heading, Live.roughNow, peakSinceTrack))
                peakSinceTrack = 0f
                synchronized(rawLock) {
                    try {
                        rawOut?.let { o ->
                            o.writeByte(3); o.writeInt((now - Live.driveStart).toInt()); o.writeDouble(loc.latitude); o.writeDouble(loc.longitude)
                            o.writeFloat(kmh); o.writeFloat(Live.heading); o.writeFloat(loc.accuracy); rawBytes += 33
                        }
                    } catch (_: Exception) {}
                }
            }
        }
        runAlerts(now)
        Live.changed()
        if (now - lastNotif > 15_000) updateNotification()
    }

    private fun obdSpeed(): Float? = if (Live.obdConnected) Live.obd?.speedKmh?.toFloat() else null

    /** Position at time t by interpolating recent fixes (events are found ~3 s after they happen). */
    private fun positionAt(t: Long): Triple<Double, Double, Float> {
        val list = fixes.toList()
        if (list.isEmpty()) return Triple(Live.lat, Live.lon, 50f)
        val bf = list.lastOrNull { it.t <= t } ?: list.first()
        val af = list.firstOrNull { it.t > t }
        val before = bf.loc
        if (af == null) {
            // extrapolate from last fix
            val dt = ((t - bf.t) / 1000.0).coerceIn(-5.0, 5.0)
            val (la, lo) = Geo.offset(before.latitude, before.longitude, before.bearing.toDouble(), before.speed * dt)
            return Triple(la, lo, before.accuracy)
        }
        val after = af.loc
        val f = ((t - bf.t).toDouble() / (af.t - bf.t).coerceAtLeast(1)).coerceIn(0.0, 1.0)
        return Triple(before.latitude + (after.latitude - before.latitude) * f, before.longitude + (after.longitude - before.longitude) * f,
            (before.accuracy + after.accuracy) / 2)
    }

    // ---------------------------------------------------------------- drives

    private fun startDrive() {
        val now = System.currentTimeMillis()
        Live.recording = true; Live.driveStart = now; Live.driveMeters = 0.0; Live.driveJerks = 0
        driveAlerts = 0; driveNew = 0
        Live.driveId = db.newDrive(now)
        db.renameDrive(Live.driveId, driveTitle(now))
        if (s.recordRaw) {
            val f = File(filesDir, "raw/drive_${Live.driveId}.bin"); f.parentFile?.mkdirs()
            synchronized(rawLock) {
                rawFile = f; rawBytes = 0
                rawOut = DataOutputStream(f.outputStream().buffered(64 * 1024)).also { it.writeInt(0x44524431); it.writeInt(sampleRate) }
            }
        }
        updateNotification(); Live.changed()
    }

    private fun driveTitle(t: Long): String {
        val c = Calendar.getInstance().apply { timeInMillis = t }
        val h = c.get(Calendar.HOUR_OF_DAY)
        val part = when (h) { in 4..11 -> "Morning"; in 12..16 -> "Afternoon"; in 17..20 -> "Evening"; else -> "Night" }
        return "$part drive"
    }

    private fun endDrive() {
        if (!Live.recording) return
        synchronized(rawLock) { try { rawOut?.close() } catch (_: Exception) {}; rawOut = null }
        db.updateDrive(Live.driveId, System.currentTimeMillis(), Live.driveMeters, Live.driveJerks, driveAlerts, driveNew,
            rawFile?.absolutePath, rawFile?.length() ?: 0)
        if (Live.driveMeters < 50) { db.deleteDrive(Live.driveId); rawFile?.delete() }
        Live.recording = false; Live.driveId = 0
        updateNotification(); Live.changed()
    }

    private fun cleanupRaw() {
        val cutoff = System.currentTimeMillis() - s.keepRawDays * 86_400_000L
        File(filesDir, "raw").listFiles()?.forEach { f ->
            if (f.lastModified() < cutoff) {
                f.delete()
                f.name.removePrefix("drive_").removeSuffix(".bin").toLongOrNull()?.let { db.clearRaw(it) }
            }
        }
    }

    // ---------------------------------------------------------------- jerks

    private fun onJerk(j: Jerk) {
        if (!Live.hasFix || System.currentTimeMillis() - Live.lastFixAt > 10_000) return
        val (lat, lon, acc) = positionAt(j.t)
        val probs = App.learner.adjust(Detector.classify(j))
        val types = listOf(HazardType.BUMP, HazardType.HOLE, HazardType.ROUGH)
        val best = types[probs.indices.maxByOrNull { probs[it] } ?: 0]
        val e = Event(driveId = Live.driveId, t = j.t, lat = lat, lon = lon, acc = acc, speed = j.speedKmh, bearing = Live.heading,
            type = best, autoType = best, pBump = probs[0], pHole = probs[1], pRough = probs[2], severity = Detector.severity(j),
            peakUp = j.peakUp, peakDown = j.peakDown, duration = j.duration, peaks = j.peaks, slowed = j.slowed,
            source = "auto", status = if (j.ignoredReason != null) "ignored" else "pending", reason = j.ignoredReason, lengthM = j.lengthM)
        db.insertEvent(e)
        Thread { j.window.save(EventWindow.file(e.id)) }.start()
        if (j.ignoredReason != null) return
        Live.driveJerks++; Live.todayJerks++
        Live.lastJerkEventId = e.id; Live.lastJerkAt = System.currentTimeMillis()
        val c = Clusterer.add(e, Live.driveId)
        if (c.state == "confirmed" && c.hits == s.confirmHits) driveNew++
        val big = maxOf(j.peakUp, -j.peakDown) >= Thresholds.big(s, j.speedKmh)
        if (s.askAfterJerk && big && !c.mine && !j.rough && (e.type == HazardType.BUMP || e.type == HazardType.HOLE))
            voice?.enqueue(VoiceAgent.Ask(VoiceAgent.Kind.JERK, c.id, e.id, e.type))
        nearbyAt = 0
        refreshToday()
        Live.changed()
    }

    /** Called by Quick tag. Returns the cluster created/updated. */
    fun manualTag(type: String, severity: Int, where: Int, markings: Int = 0): Cluster? {
        val now = System.currentTimeMillis()
        if (where == 0) {
            // attach to the jerk just felt
            val ev = if (now - Live.lastJerkAt < 30_000) db.event(Live.lastJerkEventId) else null
            if (ev != null) {
                ev.source = "manual"; ev.severity = severity; ev.markings = markings
                Clusterer.review(ev, type)
                db.cluster(ev.clusterId)?.let { c -> c.manual++; c.severity = severity; Clusterer.updateState(c); db.updateCluster(c); nearbyAt = 0; return c }
                return null
            }
        }
        var lat = Live.lat; var lon = Live.lon
        if (where == 2) { val p = Geo.offset(lat, lon, Live.heading.toDouble(), 50.0); lat = p.first; lon = p.second }
        if (lat == 0.0 && lon == 0.0) return null
        val e = Event(driveId = Live.driveId, t = now, lat = lat, lon = lon, acc = Live.acc.coerceAtLeast(5f), speed = Live.speedKmh,
            bearing = Live.heading, type = type, autoType = type, severity = severity, source = "manual", status = "confirmed", markings = markings)
        db.insertEvent(e)
        val c = Clusterer.add(e, Live.driveId)
        nearbyAt = 0
        Live.changed()
        return c
    }

    private fun refreshToday() {
        val c = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0) }
        val since = c.timeInMillis.toString()
        Live.todayJerks = db.count("SELECT COUNT(*) FROM events WHERE t>=? AND status!='ignored' AND source='auto'", arrayOf(since))
        Live.pendingReview = db.count("SELECT COUNT(*) FROM events WHERE status='pending'")
    }

    // ---------------------------------------------------------------- alerts + misses

    private fun alertDistance(type: String): Double = AlertFx.distance(type, s, Live.speedKmh)

    private fun runAlerts(now: Long) {
        val lat = Live.lat; val lon = Live.lon
        if (now - nearbyAt > 10_000 || Geo.dist(lat, lon, nearbyLat, nearbyLon) > 300) {
            nearby = db.clustersNear(lat, lon, 2500.0); nearbyAt = now; nearbyLat = lat; nearbyLon = lon
        }
        val heading = Live.heading.toDouble()
        val moving = Live.speedKmh > 5
        val ahead = ArrayList<Ahead>()
        for (c in nearby) {
            val d = Geo.dist(lat, lon, c.lat, c.lon)
            val brg = Geo.bearing(lat, lon, c.lat, c.lon)
            val diff = Geo.angleDiff(heading, brg)
            val along = d * cos(Math.toRadians(diff)); val cross = abs(d * sin(Math.toRadians(diff)))
            val dirOk = c.bothWays || c.manual > 0 && c.hits <= 2 || Geo.angleDiff(heading, c.bearing.toDouble()) < 50
            // miss tracking: closest approach to this cluster
            if (moving && dirOk && Live.recording && !Live.paused && s.autoDetect) {
                val ap = approach[c.id]
                if (d < 40) { if (ap == null || d < ap.first) approach[c.id] = d to now }
                else if (ap != null && d > ap.first + 25) {
                    approach.remove(c.id); alerted.remove(c.id); reminded.remove(c.id); groupSize.remove(c.id)
                    headsUp.remove(c.id)
                    val gotHit = c.lastHit >= ap.second - 15_000
                    val fresh = db.cluster(c.id)
                    val bumpOrHole = c.type == HazardType.BUMP || c.type == HazardType.HOLE
                    if (fresh != null && !gotHit && fresh.lastHit < ap.second - 15_000 && ap.first < 12 + c.acc && c.type in listOf(HazardType.BUMP, HazardType.HOLE, HazardType.ROUGH)) {
                        Clusterer.miss(fresh, Live.driveId, ap.second, lat, lon)
                        nearbyAt = 0
                        if (fresh.mine && fresh.consecMisses >= 3 && s.askGone) voice?.enqueue(VoiceAgent.Ask(VoiceAgent.Kind.GONE, fresh.id, 0, fresh.type))
                    }
                    if (fresh != null && !fresh.mine && bumpOrHole && fresh.severity >= 1 && s.askAfterPass && ap.first < 15 + c.acc && fresh.state != "rejected")
                        voice?.enqueue(VoiceAgent.Ask(VoiceAgent.Kind.PASS, fresh.id, 0, fresh.type))
                }
            }
            if (!moving || along < -10 || along > 1500 || cross > 25 + c.acc || !dirOk) continue
            if (c.state == "fading" || c.state == "removed" || c.state == "rejected") continue
            if (!AlertFx.wanted(c, s)) continue
            if (!AlertFx.trusted(c, s)) {
                // unconfirmed spot coming up: a short heads-up, then (voice helper) a question after we pass it
                if (s.alertHeadsUp && s.alertVoice && (c.type == HazardType.BUMP || c.type == HazardType.HOLE) && along in 20.0..alertDistance(c.type) && c.id !in headsUp && Live.voicePrompt == null && Live.speedKmh >= s.alertMinSpeed) {
                    headsUp += c.id
                    player?.play("Possible ${HazardType.spoken(c.type).lowercase()} ahead", c.severity, s, beep = false)
                }
                continue
            }
            ahead += Ahead(c, along, cross)
        }
        ahead.sortBy { it.along }
        Live.ahead = ahead
        val next = ahead.firstOrNull { it.along > -10 }
        val fast = Live.speedKmh >= s.alertMinSpeed
        if (fast && next != null && next.along <= alertDistance(next.cluster.type) && next.along > 5 && next.cluster.id !in alerted) {
            val group = if (s.combineNear) ahead.filter { it.cluster.type == next.cluster.type && it.cluster.id !in alerted && it.along - next.along in 0.0..60.0 } else listOf(next)
            group.forEach { alerted += it.cluster.id }
            groupSize[next.cluster.id] = group.size.coerceAtLeast(1)
            fireAlert(next, group.size.coerceAtLeast(1))
        }
        // second, shorter reminder close to the hazard
        if (fast && next != null && s.alertReminder > 0 && next.cluster.id in alerted && next.cluster.id !in reminded && next.along in 5.0..35.0 && alertDistance(next.cluster.type) > 60) {
            reminded += next.cluster.id
            if (s.alertReminder == 2 && s.alertVoice) player?.play("Now", next.cluster.severity, s, beep = false) else player?.beep(next.cluster.severity, s)
        }
        val act = ahead.firstOrNull { it.cluster.id in alerted && it.along > -10 && it.along <= alertDistance(it.cluster.type) + 30 }
        Live.alertCount = act?.let { groupSize[it.cluster.id] } ?: 1
        Live.activeAlert = act
        overlay?.update()
    }

    private fun fireAlert(a: Ahead, count: Int) {
        driveAlerts++; Live.todayAlerts++
        val c = a.cluster
        db.cluster(c.id)?.let { fresh -> fresh.alerts++; db.updateCluster(fresh) }
        val phrase = if (s.alertVoice) AlertFx.phrase(c.type, c.severity, c.mine, count, a.along, s) else null
        player?.play(phrase, c.severity, s)
    }

    /** "Not there" from the banner or home: treat as a miss now. "Still there": a manual confirmation. */
    fun feedback(clusterId: Long, stillThere: Boolean) {
        val c = db.cluster(clusterId) ?: return
        if (stillThere) { c.confirms++; c.consecMisses = 0; c.lastHit = System.currentTimeMillis(); Clusterer.updateState(c); db.updateCluster(c) }
        else Clusterer.miss(c, Live.driveId, System.currentTimeMillis(), Live.lat, Live.lon)
        approach.remove(clusterId)
        nearbyAt = 0
        Live.activeAlert = null
        overlay?.update()
        Live.changed()
    }

    // ---------------------------------------------------------------- misc

    private val tick = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            if (now - Live.lastFixAt > 8_000 && Live.hasFix) { Live.speedKmh = obdSpeed() ?: 0f }
            overlay?.update()
            Live.changed()
            main.postDelayed(this, 1000)
        }
    }

    @Suppress("DEPRECATION")
    private fun wakeAndOpen() {
        try {
            val pm = getSystemService(PowerManager::class.java)
            val wl = pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "drivedeck:wake")
            wl.acquire(5000)
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            s.startApp?.let { pkg ->
                main.postDelayed({ packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }, 2500)
            }
        } catch (_: Exception) {}
    }

    private fun restartObd() {
        obd?.stop(); obd = null
        Live.obdConnected = false; Live.obd = null
        val addr = s.obdAddress
        if (addr == null) { Live.obdStatus = "OBD: not set up"; return }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            Live.obdStatus = "OBD: allow Bluetooth"; return
        }
        obd = ObdManager(applicationContext, addr, this).also { it.start() }
    }

    override fun onObdStatus(text: String, connected: Boolean) {
        Live.obdStatus = text; Live.obdConnected = connected
        if (!connected) Live.obd = null
        Live.changed()
    }

    override fun onObdData(data: ObdData) { Live.obd = data; Live.changed() }
    override fun onObdCodes(codes: String) { Live.obdCodes = codes; Live.changed() }

    companion object {
        const val CHANNEL = "recording"
        const val NOTIF_ID = 42
        const val ACTION_PAUSE = "pause"
        const val ACTION_END = "end"
        const val ACTION_OBD = "obd"
        const val ACTION_SENSORS = "sensors"
        const val ACTION_CODES = "codes"
        const val ACTION_RECAL = "recal"
        const val ACTION_MIC = "mic"
        @Volatile var instance: RecordingService? = null

        fun send(ctx: Context, action: String) {
            try { ctx.startService(Intent(ctx, RecordingService::class.java).setAction(action)) } catch (_: Exception) {}
        }
    }
}
