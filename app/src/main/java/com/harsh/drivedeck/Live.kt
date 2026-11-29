package com.harsh.drivedeck

/** One hazard on the road ahead, as computed by the alert engine. */
data class Ahead(val cluster: Cluster, val along: Double, val cross: Double)

/**
 * Live, in-memory state shared between the recording service and the screens.
 * The service writes; screens read on a 1 s tick or via listeners.
 */
object Live {
    @Volatile var serviceRunning = false
    @Volatile var recording = false          // inside a drive
    @Volatile var paused = false             // user paused
    @Volatile var heatPaused = false
    @Volatile var driveId = 0L
    @Volatile var driveStart = 0L
    @Volatile var driveMeters = 0.0
    @Volatile var driveJerks = 0

    @Volatile var hasFix = false
    @Volatile var lastFixAt = 0L
    @Volatile var lat = 0.0
    @Volatile var lon = 0.0
    @Volatile var acc = 0f
    @Volatile var speedKmh = 0f
    @Volatile var heading = 0f
    @Volatile var roughNow = 0f              // rolling vertical RMS in g

    @Volatile var ahead: List<Ahead> = emptyList()
    @Volatile var activeAlert: Ahead? = null
    @Volatile var alertCount = 1

    @Volatile var obd: ObdData? = null
    @Volatile var obdStatus = "OBD: not set up"
    @Volatile var obdConnected = false
    @Volatile var obdCodes: String? = null

    @Volatile var todayJerks = 0
    @Volatile var todayAlerts = 0
    @Volatile var todayNew = 0
    @Volatile var pendingReview = 0

    @Volatile var homeVisible = false
    @Volatile var voicePrompt: String? = null
    @Volatile var listening = false
    @Volatile var voiceLast: String? = null
    @Volatile var micReady = false
    @Volatile var lastTouch = 0L
    @Volatile var lastJerkEventId = 0L
    @Volatile var lastJerkAt = 0L

    // calibration readouts
    @Volatile var upOk = false
    @Volatile var fwdProgress = 0f
    @Volatile var tiltDeg = 0f
    @Volatile var turnDeg = 0f
    @Volatile var gravityG = 0f
    @Volatile var wobble = -1f
    @Volatile var batteryTemp = 0f
    @Volatile var sensorRate = 0

    /** Recent vertical jerk values (g) for the quick-tag mini trace: last ~10 s at 20 Hz. */
    val recentTrace = FloatArray(200)
    @Volatile var traceHead = 0
    fun pushTrace(v: Float) { recentTrace[traceHead] = v; traceHead = (traceHead + 1) % recentTrace.size }
    fun traceSnapshot(): FloatArray { val n = recentTrace.size; return FloatArray(n) { recentTrace[(traceHead + it) % n] } }

    private val listeners = mutableListOf<() -> Unit>()
    fun listen(l: () -> Unit) { synchronized(listeners) { listeners += l } }
    fun unlisten(l: () -> Unit) { synchronized(listeners) { listeners -= l } }
    fun changed() { App.main.post { synchronized(listeners) { listeners.toList() }.forEach { it() } } }
}
