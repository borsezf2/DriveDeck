package com.harsh.drivedeck

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToInt

/** The home screen (launcher). */
class MainActivity : Base() {
    private val s get() = App.settings
    private lateinit var grid: HomeGrid
    private lateinit var strip: LinearLayout
    private lateinit var editBar: LinearLayout
    private lateinit var dock: LinearLayout
    private lateinit var recChip: TextView
    private lateinit var stretchChip: TextView
    private lateinit var todayChip: TextView
    private lateinit var reviewBadge: TextView
    private val widgets = mutableListOf<HomeWidget>()
    private var specs = mutableListOf<WidgetSpec>()
    private val undo = ArrayDeque<String>()
    private var editing = false
    private var nightWas = false
    private val liveL: () -> Unit = { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        nightWas = Pal.night
        val crash = java.io.File(filesDir, "last_crash.txt")
        if (crash.exists()) { showCrash(crash); return }
        Smoke.handle(this, intent)
        build()
        if (intent?.getBooleanExtra("edit", false) == true) App.main.post { setEditing(true) }
        if (!s.setupDone) startActivity(Intent(this, SetupActivity::class.java))
        else askBasicPermissions()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        Smoke.handle(this, intent)
        if (intent?.getBooleanExtra("edit", false) == true) App.main.post { setEditing(true) }
    }

    /** Shows the last crash so it can be photographed or copied, then continues. */
    private fun showCrash(f: java.io.File) {
        val txt = f.readText()
        val root = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.VERTICAL; setBackgroundColor(0xFF0B0E14.toInt()); setPadding(40, 30, 40, 30) }
        root.addView(TextView(this).apply { text = "DriveDeck crashed last time. Please send a screenshot of this:"; textSize = 20f; setTextColor(0xFFFFB27A.toInt()) })
        root.addView(android.widget.ScrollView(this).apply { addView(TextView(context).apply { text = txt; textSize = 12f; setTextColor(0xFFF2F4F8.toInt()); setTextIsSelectable(true) }) },
            android.widget.LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(android.widget.Button(this).apply { text = "Copy"; setOnClickListener {
            (getSystemService(android.content.ClipboardManager::class.java)).setPrimaryClip(android.content.ClipData.newPlainText("crash", txt)); android.widget.Toast.makeText(context, "Copied", 0).show() } })
        root.addView(android.widget.Button(this).apply { text = "Continue"; setOnClickListener { f.delete(); recreate() } })
        setContentView(root)
    }

    private fun build() {
        val root = col(0, 14) { setBackgroundColor(Pal.bg); setPadding(dp(20), dp(16), dp(20), dp(16)) }

        // --- status strip
        recChip = chipText(""); stretchChip = chipText(""); todayChip = chipText("")
        strip = row(12) {
            addView(TextClock(this@MainActivity).apply {
                format12Hour = if (s.clock24) "HH:mm" else "h:mm a"; format24Hour = "HH:mm"; textSize = 26f; setTextColor(Pal.text); typeface = Pal.numFont
            })
            addView(recChip); addView(stretchChip)
            addView(View(context), lp(0, 1, 1f))
            addView(todayChip)
        }
        recChip.setOnClickListener { recordingMenu() }
        root.addView(strip, lp(MATCH, dp(52)))

        // --- edit toolbar (hidden until editing)
        editBar = row(12) {
            setPadding(dp(20), 0, dp(10), 0); background = rounded(Pal.card, dpf(20f)); visibility = View.GONE
            addView(icon(R.drawable.ic_layout, 22, Pal.accent))
            addView(text("Editing home", 18f, bold = true))
            addView(text("Drag · resize · ⚙ set up", 14f, Pal.dim))
            addView(View(context), lp(0, 1, 1f))
            addView(CheckBox(context).apply { text = "Snap to grid"; setTextColor(Pal.soft); isChecked = true; buttonTintList = android.content.res.ColorStateList.valueOf(Pal.accent) })
            addView(pill("Undo", 1, 48) { doUndo() })
            addView(pill("Reset layout", 1, 48) { pushUndo(); specs = WidgetSpec.defaults().toMutableList(); saveAndRebuild() })
            addView(pill("+  Add widget", 2, 48) { startActivityForResult(Intent(this@MainActivity, WidgetPickerActivity::class.java), REQ_WIDGET) })
            addView(pill("Done", 0, 48) { setEditing(false) })
        }
        root.addView(editBar, lp(MATCH, dp(64)))

        // --- widget grid
        grid = HomeGrid(this)
        grid.onChanged = { pushUndoQuiet(); s.homeLayout = WidgetSpec.listToJson(grid.specs()) }
        grid.onRemove = { sp -> pushUndo(); specs.removeAll { it.id == sp.id }; saveAndRebuild() }
        grid.onSettings = { sp -> widgets.firstOrNull { it.spec.id == sp.id }?.settings { s.homeLayout = WidgetSpec.listToJson(grid.specs()); refresh() } }
        root.addView(grid, lp(MATCH, 0, 1f))

        // --- bottom bar
        reviewBadge = text("0", 14f, Pal.onWarn, bold = true).apply { gravity = Gravity.CENTER; minWidth = dp(26); background = rounded(Pal.warn, dpf(13f)); setPadding(dp(6), dp(2), dp(6), dp(2)) }
        dock = row(10)
        val bottom = row(12) {
            setPadding(dp(12), 0, dp(12), 0); background = rounded(Pal.card, dpf(24f))
            addView(pill("TAG ROAD", 3, 76, R.drawable.ic_tag) { startActivity(Intent(this@MainActivity, QuickTagActivity::class.java)) })
            addView(navButton(R.drawable.ic_map, "Map") { startActivity(Intent(this@MainActivity, RoadMapActivity::class.java)) })
            addView(navButton(R.drawable.ic_check, "Review", reviewBadge) { startActivity(Intent(this@MainActivity, ReviewActivity::class.java)) })
            addView(navButton(R.drawable.ic_history, "Drives") { startActivity(Intent(this@MainActivity, DriveHistoryActivity::class.java)) })
            addView(View(context), lp(0, 1, 1f))
            addView(dock)
            addView(iconButton(R.drawable.ic_apps, "All apps", 60) { startActivity(Intent(this@MainActivity, AppsActivity::class.java)) })
            addView(iconButton(R.drawable.ic_settings, "Settings", 60) { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) })
        }
        root.addView(bottom, lp(MATCH, dp(100)))
        setContentView(root)

        specs = (WidgetSpec.listFromJson(s.homeLayout) ?: WidgetSpec.defaults()).toMutableList()
        rebuildWidgets()
        initDock(); refreshDock()
    }

    private fun chipText(t: String) = text(t, 15f).apply { setPadding(dp(16), dp(10), dp(16), dp(10)); background = rounded(Pal.card, dpf(22f)) }

    private fun navButton(icon: Int, label: String, badge: View? = null, onClick: () -> Unit) = row(10) {
        setPadding(dp(16), 0, dp(16), 0); minimumHeight = dp(64); ripple(Pal.card2, dpf(20f))
        addView(icon(icon, 24, Pal.accent)); addView(text(label, 15f)); if (badge != null) addView(badge)
        isClickable = true; setOnClickListener { onClick() }
    }

    // ---------------------------------------------------------------- widgets

    private fun rebuildWidgets() {
        widgets.forEach { it.destroy() }; widgets.clear(); grid.removeAllViews()
        for (sp in specs) {
            val w = HomeWidget.create(this, sp)
            widgets += w
            grid.addWidget(sp, w.view)
        }
        grid.editing = editing
        refresh()
    }

    private fun saveAndRebuild() { s.homeLayout = WidgetSpec.listToJson(specs); rebuildWidgets() }
    private fun pushUndo() { undo.addLast(WidgetSpec.listToJson(grid.specs())); while (undo.size > 20) undo.removeFirst() }
    private var lastQuiet = ""
    private fun pushUndoQuiet() { val cur = s.homeLayout ?: return; if (cur != lastQuiet) { undo.addLast(cur); lastQuiet = cur } }
    private fun doUndo() {
        val prev = undo.removeLastOrNull() ?: run { toast("Nothing to undo"); return }
        specs = (WidgetSpec.listFromJson(prev) ?: return).toMutableList(); saveAndRebuild()
    }

    fun setEditing(on: Boolean) {
        editing = on
        strip.visibility = if (on) View.GONE else View.VISIBLE
        editBar.visibility = if (on) View.VISIBLE else View.GONE
        grid.editing = on
        refreshDock()
        if (!on) { s.homeLayout = WidgetSpec.listToJson(grid.specs()); specs = grid.specs().toMutableList() }
    }

    @Deprecated("Deprecated in Android")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_WIDGET && resultCode == RESULT_OK && data != null) {
            val type = data.getStringExtra("type") ?: return
            val w = data.getIntExtra("w", 4); val h = data.getIntExtra("h", 3)
            val opts = try { JSONObject(data.getStringExtra("opts") ?: "{}") } catch (e: Exception) { JSONObject() }
            pushUndo()
            specs = grid.specs().toMutableList()
            val spot = grid.freeSpot(w, h) ?: grid.freeSpot(2, 2)?.let { it } ?: (0 to 0)
            val fw = if (grid.freeSpot(w, h) != null) w else minOf(w, 2)
            val fh = if (grid.freeSpot(w, h) != null) h else minOf(h, 2)
            specs += WidgetSpec(System.currentTimeMillis(), type, spot.first, spot.second, fw, fh, opts)
            saveAndRebuild()
            if (grid.freeSpot(w, h) == null) toast("Placed over other widgets — drag it where you want")
        }
    }

    // ---------------------------------------------------------------- live refresh

    private fun refresh() {
        if (!::recChip.isInitialized || !::grid.isInitialized) return
        widgets.forEach { try { it.refresh() } catch (_: Exception) {} }
        recChip.text = when {
            Live.heatPaused -> "⏸  Paused · tablet hot"
            Live.paused -> "⏸  Paused"
            Live.recording -> "●  Recording drive · ${String.format(Locale.US, "%.1f", Live.driveMeters / 1000)} km · ${(System.currentTimeMillis() - Live.driveStart) / 60000} min"
            Live.hasFix -> "●  Ready · starts when you drive"
            else -> "●  Waiting for GPS"
        }
        recChip.setTextColor(if (Live.recording && !Live.paused) Pal.text else Pal.soft)
        val r = Live.roughNow
        val k = Thresholds.sensitivityScale(s) * Thresholds.vehicle(s) / 0.95f
        stretchChip.visibility = if (Live.recording || Live.voicePrompt != null) View.VISIBLE else View.GONE
        val (txt, col) = when {
            Live.voicePrompt != null -> "🎤  ${Live.voicePrompt}" to Pal.accent
            r < 0.07f * k -> "This stretch: smooth" to Pal.ok; r < 0.13f * k -> "This stretch: rough" to Pal.amber; else -> "This stretch: very rough" to Pal.red }
        stretchChip.text = txt; stretchChip.setTextColor(col)
        todayChip.text = "Today  ${Live.todayJerks} jerks · ${Live.todayAlerts} alerts · ${Live.todayNew} new"
        reviewBadge.text = "${Live.pendingReview}"; reviewBadge.visibility = if (Live.pendingReview > 0) View.VISIBLE else View.GONE
        keepScreen()
    }

    private fun keepScreen() {
        val on = when (s.keepOn) {
            1 -> true; 2 -> false
            else -> {
                val i = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val plugged = (i?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
                plugged
            }
        }
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private val tick = object : Runnable {
        override fun run() {
            if (App.isNight() != nightWas) { recreate(); return }
            refresh(); App.main.postDelayed(this, 1000)
        }
    }

    override fun onResume() {
        super.onResume()
        Live.homeVisible = true
        App.startService()
        if (!Live.micReady && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) RecordingService.send(this, RecordingService.ACTION_MIC)
        Live.listen(liveL)
        App.main.removeCallbacks(tick); App.main.post(tick)
        refreshDock()
        if (Live.pendingReview == 0) Thread {
            val n = App.db.count("SELECT COUNT(*) FROM events WHERE status='pending'")
            App.main.post { Live.pendingReview = n; refresh() }
        }.start()
    }

    override fun onPause() {
        super.onPause()
        Live.homeVisible = false
        Live.unlisten(liveL)
        App.main.removeCallbacks(tick)
        if (editing) setEditing(false)
    }

    override fun onDestroy() { widgets.forEach { it.destroy() }; super.onDestroy() }

    @Deprecated("Launcher: Back does nothing on the home screen")
    override fun onBackPressed() { if (editing) setEditing(false) }

    private fun recordingMenu() {
        val items = arrayOf(if (Live.paused) "Resume recording" else "Pause recording", "End this drive", "Edit home layout", "Road sensing settings")
        dialog().setItems(items) { _, i ->
            when (i) {
                0 -> RecordingService.send(this, RecordingService.ACTION_PAUSE)
                1 -> RecordingService.send(this, RecordingService.ACTION_END)
                2 -> setEditing(true)
                3 -> startActivity(Intent(this, RoadSettingsActivity::class.java))
            }
        }.show()
    }

    // ---------------------------------------------------------------- dock

    private fun initDock() {
        if (s.dockInit) return
        val wanted = listOf("com.google.android.apps.maps", "com.google.android.dialer", "com.whatsapp", "com.google.android.apps.youtube.music", "com.spotify.music")
        s.dock = wanted.mapNotNull { packageManager.getLaunchIntentForPackage(it)?.component?.flattenToString() }.take(4)
        s.dockInit = true
    }

    private fun refreshDock() {
        if (!::dock.isInitialized) return
        dock.removeAllViews()
        for (key in s.dock) {
            val cn = ComponentName.unflattenFromString(key) ?: continue
            val ic = try { packageManager.getActivityIcon(cn) } catch (e: PackageManager.NameNotFoundException) { null } ?: continue
            val f = FrameLayout(this)
            f.addView(ImageView(this).apply { setImageDrawable(ic); setPadding(dp(4), dp(4), dp(4), dp(4)) }, FrameLayout.LayoutParams(dp(60), dp(60)))
            if (editing) f.addView(text("×", 14f).apply { gravity = Gravity.CENTER; background = rounded(0xFF3A4458.toInt(), dpf(13f)) },
                FrameLayout.LayoutParams(dp(26), dp(26), Gravity.TOP or Gravity.END))
            f.setOnClickListener { if (editing) { s.dock = s.dock - key; refreshDock() } else launchApp(this, cn) }
            f.setOnLongClickListener {
                dialog().setTitle("Remove from bottom bar?").setPositiveButton("Remove") { _, _ -> s.dock = s.dock - key; refreshDock() }.setNegativeButton("Cancel", null).show(); true
            }
            dock.addView(f, LinearLayout.LayoutParams(dp(66), dp(66)))
        }
        if (editing && s.dock.size < 8) dock.addView(text("+", 28f, Pal.accent).apply {
            gravity = Gravity.CENTER; background = rounded(0, dpf(16f), Pal.accent, dp(2), dpf(6f))
            setOnClickListener { startActivity(Intent(this@MainActivity, AppsActivity::class.java)) }
        }, LinearLayout.LayoutParams(dp(60), dp(60)))
    }

    // ---------------------------------------------------------------- permissions

    private fun askBasicPermissions() {
        val need = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            need += Manifest.permission.ACCESS_FINE_LOCATION; need += Manifest.permission.ACCESS_COARSE_LOCATION
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) need += Manifest.permission.POST_NOTIFICATIONS
        if (s.voiceHelper && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED && !s.sp.getBoolean("asked_mic", false)) { need += Manifest.permission.RECORD_AUDIO; s.put("asked_mic", true) }
        if (need.isNotEmpty()) requestPermissions(need.toTypedArray(), 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        App.startService(); RecordingService.send(this, RecordingService.ACTION_MIC)
    }

    companion object { const val REQ_WIDGET = 7 }
}
