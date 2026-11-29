package com.harsh.drivedeck

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Review auto-detections: ✓ correct, Edit, ✗ not a hazard. Every answer trains the detector. */
class ReviewActivity : Base() {
    private lateinit var list: LinearLayout
    private lateinit var learn: LinearLayout
    private var filter = 0
    private val filters = listOf("Needs review", "Low confidence", "My quick tags", "Reviewed", "Ignored", "Below sensitivity")
    private lateinit var chips: LinearLayout
    private val df = SimpleDateFormat("d MMM · h:mm a", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyWindow(this)
        val root = row(16) { setBackgroundColor(Pal.bg); setPadding(dp(20), dp(20), dp(20), dp(20)); gravity = Gravity.TOP }
        val main = col(0, 12)
        main.addView(row(14) {
            addView(iconButton(R.drawable.ic_back, "Back", 44) { finish() })
            addView(text("Review detections", 24f, bold = true))
            addView(text("Best done when parked", 14f, Pal.dim), lp(0, WRAP, 1f))
            addView(pill("Accept all above 85%", 1, 48) { acceptHigh() })
        })
        chips = row(8)
        main.addView(chips)
        list = col(0, 10)
        main.addView(ScrollView(this).apply { addView(list) }, lp(MATCH, 0, 1f))
        root.addView(main, LinearLayout.LayoutParams(0, MATCH, 1f))
        learn = card(20) { }
        root.addView(learn, LinearLayout.LayoutParams(dp(300), MATCH))
        setContentView(root)
    }

    override fun onResume() { super.onResume(); render() }

    private fun query(): List<Event> = when (filter) {
        0 -> App.db.events("status='pending'")
        1 -> App.db.events("status='pending' AND source='auto'").filter { it.confidence < 0.7f }
        2 -> App.db.events("source IN ('manual','voice')")
        3 -> App.db.events("status IN ('confirmed','rejected') AND source IN ('auto','voice')")
        4 -> App.db.events("status='ignored'")
        else -> App.db.events("status='filtered'")
    }

    private fun render() {
        chips.removeAllViews()
        val counts = listOf(
            App.db.count("SELECT COUNT(*) FROM events WHERE status='pending'"),
            App.db.events("status='pending' AND source='auto'").count { it.confidence < 0.7f },
            App.db.count("SELECT COUNT(*) FROM events WHERE source='manual'"),
            -1,
            App.db.count("SELECT COUNT(*) FROM events WHERE status='ignored'"),
            App.db.count("SELECT COUNT(*) FROM events WHERE status='filtered'"))
        filters.forEachIndexed { i, f -> chips.addView(chip(if (counts[i] >= 0) "$f · ${counts[i]}" else f, i == filter) { filter = i; render() }) }
        Live.pendingReview = counts[0]
        list.removeAllViews()
        val evs = query()
        if (evs.isEmpty()) list.addView(text(if (filter == 0) "All caught up. New jerks show up here after a drive." else "Nothing here.", 16f, Pal.dim).apply { setPadding(0, dp(30), 0, 0) })
        for (e in evs.take(150)) list.addView(rowFor(e))
        renderLearn()
    }

    private fun rowFor(e: Event): View = row(14) {
        setPadding(dp(16), dp(10), dp(12), dp(10)); background = rounded(Pal.card, dpf(20f)); minimumHeight = dp(88)
        addView(View(context).apply { background = rounded(hazardColor(e.type), dpf(6f)) }, LinearLayout.LayoutParams(dp(12), dp(52)))
        val tv = TraceView(context).apply { color = Pal.accent }
        Thread { val w = EventWindow.load(EventWindow.file(e.id)); App.main.post { if (w != null) { tv.data = w.vertical; tv.spanStart = w.markStart; tv.spanEnd = w.markEnd } } }.start()
        addView(FrameLayout(context).apply { background = rounded(Pal.bg, dpf(10f)); setPadding(dp(4), dp(4), dp(4), dp(4)); addView(tv) }, LinearLayout.LayoutParams(dp(150), dp(52)))
        addView(col {
            addView(text("${if (e.source == "manual") "Your tag: " else if (e.source == "voice") "★ Your voice: " else ""}${HazardType.name(e.type)} · ${severityName(e.severity)}", 17f, lines = 1))
            addView(text("${df.format(Date(e.t))} · ${e.speed.roundToInt()} km/h${e.reason?.let { " · ignored: $it" } ?: ""}", 13f, Pal.dim, lines = 1))
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
        addView(col {
            addView(text(if (e.source == "manual") "manual" else "${(e.confidence * 100).roundToInt()}%", 18f, num = true))
            addView(text(if (e.status == "pending") "confidence" else e.status, 12f, Pal.dim))
        }, LinearLayout.LayoutParams(dp(90), WRAP))
        if (e.status == "pending" || e.status == "ignored") {
            addView(iconButton(R.drawable.ic_check, "Correct", 56, Pal.okBg, Pal.ok) { Clusterer.review(e, e.type); if (e.status == "ignored") App.db.cluster(e.clusterId) ?: Clusterer.add(e, e.driveId); render() })
        }
        addView(pill("Edit", 2, 56) { startActivity(Intent(this@ReviewActivity, EventDetailActivity::class.java).putExtra("id", e.id)) })
        if (e.status == "pending") addView(iconButton(R.drawable.ic_close, "Not a hazard", 56, 0xFF2A1A1A.toInt(), 0xFFFF8A8A.toInt()) { Clusterer.review(e, null); render() })
    }

    private fun acceptHigh() {
        val evs = App.db.events("status='pending' AND source='auto'").filter { it.confidence >= 0.85f }
        evs.forEach { Clusterer.review(it, it.type) }
        toast("Accepted ${evs.size}"); render()
    }

    private fun renderLearn() {
        learn.removeAllViews()
        learn.addView(label("How well it knows your car"))
        val reviewed = App.db.count("SELECT COUNT(*) FROM events WHERE source='auto' AND status IN ('confirmed','rejected')")
        learn.addView(text("Based on $reviewed events you reviewed. Each correction tunes the thresholds for your car and tablet mount.", 14f, Pal.soft).apply { setPadding(0, dp(12), 0, dp(12)) })
        for (t in listOf(HazardType.BUMP, HazardType.HOLE, HazardType.ROUGH)) {
            val (acc, n) = App.learner.accuracy(t)
            learn.addView(row { addView(text(mapOf(HazardType.BUMP to "Speed breakers", HazardType.HOLE to "Potholes", HazardType.ROUGH to "Bad patches")[t] ?: t, 15f), lp(0, WRAP, 1f)); addView(text(if (n == 0) "—" else "${(acc * 100).roundToInt()}%", 15f, num = true)) })
            learn.addView(bar(if (n == 0) 0f else acc, if (acc >= 0.8f) Pal.ok else Pal.amber), lp(MATCH, dp(8)).apply { topMargin = dp(6); bottomMargin = dp(14) })
        }
        val tune = App.settings.autoTuned
        learn.addView(divider())
        learn.addView(text(if (tune > 0) "Detection threshold auto-tuned ×${String.format(Locale.US, "%.2f", tune)} from your answers." else "After ~5 confirmations and 3 rejections the threshold tunes itself.", 14f, Pal.soft).apply { setPadding(0, dp(12), 0, 0) })
        learn.addView(View(this), lp(MATCH, 0, 1f))
        learn.addView(pill("Detection settings", 1) { startActivity(Intent(this, RoadSettingsActivity::class.java)) })
    }
}
