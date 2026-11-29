package com.harsh.drivedeck

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** One detection: raw sensor graphs, the app's guess, and full label editing. */
class EventDetailActivity : Base() {
    private lateinit var e: Event
    private var passIds: List<Long> = emptyList()
    private var type = HazardType.BUMP
    private var severity = 1
    private var markings = 0
    private var learnFromThis = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        e = App.db.event(intent.getLongExtra("id", 0)) ?: return finish()
        type = e.type; severity = e.severity; markings = e.markings
        passIds = if (e.clusterId > 0) App.db.events("clusterId=?", arrayOf(e.clusterId.toString()), "t ASC").map { it.id } else listOf(e.id)
        build()
    }

    private fun build() {
        applyWindow(this)
        val df = SimpleDateFormat("d MMM, h:mm:ss a", Locale.getDefault())
        val root = col(0, 14) { setBackgroundColor(Pal.bg); setPadding(dp(20), dp(16), dp(20), dp(16)) }
        val idx = passIds.indexOf(e.id)
        root.addView(row(14) {
            addView(iconButton(R.drawable.ic_back, "Back", 44) { finish() })
            addView(col {
                addView(text("Event #${e.id} · ${HazardType.name(e.type)}", 22f, bold = true))
                addView(text("${df.format(Date(e.t))} · ${Geo.fmtCoord(e.lat, e.lon)} · ${e.speed.roundToInt()} km/h · ${if (e.source == "manual") "tagged by you" else "auto-detected"}", 14f, Pal.dim))
            }, lp(0, WRAP, 1f))
            if (passIds.size > 1) {
                addView(text("Pass", 14f, Pal.dim))
                addView(iconButton(R.drawable.ic_back, "Previous pass", 40) { go(idx - 1) })
                addView(text("${idx + 1} of ${passIds.size}", 16f, num = true))
                addView(iconButton(R.drawable.ic_back, "Next pass", 40) { go(idx + 1) }.apply { rotation = 180f })
            }
        })

        val body = row(14) { gravity = Gravity.TOP }
        // ---- sensor traces
        val traces = card(18) {
            addView(row { addView(label("Sensor data · 3 s before and after"), lp(0, WRAP, 1f)) })
            val w = EventWindow.load(EventWindow.file(e.id))
            if (w == null) {
                addView(text(if (e.source == "manual") "Tagged by hand: no sensor recording for this one." else "Sensor window not found.", 15f, Pal.dim).apply { setPadding(0, dp(30), 0, dp(30)) })
            } else {
                val box = col(0, 4) { background = rounded(Pal.bg, dpf(16f)); setPadding(dp(12), dp(10), dp(12), dp(10)) }
                fun series(name: String, data: FloatArray, color: Int, h: Int, zero: Boolean = true, editable: Boolean = false) {
                    box.addView(text(name, 12f, Pal.dim))
                    box.addView(TraceView(context).apply {
                        this.data = data; this.color = color; zeroLine = zero; spanStart = w.markStart; spanEnd = w.markEnd
                        editableSpan = editable
                        onSpanChanged = { a, b -> recompute(w, a, b) }
                    }, lp(MATCH, dp(h)))
                }
                series("Vertical (up/down) · g — drag the orange edges to adjust", w.vertical, Pal.accent, 120, editable = true)
                series("Forward / brake · g", w.forward, 0xFF7C8CFF.toInt(), 56)
                series("Pitch rate (gyro) · °/s", w.pitch, Pal.ok, 56)
                series("Speed · km/h", w.speed, Pal.amber, 40, zero = false)
                addView(box, lp(MATCH, 0, 1f).apply { topMargin = dp(10) })
            }
            addView(row(8) {
                for ((v, l) in listOf(
                    String.format(Locale.US, "+%.2f g", e.peakUp) to "peak up", String.format(Locale.US, "%.2f g", e.peakDown) to "peak down",
                    String.format(Locale.US, "%.2f s", e.duration) to "duration", "${e.peaks} hits" to "bursts",
                    "−${e.slowed.roundToInt()} km/h" to "slowed before")) {
                    addView(col { setPadding(dp(12), dp(10), dp(12), dp(10)); background = rounded(Pal.card2, dpf(14f)); addView(text(v, 18f, num = true)); addView(text(l, 12f, Pal.dim)) }, lp(0, WRAP, 1f))
                }
            }, lp(MATCH, WRAP).apply { topMargin = dp(10) })
        }
        body.addView(traces, LinearLayout.LayoutParams(0, MATCH, 1f))

        // ---- label editor
        val editor = col(0, 14) {
            if (e.source == "auto") {
                addView(label("App's guess"))
                for ((t, p) in listOf(HazardType.BUMP to e.pBump, HazardType.HOLE to e.pHole, HazardType.ROUGH to e.pRough)) {
                    addView(row(10) {
                        addView(text(HazardType.name(t), 14f), LinearLayout.LayoutParams(dp(120), WRAP))
                        addView(bar(p, hazardColor(t)), LinearLayout.LayoutParams(0, dp(8), 1f))
                        addView(text("${(p * 100).roundToInt()}%", 14f, num = true).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(dp(44), WRAP))
                    })
                }
            }
            addView(label("Label"))
            val chipsBox = FlowRow(context)
            fun renderChips() {
                chipsBox.removeAllViews()
                for (t in HazardType.all) chipsBox.addView(chip(HazardType.name(t), t == type, hazardColor(t)) { type = t; renderChips() })
            }
            renderChips()
            addView(chipsBox)
            addView(row(12) {
                addView(col { addView(label("Severity")); addView(segmented(listOf("Mild", "Medium", "Severe"), severity) { severity = it }) }, lp(0, WRAP, 1f))
                addView(col { addView(label("Markings")); addView(chooser(listOf("Unknown", "Marked", "Unmarked"), markings) { markings = it }) })
            })
            addView(row(12) {
                setPadding(dp(12), dp(12), dp(12), dp(12)); background = rounded(Pal.card2, dpf(16f))
                addView(icon(R.drawable.ic_pin, 36, Pal.accent))
                val c = App.db.cluster(e.clusterId)
                addView(col { addView(text("Position", 15f)); addView(text(if (c != null) "Average of ${c.hits} passes · ±${c.acc.roundToInt()} m" else "This detection only", 13f, Pal.dim)) }, lp(0, WRAP, 1f))
                if (c != null) addView(pill("Move pin", 1, 40) { startActivity(Intent(this@EventDetailActivity, RoadMapActivity::class.java).putExtra("pick_cluster", c.id)) })
            })
            if (e.source == "auto") addView(CheckBox(context).apply {
                text = "Use my correction to improve auto-detection"; setTextColor(Pal.soft); isChecked = true
                buttonTintList = android.content.res.ColorStateList.valueOf(Pal.accent); setOnCheckedChangeListener { _, b -> learnFromThis = b }
            })
            addView(View(context), lp(MATCH, 0, 1f))
            addView(pill("Confirm label", 0) { confirm() })
            addView(row(8) {
                addView(pill("Not a hazard", 1, 48) { if (learnFromThis) Clusterer.review(e, null) else { e.status = "rejected"; App.db.updateEvent(e) }; toast("Marked: not a hazard"); finish() }, lp(0, WRAP, 1f))
                addView(pill("Fixed now", 1, 48) { App.db.cluster(e.clusterId)?.let { it.state = "removed"; App.db.updateCluster(it) }; toast("Marked fixed"); finish() }, lp(0, WRAP, 1f))
                addView(pill("Delete", 4, 48) { App.db.deleteEvent(e.id); EventWindow.file(e.id).delete(); toast("Deleted"); finish() }, lp(0, WRAP, 1f))
            })
            if (e.clusterId > 0) addView(pill("Open the whole cluster", 2, 46) { startActivity(Intent(this@EventDetailActivity, ClusterDetailActivity::class.java).putExtra("id", e.clusterId)) })
        }
        body.addView(card(18) { addView(ScrollView(context).apply { isFillViewport = true; addView(editor) }, lp(MATCH, MATCH)) }, LinearLayout.LayoutParams(dp(420), MATCH))
        root.addView(body, lp(MATCH, 0, 1f))
        setContentView(root)
    }

    private fun recompute(w: EventWindow, a: Int, b: Int) {
        var up = 0f; var dn = 0f
        for (i in a..b.coerceAtMost(w.vertical.size - 1)) { up = maxOf(up, w.vertical[i]); dn = minOf(dn, w.vertical[i]) }
        e.peakUp = up; e.peakDown = dn; e.duration = (b - a) / w.rate.toFloat()
        App.db.updateEvent(e)
        Thread { EventWindow(w.rate, w.vertical, w.forward, w.pitch, w.speed, a, b).save(EventWindow.file(e.id)) }.start()
        toast("Event window updated")
    }

    private fun confirm() {
        e.severity = severity; e.markings = markings
        if (learnFromThis) Clusterer.review(e, type) else { e.type = type; e.status = "confirmed"; App.db.updateEvent(e) }
        App.db.cluster(e.clusterId)?.let { c ->
            c.markings = markings; if (e.source == "manual" || c.hits <= 2) c.userType = type
            c.severity = severity; Clusterer.updateState(c); App.db.updateCluster(c)
        }
        toast("Saved"); finish()
    }

    private fun go(i: Int) {
        val id = passIds.getOrNull(i) ?: return
        startActivity(Intent(this, EventDetailActivity::class.java).putExtra("id", id)); finish()
    }
}

/** Wrapping row of chips. */
class FlowRow(ctx: android.content.Context) : android.view.ViewGroup(ctx) {
    private val gap = ctx.dp(8)
    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val maxW = MeasureSpec.getSize(wSpec); var x = 0; var y = 0; var rowH = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i); c.measure(MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST), MeasureSpec.UNSPECIFIED)
            if (x + c.measuredWidth > maxW && x > 0) { x = 0; y += rowH + gap; rowH = 0 }
            x += c.measuredWidth + gap; rowH = maxOf(rowH, c.measuredHeight)
        }
        setMeasuredDimension(maxW, y + rowH)
    }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val maxW = r - l; var x = 0; var y = 0; var rowH = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (x + c.measuredWidth > maxW && x > 0) { x = 0; y += rowH + gap; rowH = 0 }
            c.layout(x, y, x + c.measuredWidth, y + c.measuredHeight); x += c.measuredWidth + gap; rowH = maxOf(rowH, c.measuredHeight)
        }
    }
}
