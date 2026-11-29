package com.harsh.drivedeck

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import java.io.File
import java.util.Locale

/** Road sensing: alerts, auto-detection, clustering, data & storage. */
class RoadSettingsActivity : Base() {
    private val s get() = App.settings

    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState) }
    override fun onResume() { super.onResume(); build() }

    private fun check(text: String, on: Boolean, f: (Boolean) -> Unit) = CheckBox(this).apply {
        this.text = text; setTextColor(Pal.soft); textSize = 14f; isChecked = on
        buttonTintList = android.content.res.ColorStateList.valueOf(Pal.accent); setOnCheckedChangeListener { _, b -> f(b) }
    }

    private fun build() {
        applyWindow(this)
        val root = col(0, 14) { setBackgroundColor(Pal.bg); setPadding(dp(20), dp(16), dp(20), dp(16)) }
        root.addView(row(14) {
            addView(iconButton(R.drawable.ic_back, "Back", 44) { finish() })
            addView(text("Road sensing", 24f, bold = true), lp(0, WRAP, 1f))
            addView(text("Road sensing is on", 15f, Pal.soft))
            addView(switchView(s.sensing) { s.sensing = it })
        })
        val cols = row(14) { gravity = Gravity.TOP }
        fun column(title: String, color: Int, block: LinearLayout.() -> Unit) {
            cols.addView(card(20) {
                addView(ScrollView(context).apply {
                    addView(col(0, 14) { addView(text(title, 14f, color, bold = true).apply { letterSpacing = 0.08f }); block() })
                }, lp(MATCH, MATCH))
            }, LinearLayout.LayoutParams(0, MATCH, 1f))
        }

        column("ALERTS AHEAD", Pal.warnText) {
            val dv = text("${s.alertDistance} m", 22f, Pal.accent, num = true)
            addView(row { addView(text("Warn me before", 16f), lp(0, WRAP, 1f)); addView(dv) })
            addView(slider(17, (s.alertDistance - 30) / 10) { s.alertDistance = 30 + it * 10; dv.text = "${s.alertDistance} m" })
            addView(row { addView(text("30 m", 12f, Pal.dim), lp(0, WRAP, 1f)); addView(text("200 m", 12f, Pal.dim)) })
            addView(check("Stretch it at higher speeds (always at least 5 s of warning)", s.stretchAlert) { s.stretchAlert = it })
            addView(text("Warn for", 15f))
            val flow = FlowRow(context)
            fun renderTypes() {
                flow.removeAllViews()
                val cur = s.alertTypes
                for (t in HazardType.all.filter { it != HazardType.OTHER }) flow.addView(chip(HazardType.name(t), t in cur) {
                    s.alertTypes = if (t in s.alertTypes) s.alertTypes - t else s.alertTypes + t; renderTypes()
                })
            }
            renderTypes(); addView(flow)
            addView(text("How", 15f))
            addView(segmented(listOf("Banner", "+ Beep", "+ Voice"), s.alertStyle) { s.alertStyle = it })
            addView(text("“Speed breaker in 80 metres” · English", 13f, Pal.dim))
            addView(check("Only warn for hazards seen 2+ times or tagged by me", s.onlyConfirmedAlerts) { s.onlyConfirmedAlerts = it })
            addView(check("Major only: medium+ speed breakers and potholes, plus everything I marked", s.majorOnlyAlerts) { s.majorOnlyAlerts = it })
            addView(divider())
            addView(label("Voice helper"))
            addView(row { addView(col { addView(text("Ask me by voice", 16f)); addView(text("Say “yes speed breaker”, “yes pothole” or “no”. Pauses music while asking.", 13f, Pal.dim)) }, lp(0, WRAP, 1f)); addView(switchView(s.voiceHelper) { s.voiceHelper = it }) })
            addView(check("Right after a big jerk", s.askAfterJerk) { s.askAfterJerk = it })
            addView(check("After passing a spot that isn't confirmed yet", s.askAfterPass) { s.askAfterPass = it })
            addView(check("When a spot I marked felt nothing 3 times (“yes gone” / “no”)", s.askGone) { s.askGone = it })
            if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                addView(pill("Allow microphone", 0, 46) { requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 7) })
            else if (!Live.micReady) addView(text("Microphone allowed. Open the home screen once so the recorder can use it in the background.", 13f, Pal.warnText))
            Live.voiceLast?.let { addView(text("Last: $it", 13f, Pal.soft)) }
        }

        column("AUTO-DETECTION", Pal.accent) {
            addView(row { addView(col { addView(text("Detect jerks automatically", 16f)); addView(text("Labels them by their sensor shape", 13f, Pal.dim)) }, lp(0, WRAP, 1f)); addView(switchView(s.autoDetect) { s.autoDetect = it }) })
            val base = 0.75f - 0.5f * (s.sensitivity / 100f)
            val tv = text(if (s.autoTuned > 0) String.format(Locale.US, "Auto-tuned · %.2f g", base * s.autoTuned) else String.format(Locale.US, "%.2f g", base), 14f, Pal.accent)
            addView(row { addView(text("Sensitivity", 16f), lp(0, WRAP, 1f)); addView(tv) })
            addView(slider(100, s.sensitivity) { s.sensitivity = it; tv.text = String.format(Locale.US, "%.2f g", (0.75f - 0.5f * it / 100f) * (if (s.autoTuned > 0) s.autoTuned else 1f)); rescoreSoon() })
            addView(row { addView(text("Fewer false alarms", 12f, Pal.dim), lp(0, WRAP, 1f)); addView(text("Catch small bumps", 12f, Pal.dim)) })
            addView(row { addView(text("Ignore below", 15f), lp(0, WRAP, 1f)); addView(stepper("${s.minSpeed} km/h", { s.minSpeed = (s.minSpeed - 5).coerceAtLeast(5); "${s.minSpeed} km/h" }, { s.minSpeed = (s.minSpeed + 5).coerceAtMost(40); "${s.minSpeed} km/h" })) })
            addView(row { addView(text("Vehicle", 15f), lp(0, WRAP, 1f)); addView(chooser(listOf("Hatchback · soft", "Sedan", "SUV · firm", "Two-wheeler"), s.vehicle) { s.vehicle = it; rescoreSoon() }) })
            addView(text("Changing sensitivity also re-checks every past jerk: weaker ones are hidden (not deleted) and road colours adjust.", 12f, Pal.dim))
            addView(check("Ignore screen taps, holder knocks, door slams and parked time", s.ignoreNoise) { s.ignoreNoise = it })
            addView(divider())
            addView(label("Clustering"))
            addView(row { addView(text("Group jerks within", 15f), lp(0, WRAP, 1f)); addView(chooser(listOf("10 m", "15 m", "20 m", "30 m"), listOf(10, 15, 20, 30).indexOf(s.clusterRadius).coerceAtLeast(0)) { s.clusterRadius = listOf(10, 15, 20, 30)[it] }) })
            addView(row { addView(text("Confirm after", 15f), lp(0, WRAP, 1f)); addView(chooser(listOf("2 hits", "3 hits", "4 hits", "5 hits"), (s.confirmHits - 2).coerceIn(0, 3)) { s.confirmHits = it + 2 }) })
            addView(row { addView(text("Fade if missed", 15f), lp(0, WRAP, 1f)); addView(chooser(listOf("3 times in a row", "5 times in a row", "8 times in a row"), listOf(3, 5, 8).indexOf(s.fadeMisses).coerceAtLeast(0)) { s.fadeMisses = listOf(3, 5, 8)[it] }) })
            val calOk = s.upVec != null && s.fwdSamples >= 20
            addView(row(12) {
                setPadding(dp(14), dp(14), dp(14), dp(14)); background = rounded(if (calOk) Pal.okBg else Pal.warnBg, dpf(16f))
                addView(icon(if (calOk) R.drawable.ic_check else R.drawable.ic_info, 28, if (calOk) Pal.ok else Pal.warnText))
                addView(col { addView(text(if (calOk) "Mount calibrated" else "Mount not fully calibrated", 15f)); addView(text("Redo if you move the tablet holder", 13f, Pal.dim)) }, lp(0, WRAP, 1f))
                addView(text(if (calOk) "Redo ›" else "Start ›", 14f, Pal.accent))
                setOnClickListener { startActivity(Intent(this@RoadSettingsActivity, CalibrationActivity::class.java)) }
            })
        }

        column("DATA & STORAGE", Pal.ok) {
            addView(row { addView(col { addView(text("Record all sensor data", 16f)); addView(text("Accelerometer, gyro, GPS", 13f, Pal.dim)) }, lp(0, WRAP, 1f)); addView(switchView(s.recordRaw) { s.recordRaw = it }) })
            val rates = listOf(50, 100, 200)
            addView(row { addView(text("Sample rate", 15f), lp(0, WRAP, 1f)); addView(chooser(rates.map { "$it per second" + if (it == 200) " (max)" else "" }, rates.indexOf(s.sampleRate).coerceAtLeast(1)) { s.sampleRate = rates[it]; RecordingService.send(this@RoadSettingsActivity, RecordingService.ACTION_SENSORS) }) })
            val keep = listOf(30, 90, 365)
            addView(row { addView(text("Keep raw recordings", 15f), lp(0, WRAP, 1f)); addView(chooser(listOf("30 days", "90 days", "1 year"), keep.indexOf(s.keepRawDays).coerceAtLeast(1)) { s.keepRawDays = keep[it] }) })
            addView(text("Detected events and your tags are kept forever.", 13f, Pal.dim))
            val temps = listOf(40, 45, 50)
            addView(row { addView(text("Pause if tablet is hotter than", 15f), lp(0, WRAP, 1f)); addView(chooser(temps.map { "$it °C" }, temps.indexOf(s.heatLimit).coerceAtLeast(1)) { s.heatLimit = temps[it] }) })
            val raw = File(filesDir, "raw").listFiles()?.sumOf { it.length() } ?: 0L
            val win = File(filesDir, "windows").listFiles()?.sumOf { it.length() } ?: 0L
            val tiles = dirSize(File(filesDir, "tiles"))
            val dbs = getDatabasePath("drivedeck.db").length()
            val free = filesDir.usableSpace
            addView(row { addView(text("Storage used", 14f), lp(0, WRAP, 1f)); addView(text("${mb(raw + win + dbs + tiles)} of ${mb(free)} free", 14f, num = true)) })
            addView(text("Raw drives ${mb(raw)} · events & tags ${mb(win + dbs)} · offline map ${mb(tiles)}", 12f, Pal.dim))
            addView(row(8) {
                addView(pill("Export CSV", 1, 46) { create("drivedeck-hazards.csv", "text/csv", 21) }, lp(0, WRAP, 1f))
                addView(pill("Export map", 1, 46) { create("drivedeck-hazards.geojson", "application/geo+json", 22) }, lp(0, WRAP, 1f))
            })
            addView(pill("Clear offline map tiles", 2, 46) { File(filesDir, "tiles").deleteRecursively(); toast("Map tiles cleared"); build() })
            addView(col {
                setPadding(dp(14), dp(14), dp(14), dp(14)); background = rounded(0, dpf(16f), Pal.border, dp(1), dpf(6f))
                addView(text("Share with other DriveDeck users", 15f, Pal.soft)); addView(text("Coming later. Data stays on this tablet for now.", 13f, Pal.dim))
            })
        }
        root.addView(cols, lp(MATCH, 0, 1f))
        setContentView(root)
    }

    private val rescoreRun = Runnable {
        Thread {
            val (hid, shown) = Clusterer.rescore()
            App.main.post { if (hid + shown > 0) toast("Re-checked past jerks: $hid hidden, $shown back") }
        }.start()
    }
    private fun rescoreSoon() { App.main.removeCallbacks(rescoreRun); App.main.postDelayed(rescoreRun, 900) }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        RecordingService.send(this, RecordingService.ACTION_MIC); build()
    }

    private fun dirSize(f: File): Long = if (!f.exists()) 0 else f.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    private fun mb(b: Long) = if (b > 1_000_000_000) String.format(Locale.US, "%.1f GB", b / 1e9) else String.format(Locale.US, "%.0f MB", b / 1e6)
    private fun create(name: String, mime: String, req: Int) =
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime).putExtra(Intent.EXTRA_TITLE, name), req)

    @Deprecated("Deprecated in Android")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri: Uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        val cl = App.db.clusters("state NOT IN ('removed')")
        val text = if (requestCode == 21) {
            "id,type,state,lat,lon,accuracy_m,hits,misses,confidence,severity,both_ways,manual,last_seen\n" + cl.joinToString("\n") {
                "${it.id},${it.type},${it.state},${it.lat},${it.lon},${it.acc},${it.hits},${it.misses},${String.format(Locale.US, "%.2f", it.confidence)},${it.severity},${it.bothWays},${it.manual},${it.lastSeen}"
            }
        } else {
            "{\"type\":\"FeatureCollection\",\"features\":[" + cl.joinToString(",") {
                "{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":[${it.lon},${it.lat}]},\"properties\":{\"id\":${it.id},\"type\":\"${it.type}\",\"state\":\"${it.state}\",\"hits\":${it.hits},\"confidence\":${String.format(Locale.US, "%.2f", it.confidence)}}}"
            } + "]}"
        }
        try { contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }; toast("Exported ${cl.size} hazards") } catch (e: Exception) { toast("Export failed") }
    }
}
