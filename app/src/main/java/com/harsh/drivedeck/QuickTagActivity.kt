package com.harsh.drivedeck

import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView

/** One-tap road tagging. Tapping a hazard type saves immediately; closes itself after 8 s. */
class QuickTagActivity : Base() {
    private var where = 0          // 0 jerk just felt, 1 right here, 2 ahead
    private var severity = 1
    private var remaining = 8
    private lateinit var countdown: TextView
    private val whereViews = mutableListOf<View>()
    private val sevViews = mutableListOf<TextView>()
    private var guess: String? = null
    // optional: tagging a moment from drive replay
    private var atLat = 0.0; private var atLon = 0.0; private var atT = 0L; private var atDrive = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        atLat = intent.getDoubleExtra("lat", 0.0); atLon = intent.getDoubleExtra("lon", 0.0)
        atT = intent.getLongExtra("t", 0L); atDrive = intent.getLongExtra("drive", 0L)
        val recentJerk = System.currentTimeMillis() - Live.lastJerkAt < 30_000 && Live.lastJerkEventId > 0
        if (atT > 0) where = 1 else if (!recentJerk) where = 1
        if (recentJerk && atT == 0L) guess = App.db.event(Live.lastJerkEventId)?.autoType
        build(recentJerk)
        tick.run()
    }

    private fun build(recentJerk: Boolean) {
        applyWindow(this)
        val root = col(0, 16) { setBackgroundColor(0xFF06080C.toInt()); setPadding(dp(24), dp(20), dp(24), dp(20)) }
        countdown = text("", 16f, Pal.dim)
        root.addView(row(16) {
            addView(text(if (atT > 0) "Tag this moment" else "Tag the road", 28f, bold = true))
            addView(countdown, lp(0, WRAP, 1f))
            addView(pill("Say it", 2, 56, R.drawable.ic_mic) { voice() })
            addView(pill("Cancel", 2, 56) { finish() })
        })

        // where
        if (atT == 0L) root.addView(card(14) {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(label("Attach to"), LinearLayout.LayoutParams(dp(130), WRAP))
            val opts = listOf(
                Triple("The jerk I just felt", if (recentJerk) "${(System.currentTimeMillis() - Live.lastJerkAt) / 1000} s ago" else "none in the last 30 s", recentJerk),
                Triple("Right here", "current GPS spot", true),
                Triple("Ahead, I can see it", "placed 50 m ahead", true))
            opts.forEachIndexed { i, (t, sub, enabled) ->
                val v = col { setPadding(dp(18), dp(10), dp(18), dp(10)); addView(text(t, 16f, bold = true)); addView(text(sub, 13f, Pal.dim)); alpha = if (enabled) 1f else 0.4f }
                v.setOnClickListener { if (enabled) { where = i; renderWhere() } }
                whereViews += v
                addView(v, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(10) })
            }
            addView(TraceMini(this@QuickTagActivity), LinearLayout.LayoutParams(0, dp(64), 1f))
        })
        renderWhere()

        // what
        val grid = GridLayout(this).apply { columnCount = 4 }
        for (t in HazardType.all) {
            val isGuess = t == guess
            val cell = col(0, 10) {
                gravity = Gravity.CENTER
                ripple(if (isGuess) Pal.warnBg else Pal.card, dpf(24f), if (isGuess) Pal.warn else 0, if (isGuess) dp(3) else 0)
                addView(icon(hazardIcon(t), 60, hazardColor(t)))
                addView(text(HazardType.name(t), 21f, bold = true).apply { gravity = Gravity.CENTER })
                if (isGuess) addView(text("app's guess", 14f, Pal.warnText))
                isClickable = true
                setOnClickListener { save(t) }
            }
            grid.addView(cell, GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED, 1f), GridLayout.spec(GridLayout.UNDEFINED, 1f)).apply {
                width = 0; height = 0; setMargins(dp(7), dp(7), dp(7), dp(7))
            })
        }
        grid.rowCount = 2
        root.addView(grid, lp(MATCH, 0, 1f))

        // severity
        root.addView(card(10) {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(24), dp(10), dp(12), dp(10))
            addView(label("How bad"), LinearLayout.LayoutParams(dp(120), WRAP))
            listOf("Mild", "Medium", "Severe").forEachIndexed { i, s ->
                val tv = text(s, 17f).apply { gravity = Gravity.CENTER; setOnClickListener { severity = i; renderSev() } }
                sevViews += tv
                addView(tv, LinearLayout.LayoutParams(dp(150), dp(60)).apply { marginEnd = dp(10) })
            }
            addView(text("Tap a type to save · edit later in Review", 14f, Pal.dim).apply { gravity = Gravity.CENTER }, lp(0, WRAP, 1f))
        })
        renderSev()
        setContentView(root)
    }

    private fun renderWhere() { whereViews.forEachIndexed { i, v -> v.background = if (i == where) rounded(Pal.accentTint, dpf(18f), Pal.accent, dp(2)) else rounded(0, dpf(18f), Pal.border, dp(1)) } }
    private fun renderSev() { sevViews.forEachIndexed { i, v -> v.background = if (i == severity) rounded(Pal.accentTint, dpf(18f), Pal.accent, dp(2)) else rounded(0, dpf(18f), Pal.border, dp(1)); v.setTextColor(if (i == severity) Pal.accent else Pal.text) } }

    private fun save(type: String) {
        if (atT > 0) {
            val e = Event(driveId = atDrive, t = atT, lat = atLat, lon = atLon, acc = 8f, type = type, autoType = type, severity = severity, source = "manual", status = "confirmed")
            App.db.insertEvent(e); Clusterer.add(e, atDrive)
            toast("${HazardType.name(type)} tagged"); finish(); return
        }
        val svc = RecordingService.instance
        val c = svc?.manualTag(type, severity, where)
        if (c == null && svc == null) {
            // service not running: store directly at last known position
            if (Live.lat != 0.0) {
                val e = Event(t = System.currentTimeMillis(), lat = Live.lat, lon = Live.lon, acc = 10f, bearing = Live.heading, type = type, autoType = type, severity = severity, source = "manual", status = "confirmed")
                App.db.insertEvent(e); Clusterer.add(e, 0)
            } else { toast("No location yet"); finish(); return }
        }
        toast("${HazardType.name(type)} tagged")
        finish()
    }

    private fun voice() {
        remaining = 30
        try {
            startActivityForResult(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PROMPT, "Say: speed breaker, pothole, bad patch…"), 5)
        } catch (e: Exception) { toast("Voice input isn't available on this tablet") }
    }

    @Deprecated("Deprecated in Android")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val said = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.lowercase() ?: return
        if ("severe" in said || "deep" in said || "big" in said) severity = 2 else if ("mild" in said || "small" in said) severity = 0
        val t = when {
            "breaker" in said || "bump" in said || "hump" in said || "brake" in said -> HazardType.BUMP
            "hole" in said || "pot" in said -> HazardType.HOLE
            "patch" in said || "rough" in said || "bad" in said || "broken" in said -> HazardType.ROUGH
            "rumble" in said || "strip" in said -> HazardType.RUMBLE
            "water" in said || "flood" in said -> HazardType.WATER
            "work" in said || "construction" in said || "digging" in said -> HazardType.WORK
            "rail" in said || "train" in said || "crossing" in said -> HazardType.RAIL
            else -> null
        }
        if (t != null) save(t) else toast("Didn't catch that: \"$said\"")
    }

    private val tick = object : Runnable {
        override fun run() {
            if (isFinishing) return
            countdown.text = "One tap is enough. Closes by itself in $remaining s"
            if (remaining-- <= 0) { finish(); return }
            App.main.postDelayed(this, 1000)
        }
    }

    override fun onDestroy() { App.main.removeCallbacks(tick); super.onDestroy() }
    override fun onUserInteraction() { super.onUserInteraction(); if (remaining < 8) remaining = 8 }
}

/** Last 10 s of vertical jerk, from the live trace. */
class TraceMini(ctx: android.content.Context) : FrameLayout(ctx) {
    private val t = TraceView(ctx)
    init {
        background = rounded(Pal.bg, ctx.dpf(14f)); setPadding(ctx.dp(6), ctx.dp(6), ctx.dp(6), ctx.dp(6))
        addView(t); addView(ctx.text("last 10 s", 11f, Pal.dim), LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.END))
        t.color = 0xFF9AA3B5.toInt()
        t.data = Live.traceSnapshot()
    }
}
