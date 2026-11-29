package com.harsh.drivedeck

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.tan

object BuildInfo { const val VERSION = "1.0" }

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        instance = this
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val sw = java.io.StringWriter(); e.printStackTrace(java.io.PrintWriter(sw))
                java.io.File(filesDir, "last_crash.txt").writeText("DriveDeck ${BuildInfo.VERSION} · Android ${Build.VERSION.RELEASE} · ${Build.MANUFACTURER} ${Build.MODEL}\nThread: ${t.name}\n\n$sw")
            } catch (_: Exception) {}
            prev?.uncaughtException(t, e)
        }
        settings = Settings(this)
        db = Db(this)
        learner = Learner(settings)
    }

    companion object {
        lateinit var instance: App
        lateinit var settings: Settings
        lateinit var db: Db
        lateinit var learner: Learner
        val main = Handler(Looper.getMainLooper())

        fun startService() {
            if (instance.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
            val i = Intent(instance, RecordingService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) instance.startForegroundService(i) else instance.startService(i)
            } catch (_: Exception) { }
        }

        /** Night if forced, or (auto) between sunset and sunrise at the last known position. */
        fun isNight(): Boolean = when (settings.nightMode) {
            1 -> true
            2 -> false
            else -> {
                val lat = if (Live.hasFix) Live.lat else settings.sp.getFloat("last_lat", 22.72f).toDouble()
                val lon = if (Live.hasFix) Live.lon else settings.sp.getFloat("last_lon", 75.86f).toDouble()
                Sun.isNight(lat, lon, System.currentTimeMillis())
            }
        }
    }
}

/** Base for all screens: applies the palette and reports touches (used to ignore tap-induced jerks). */
open class Base : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        Pal.night = App.isNight()
        super.onCreate(savedInstanceState)
    }
    override fun onResume() { super.onResume(); applyWindow(this) }
    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean { Live.lastTouch = System.currentTimeMillis(); return super.dispatchTouchEvent(ev) }
    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) applyWindow(this) }
}

/** Sunrise / sunset (NOAA-style approximation, accurate to a few minutes). */
object Sun {
    private fun rad(d: Double) = d * PI / 180; private fun deg(r: Double) = r * 180 / PI

    /** Returns UTC hours of sunrise (rise=true) or sunset for the given day, or null at polar day/night. */
    fun utcHours(lat: Double, lon: Double, dayOfYear: Int, rise: Boolean): Double? {
        val zenith = 90.833
        val lngHour = lon / 15
        val t = dayOfYear + ((if (rise) 6.0 else 18.0) - lngHour) / 24
        val m = 0.9856 * t - 3.289
        var l = m + 1.916 * sin(rad(m)) + 0.020 * sin(rad(2 * m)) + 282.634
        l = (l + 360) % 360
        var ra = deg(atan(0.91764 * tan(rad(l))))
        ra = (ra + 360) % 360
        ra += floor(l / 90) * 90 - floor(ra / 90) * 90
        ra /= 15
        val sinDec = 0.39782 * sin(rad(l)); val cosDec = cos(asin(sinDec))
        val cosH = (cos(rad(zenith)) - sinDec * sin(rad(lat))) / (cosDec * cos(rad(lat)))
        if (cosH > 1 || cosH < -1) return null
        var h = if (rise) 360 - deg(acos(cosH)) else deg(acos(cosH))
        h /= 15
        val localT = h + ra - 0.06571 * t - 6.622
        return ((localT - lngHour) % 24 + 24) % 24
    }

    fun isNight(lat: Double, lon: Double, now: Long): Boolean {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = now }
        val doy = cal.get(Calendar.DAY_OF_YEAR)
        val h = cal.get(Calendar.HOUR_OF_DAY) + cal.get(Calendar.MINUTE) / 60.0
        val r = utcHours(lat, lon, doy, true) ?: return false
        val s = utcHours(lat, lon, doy, false) ?: return false
        return if (r < s) (h < r || h > s) else (h > s && h < r)
    }
}
