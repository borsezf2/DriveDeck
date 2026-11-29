package com.harsh.drivedeck

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Settings: left section list, right pane. */
class SettingsActivity : Base() {
    private val s get() = App.settings
    private lateinit var pane: LinearLayout
    private val navItems = mutableListOf<Pair<String, TextView>>()
    private var current = "display"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyWindow(this)
        val root = row(20) { setBackgroundColor(Pal.bg); setPadding(dp(24), dp(24), dp(24), dp(24)); gravity = Gravity.TOP }
        val nav = card(12) {
            addView(row(12) { setPadding(dp(8), 0, 0, dp(16)); addView(iconButton(R.drawable.ic_back, "Back", 44) { finish() }); addView(text("Settings", 22f, bold = true)) })
            fun item(key: String, icon: Int, label: String, action: (() -> Unit)? = null) {
                val tv = text(label, 16f, Pal.soft).apply {
                    setCompoundDrawablesRelativeWithIntrinsicBounds(getDrawable(icon)?.mutate()?.apply { setTint(Pal.soft); setBounds(0, 0, dp(20), dp(20)) }, null, null, null)
                    compoundDrawablePadding = dp(14); setPadding(dp(16), 0, dp(16), 0); gravity = Gravity.CENTER_VERTICAL; minHeight = dp(52)
                    setOnClickListener { if (action != null) action() else show(key) }
                }
                navItems += key to tv
                addView(tv)
            }
            item("layout", R.drawable.ic_layout, "Home layout & widgets") { startActivity(Intent(this@SettingsActivity, MainActivity::class.java).putExtra("edit", true).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)); finish() }
            item("display", R.drawable.ic_moon, "Display & power")
            item("driving", R.drawable.ic_target, "Driving & units")
            item("obd", R.drawable.ic_engine, "Vehicle · OBD-II") { startActivity(Intent(this@SettingsActivity, ObdSetupActivity::class.java)) }
            item("alerts", R.drawable.ic_bump, "Hazard alerts") { startActivity(Intent(this@SettingsActivity, AlertSettingsActivity::class.java)) }
            item("road", R.drawable.ic_target, "Road sensing") { startActivity(Intent(this@SettingsActivity, RoadSettingsActivity::class.java)) }
            item("media", R.drawable.ic_music, "Media")
            item("apps", R.drawable.ic_apps, "Apps & dock") { startActivity(Intent(this@SettingsActivity, AppsActivity::class.java)) }
            item("backup", R.drawable.ic_download, "Backup & restore")
            item("setup", R.drawable.ic_check, "First-time setup") { startActivity(Intent(this@SettingsActivity, SetupActivity::class.java)) }
            item("about", R.drawable.ic_info, "About DriveDeck")
            addView(View(context), lp(MATCH, 0, 1f))
            addView(text("Version 1.0 · free, no ads", 13f, Pal.dim).apply { setPadding(dp(16), 0, 0, 0) })
        }
        root.addView(nav, LinearLayout.LayoutParams(dp(300), MATCH))
        pane = col(0, 16)
        root.addView(ScrollView(this).apply { addView(pane) }, LinearLayout.LayoutParams(0, MATCH, 1f))
        setContentView(root)
        show(current)
    }

    private fun show(key: String) {
        current = key
        navItems.forEach { (k, tv) -> val on = k == key; tv.setTextColor(if (on) Pal.accent else Pal.soft); tv.background = if (on) rounded(Pal.card2, dpf(14f)) else null }
        pane.removeAllViews()
        when (key) {
            "display" -> display()
            "driving" -> driving()
            "media" -> media()
            "backup" -> backup()
            "about" -> about()
        }
    }

    private fun section(title: String, block: LinearLayout.() -> Unit) = pane.addView(card(28) {
        setPadding(dp(28), dp(16), dp(28), dp(8))
        addView(label(title).apply { setPadding(0, 0, 0, dp(4)) })
        block()
    })

    private fun display() {
        section("Display") {
            addView(settingRow("Night mode", "Darker, dimmer, warmer colours. Auto switches at sunset and sunrise", segmented(listOf("Auto", "On", "Off"), s.nightMode) { s.nightMode = it; recreate() }))
            addView(divider())
            addView(row(24) {
                setPadding(0, dp(14), 0, dp(14))
                addView(col { addView(text("Night brightness", 17f)); addView(text("So it doesn't glare while driving", 13f, Pal.dim)) }, LinearLayout.LayoutParams(dp(260), WRAP))
                val v = text("${s.nightBrightness}%", 17f)
                addView(slider(100, s.nightBrightness) { s.nightBrightness = it.coerceAtLeast(5); v.text = "${s.nightBrightness}%" }, lp(0, WRAP, 1f))
                addView(v)
            })
            addView(divider())
            addView(settingRow("Clock format", null, segmented(listOf("12-hour", "24-hour"), if (s.clock24) 1 else 0) { s.clock24 = it == 1 }))
            addView(divider())
            addView(settingRow("Hide status and navigation bars", "Swipe from the edge to show them", switchView(s.hideBars) { s.hideBars = it }))
        }
        section("Power & startup") {
            addView(settingRow("Keep screen on", "Never sleeps while the car charger is connected", segmented(listOf("While charging", "Always", "Never"), s.keepOn) { s.keepOn = it }))
            addView(divider())
            addView(settingRow("Wake up when the car starts", "Turn on the screen and open DriveDeck when charging begins", switchView(s.wakeOnCharge) { s.wakeOnCharge = it }))
            addView(divider())
            addView(settingRow("Sleep after the car turns off", "Screen follows the tablet's normal timeout this long after charging stops",
                stepper("${s.sleepAfterMin} min", { s.sleepAfterMin = (s.sleepAfterMin - 1).coerceAtLeast(0); "${s.sleepAfterMin} min" }, { s.sleepAfterMin = (s.sleepAfterMin + 1).coerceAtMost(30); "${s.sleepAfterMin} min" })))
            addView(divider())
            val apps = installedApps(this@SettingsActivity)
            val cur = s.startApp
            val names = listOf("None") + apps.map { it.first }
            val sel = apps.indexOfFirst { it.second.packageName == cur }.let { if (it < 0) 0 else it + 1 }
            addView(settingRow("Open an app on start", "Optional, e.g. Maps for your commute", chooser(names, sel) { i -> s.startApp = if (i == 0) null else apps[i - 1].second.packageName }))
        }
    }

    private fun driving() {
        section("Speed") {
            addView(settingRow("GPS speed correction", "Match your car's speedometer, which usually reads a little high",
                stepper("+${s.speedCorrection}%", { s.speedCorrection = (s.speedCorrection - 1).coerceAtLeast(-10); "${if (s.speedCorrection >= 0) "+" else ""}${s.speedCorrection}%" },
                    { s.speedCorrection = (s.speedCorrection + 1).coerceAtMost(15); "${if (s.speedCorrection >= 0) "+" else ""}${s.speedCorrection}%" })))
            addView(divider())
            addView(settingRow("Speed source", "Uses the car's own speed when OBD-II is connected, GPS otherwise", text("Automatic", 15f, Pal.dim)))
            addView(divider())
            addView(settingRow("Units", null, text("km/h · metres", 15f, Pal.dim)))
            addView(divider())
            addView(settingRow("Map turns with you", "The direction you're driving always points up, with you near the bottom", switchView(s.headingUp) { s.headingUp = it }))
        }
    }

    private fun media() {
        section("Media") {
            addView(settingRow("Now-playing access", if (MediaHub.access) "Allowed — song info shows in the Now playing widget" else "Needed for the Now playing widget",
                pill(if (MediaHub.access) "Change" else "Allow", if (MediaHub.access) 1 else 0, 46) { startActivity(Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }))
        }
    }

    private fun backup() {
        section("Backup & restore") {
            addView(settingRow("Back up everything", "Hazards, clusters, drives, your labels and settings, as one file", pill("Save backup", 0, 46) {
                startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE, "drivedeck-backup.db"), 11)
            }))
            addView(divider())
            addView(settingRow("Restore from a backup", "Replaces everything on this tablet", pill("Restore", 1, 46) {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 12)
            }))
        }
    }

    private fun about() {
        section("About DriveDeck") {
            addView(text("A free, ad-free car launcher that learns your roads: it feels speed breakers, potholes and bad patches through the tablet's sensors, groups repeat jerks at the same spot, and warns you before you reach them.\n\nMaps © OpenStreetMap contributors. No accounts, no tracking — everything stays on this tablet.", 15f, Pal.soft).apply { setPadding(0, dp(10), 0, dp(16)) })
        }
    }

    @Deprecated("Deprecated in Android")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri: Uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        val dbFile = getDatabasePath("drivedeck.db")
        try {
            if (requestCode == 11) {
                App.db.readableDatabase.rawQuery("PRAGMA wal_checkpoint(FULL)", null).use { it.moveToFirst() }
                contentResolver.openOutputStream(uri)?.use { out -> dbFile.inputStream().use { it.copyTo(out) } }
                toast("Backup saved")
            } else if (requestCode == 12) {
                App.db.close()
                contentResolver.openInputStream(uri)?.use { inp -> dbFile.outputStream().use { inp.copyTo(it) } }
                toast("Restored — restarting")
                App.main.postDelayed({ android.os.Process.killProcess(android.os.Process.myPid()) }, 1200)
            }
        } catch (e: Exception) { toast("Failed: ${e.message}") }
    }
}
