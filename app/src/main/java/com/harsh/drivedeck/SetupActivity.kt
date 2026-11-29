package com.harsh.drivedeck

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** First-time setup: 8 switches so recording and alerts keep working behind Maps. */
class SetupActivity : Base() {
    private lateinit var list: LinearLayout
    private lateinit var progText: TextView
    private lateinit var progFill: View
    private lateinit var progBox: FrameLayout

    private data class Step(val title: String, val why: String, val action: String, val done: () -> Boolean, val go: () -> Unit)

    private fun has(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private val steps by lazy {
        listOf(
            Step("Make DriveDeck the home app", "Home button always comes back here", "Set", { isHome() }) { startActivity(Intent(AndroidSettings.ACTION_HOME_SETTINGS)) },
            Step("Precise location", "Speed, trip, hazard positions and alerts", "Allow", { has(Manifest.permission.ACCESS_FINE_LOCATION) }) {
                requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 1)
            },
            Step("Notifications", "Shows the “Recording drive” card with Pause and Tag", "Allow", { Build.VERSION.SDK_INT < 33 || has(Manifest.permission.POST_NOTIFICATIONS) }) {
                if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
            },
            Step("Motion sensors", sensorsText(), "Check", { sensorsOk() }) { toast(sensorsText()) },
            Step("Now-playing access", "Optional · for the Now playing widget", "Open setting", { MediaHub.access || listenerEnabled() }) {
                startActivity(Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            },
            Step("Don't let the tablet close DriveDeck", "Battery optimisation off. Also turn on the maker's own “auto-start” switch if your tablet has one.", "Open setting", { batteryOk() }) { askBattery() },
            Step("Show alerts over other apps", "Hazard banner and the Quick-tag bubble on top of Maps", "Allow", { AndroidSettings.canDrawOverlays(this) }) {
                startActivity(Intent(AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            },
            Step("Microphone for voice labels", "So it can hear “yes speed breaker” / “yes pothole” / “no”", "Allow", { has(Manifest.permission.RECORD_AUDIO) }) {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 4)
            },
            Step("Bluetooth for the OBD adapter", "Optional · only if you use an ELM327", "Allow", { Build.VERSION.SDK_INT < 31 || has(Manifest.permission.BLUETOOTH_CONNECT) }) {
                if (Build.VERSION.SDK_INT >= 31) requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 3)
            }
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyWindow(this)
        val root = row(20) { setBackgroundColor(Pal.bg); setPadding(dp(24), dp(24), dp(24), dp(24)); gravity = Gravity.TOP }
        progText = text("", 15f); progFill = View(this)
        progBox = FrameLayout(this).apply { background = rounded(Pal.line, dpf(5f)); addView(progFill, FrameLayout.LayoutParams(0, MATCH)) }
        root.addView(card(30) {
            addView(icon(R.drawable.ic_road, 64, Pal.accent))
            addView(text("Welcome to DriveDeck", 30f, bold = true).apply { setPadding(0, dp(16), 0, 0) })
            addView(text("A few switches so the dashboard, road sensing and alerts work even while Maps is open. Takes about 2 minutes.", 16f, Pal.soft).apply { setPadding(0, dp(10), 0, dp(20)) })
            addView(row { addView(text("Ready", 15f), lp(0, WRAP, 1f)); addView(progText) })
            addView(progBox, lp(MATCH, dp(10)).apply { topMargin = dp(8); bottomMargin = dp(20) })
            addView(text("Many tablets close background apps to save battery. Step 6 stops that, or recording will quietly stop mid-drive.", 14f, 0xFFFFD2B0.toInt()).apply {
                setPadding(dp(14), dp(14), dp(14), dp(14)); background = rounded(Pal.warnBg, dpf(16f))
            })
            addView(View(context), lp(MATCH, 0, 1f))
            addView(row(10) {
                addView(pill("Skip for now", 1) { App.settings.setupDone = true; finish() })
                addView(pill("Finish", 0) { App.settings.setupDone = true; App.startService(); finish() }, lp(0, WRAP, 1f))
            })
        }, LinearLayout.LayoutParams(dp(400), MATCH))
        list = col(0)
        root.addView(card(10) { setPadding(dp(24), dp(6), dp(24), dp(6)); addView(ScrollView(context).apply { addView(list) }, lp(MATCH, MATCH)) }, LinearLayout.LayoutParams(0, MATCH, 1f))
        setContentView(root)
    }

    override fun onResume() { super.onResume(); render() }

    private fun render() {
        list.removeAllViews()
        var done = 0
        steps.forEachIndexed { i, st ->
            val ok = try { st.done() } catch (e: Exception) { false }
            if (ok) done++
            list.addView(row(16) {
                setPadding(0, dp(16), 0, dp(16))
                addView(text(if (ok) "✓" else "${i + 1}", 16f, if (ok) Pal.ok else Pal.text, bold = true).apply {
                    gravity = Gravity.CENTER; background = rounded(if (ok) Pal.okBg else Pal.card2, dpf(20f))
                }, LinearLayout.LayoutParams(dp(40), dp(40)))
                addView(col { addView(text(st.title, 17f)); addView(text(st.why, 13f, Pal.dim)) }, lp(0, WRAP, 1f))
                addView(if (ok) text("Done", 14f, Pal.ok, bold = true).apply { gravity = Gravity.CENTER; minWidth = dp(130) }
                else pill(st.action, 0, 46) { st.go() })
            })
            if (i < steps.size - 1) list.addView(divider())
        }
        progText.text = "$done of ${steps.size}"
        progBox.post { progFill.layoutParams = FrameLayout.LayoutParams(progBox.width * done / steps.size, MATCH); progFill.background = rounded(Pal.accent, dpf(5f)); progFill.requestLayout() }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        App.startService(); if (requestCode == 3) RecordingService.send(this, RecordingService.ACTION_OBD)
        if (requestCode == 4) RecordingService.send(this, RecordingService.ACTION_MIC); render()
    }

    private fun isHome(): Boolean {
        val r = packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
        return r?.activityInfo?.packageName == packageName
    }
    private fun listenerEnabled() = (AndroidSettings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: "").contains(packageName)
    private fun batteryOk() = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
    @SuppressLint("BatteryLife")
    private fun askBattery() {
        try { startActivity(Intent(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))) }
        catch (e: Exception) { startActivity(Intent(AndroidSettings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
    }
    private fun sensorsOk(): Boolean { val sm = getSystemService(SensorManager::class.java); return sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null }
    private fun sensorsText(): String {
        val sm = getSystemService(SensorManager::class.java)
        val acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null; val gyr = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null
        return when { acc && gyr -> "Accelerometer + gyroscope found · ${App.settings.sampleRate} readings per second"; acc -> "Accelerometer found (no gyroscope: a little less accurate)"; else -> "No accelerometer — road sensing won't work on this tablet" }
    }
}
