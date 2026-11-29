package com.harsh.drivedeck

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import kotlin.math.max
import kotlin.math.roundToInt

data class WidgetInfo(val type: String, val name: String, val desc: String, val category: String, val w: Int, val h: Int, val obd: Boolean = false)

object WidgetCatalog {
    val all = listOf(
        WidgetInfo("next_hazard", "Next hazard", "Big countdown + Still there / Not there", "Road alerts", 5, 6),
        WidgetInfo("road_ahead", "Road ahead", "Next 0.5–3 km of hazards", "Road alerts", 3, 6),
        WidgetInfo("map", "Road map", "Road quality + hazard pins", "Road alerts", 4, 4),
        WidgetInfo("today", "Today on the road", "Jerks, alerts, new hazards", "Road alerts", 4, 2),
        WidgetInfo("road_score", "Road score", "How rough this stretch is", "Road alerts", 3, 2),
        WidgetInfo("tag_button", "Big tag button", "Extra one anywhere you like", "Road alerts", 3, 2),
        WidgetInfo("engine", "Engine panel", "2–8 readings of your choice", "Engine · OBD-II", 4, 3, true),
        WidgetInfo("gauge", "Single gauge", "One reading as a dial", "Engine · OBD-II", 3, 3, true),
        WidgetInfo("speed", "Speedometer", "Dial, GPS or OBD speed", "Driving", 4, 5),
        WidgetInfo("clock", "Clock", "Time and date", "Time, weather, music", 3, 2),
        WidgetInfo("now_playing", "Now playing", "Any music app", "Time, weather, music", 5, 2),
        WidgetInfo("shortcuts", "App shortcuts", "1–6 big app buttons", "Apps & shortcuts", 4, 2)
    )
    fun info(t: String) = all.firstOrNull { it.type == t } ?: all[0]
}

abstract class HomeWidget(val a: Activity, val spec: WidgetSpec) {
    abstract val view: View
    open fun refresh() {}
    open fun destroy() {}
    /** Show this widget's settings; call onDone() after changing spec.opts. */
    open fun settings(onDone: () -> Unit) { a.toast("Nothing to set up for this widget") }

    companion object {
        fun create(a: Activity, s: WidgetSpec): HomeWidget = when (s.type) {
            "next_hazard" -> NextHazardWidget(a, s)
            "road_ahead" -> RoadAheadWidget(a, s)
            "map" -> MapWidget(a, s)
            "engine" -> EngineWidget(a, s)
            "gauge" -> GaugeWidget(a, s)
            "today" -> TodayWidget(a, s)
            "road_score" -> RoadScoreWidget(a, s)
            "tag_button" -> TagWidget(a, s)
            "speed" -> SpeedWidget(a, s)
            "clock" -> ClockWidget(a, s)
            "now_playing" -> NowPlayingWidget(a, s)
            "shortcuts" -> ShortcutsWidget(a, s)
            else -> TodayWidget(a, s)
        }
    }
}

// ------------------------------------------------------------------ next hazard

class NextHazardWidget(a: Activity, s: WidgetSpec) : HomeWidget(a, s) {
    private val title = a.text("", 34f, bold = true, lines = 1)
    private val sub = a.text("", 17f, Pal.dim, lines = 1)
    private val dist = a.text("", 110f, Pal.warnText, num = true).apply { includeFontPadding = false }
    private val unit = a.text("m", 30f, Pal.warnText)
    private val speedNow = a.text("", 30f, num = true)
    private val slow = a.text("", 15f, Pal.dim)
    private val iconBox = FrameLayout(a)
    private val iconV = ImageView(a)
    private val head = a.label("Next hazard")
    private val barFill = View(a)
    private val bar = FrameLayout(a)
    private val buttons = a.row(12)
    private val second = a.text("", 15f, Pal.soft, lines = 1)
    private var showingId = 0L

    override val view: View = a.col(0, 14) {
        setPadding(a.dp(26), a.dp(22), a.dp(26), a.dp(22))
        addView(a.row { addView(head, lp(0, WRAP, 1f)); addView(a.text(if (App.settings.alertStyle >= 2) "voice alert at ${App.settings.alertDistance} m ✓" else "", 14f, Pal.warnText)) })
        iconBox.addView(iconV, FrameLayout.LayoutParams(a.dp(64), a.dp(64), Gravity.CENTER))
        addView(a.row(20) {
            addView(iconBox, LinearLayout.LayoutParams(a.dp(104), a.dp(104)))
            addView(a.col { addView(title); addView(sub) }, lp(0, WRAP, 1f))
        })
        addView(a.row(12) {
            gravity = Gravity.BOTTOM
            addView(dist); addView(unit.apply { setPadding(0, 0, 0, a.dp(14)) })
            addView(View(a), lp(0, 1, 1f))
            addView(a.col { gravity = Gravity.END; addView(a.text("you're at", 14f, Pal.dim)); addView(speedNow); addView(slow) })
        })
        bar.background = rounded(0x33FF8A3D, a.dpf(6f)); barFill.background = rounded(Pal.warn, a.dpf(6f))
        bar.addView(barFill, FrameLayout.LayoutParams(0, MATCH))
        addView(bar, lp(MATCH, a.dp(12)))
        addView(second)
        addView(View(a), lp(MATCH, 0, 1f))
        buttons.addView(a.pill("Not there", 4, 64) { feedback(false) }, lp(0, a.dp(64), 1f))
        buttons.addView(a.pill("Still there ✓", 3, 64) { feedback(true) }, lp(0, a.dp(64), 1f))
        addView(buttons)
    }

    private fun feedback(still: Boolean) {
        if (showingId == 0L) return
        RecordingService.instance?.feedback(showingId, still)
        a.toast(if (still) "Thanks, confirmed" else "Noted, it may be gone")
    }

    override fun refresh() {
        val o = spec.opts
        val alert = Live.activeAlert
        val next = alert ?: Live.ahead.firstOrNull()
        buttons.visibility = if (o.optBoolean("buttons", true) && next != null) View.VISIBLE else View.GONE
        if (next == null) {
            showingId = 0
            view.background = rounded(Pal.card, a.dpf(24f))
            head.text = "ROAD AHEAD"
            iconBox.background = rounded(Pal.okBg, a.dpf(28f)); iconV.setImageResource(R.drawable.ic_check); iconV.setColorFilter(Pal.ok)
            title.text = if (Live.recording) "Road looks clear" else "Ready"
            sub.text = when {
                !Live.hasFix -> "Waiting for GPS…"
                !Live.recording -> "Recording starts when you drive"
                else -> "No known hazards in the next 1.5 km"
            }
            dist.text = ""; unit.text = ""; slow.text = ""; second.text = ""
            speedNow.text = "${Live.speedKmh.roundToInt()} km/h"
            bar.visibility = View.INVISIBLE
            return
        }
        val c = next.cluster
        showingId = c.id
        val near = alert != null
        view.background = if (near) rounded(Pal.warnBg, a.dpf(24f), Pal.warn, a.dp(2)) else rounded(Pal.card, a.dpf(24f))
        head.text = if (near) "NEXT HAZARD" else "COMING UP"
        head.setTextColor(if (near) Pal.warnText else Pal.dim)
        iconBox.background = rounded(hazardColor(c.type), a.dpf(28f)); iconV.setImageResource(hazardIcon(c.type))
        iconV.setColorFilter(if (c.type == HazardType.BUMP) Pal.onWarn else 0xFFFFFFFF.toInt())
        title.text = if (near) AlertFx.title(c.type, Live.alertCount) else HazardType.name(c.type)
        val mark = when (c.markings) { 1 -> "Marked · "; 2 -> "Unmarked · "; else -> "" }
        sub.text = if (c.mine) "★ Marked by you · ${mark}${severityName(c.severity)}" else "$mark${severityName(c.severity)} · seen ${c.hits}× · ${(c.confidence * 100).roundToInt()}% sure"
        val m = max(0.0, next.along)
        if (m < 1000) { dist.text = "${(m / 10).roundToInt() * 10}"; unit.text = "m" } else { dist.text = String.format(java.util.Locale.US, "%.1f", m / 1000); unit.text = "km" }
        dist.setTextColor(if (near) Pal.warnText else Pal.text); unit.setTextColor(if (near) Pal.warnText else Pal.text)
        speedNow.text = "${Live.speedKmh.roundToInt()} km/h"
        val target = when (c.type) { HazardType.BUMP -> 20; HazardType.HOLE -> 25; HazardType.RAIL -> 20; else -> 30 }
        slow.text = if (o.optBoolean("slow", true) && Live.speedKmh > target + 5) "slow to ~$target" else ""
        bar.visibility = if (near) View.VISIBLE else View.INVISIBLE
        val alertD = AlertFx.distance(c.type, App.settings, Live.speedKmh)
        bar.post { barFill.layoutParams = FrameLayout.LayoutParams((bar.width * (1 - m / alertD).coerceIn(0.0, 1.0)).toInt(), MATCH); barFill.requestLayout() }
        val nx = Live.ahead.firstOrNull { it.cluster.id != c.id }
        second.text = if (o.optBoolean("second", false) && nx != null) "Then: ${HazardType.name(nx.cluster.type)} in ${fmtDist(nx.along)}" else ""
    }

    override fun settings(onDone: () -> Unit) {
        val o = spec.opts
        val keys = arrayOf("slow", "buttons", "second")
        val labels = arrayOf("Speed to slow down to", "Still there / Not there buttons", "Second hazard below")
        val checked = booleanArrayOf(o.optBoolean("slow", true), o.optBoolean("buttons", true), o.optBoolean("second", false))
        a.dialog().setTitle("Next hazard").setMultiChoiceItems(labels, checked) { _, i, b -> o.put(keys[i], b) }
            .setPositiveButton("Done") { _, _ -> onDone() }.show()
    }
}

// ------------------------------------------------------------------ road ahead

class RoadAheadView(ctx: Context) : View(ctx) {
    var range = 1500.0
    var items: List<Ahead> = emptyList(); set(v) { field = v; invalidate() }
    private val road = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1A202C.toInt() }
    private val dash = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF3A4458.toInt(); strokeWidth = ctx.dpf(3f); pathEffect = android.graphics.DashPathEffect(floatArrayOf(ctx.dpf(16f), ctx.dpf(14f)), 0f) }
    private val box = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF2F4F8.toInt(); textSize = ctx.dpf(15f) }
    private val num = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = ctx.dpf(19f); typeface = Pal.numFont; textAlign = Paint.Align.RIGHT }
    private val you = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF29D3F5.toInt() }
    private val icons = HashMap<String, android.graphics.drawable.Drawable>()

    /** distance -> y, compressed so near hazards get more room */
    private fun yFor(d: Double): Float {
        val f = Math.sqrt((d / range).coerceIn(0.0, 1.0))
        val bottom = height - context.dpf(60f); val top = context.dpf(20f)
        return (bottom - (bottom - top) * f).toFloat()
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        c.drawColor(Pal.bg)
        val p = Path().apply { moveTo(w * 0.41f, 0f); lineTo(w * 0.59f, 0f); lineTo(w * 0.86f, h); lineTo(w * 0.14f, h); close() }
        c.drawPath(p, road)
        c.drawLine(w / 2, context.dpf(10f), w / 2, h - context.dpf(10f), dash)
        val s = context.dpf(1f)
        var lastY = Float.MAX_VALUE
        for (a in items.take(6)) {
            var y = yFor(a.along)
            if (lastY - y < 44 * s) y = lastY - 44 * s
            if (y < 0) break
            lastY = y
            val near = a.along < 150
            val size = (if (near) 40 else 34) * s
            box.color = hazardColor(a.cluster.type)
            c.drawRoundRect(12 * s, y - size / 2, 12 * s + size, y + size / 2, 11 * s, 11 * s, box)
            val d = icons.getOrPut(a.cluster.type) { context.getDrawable(hazardIcon(a.cluster.type))!!.mutate() }
            d.setTint(if (a.cluster.type == HazardType.BUMP) Pal.onWarn else 0xFFFFFFFF.toInt())
            val ip = (size * 0.22f).toInt()
            d.setBounds((12 * s + ip).toInt(), (y - size / 2 + ip).toInt(), (12 * s + size - ip).toInt(), (y + size / 2 - ip).toInt()); d.draw(c)
            txt.textSize = (if (near) 15 else 14) * s
            txt.typeface = if (near) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            c.drawText(HazardType.name(a.cluster.type), 12 * s + size + 10 * s, y + 5 * s, txt)
            num.color = if (near) Pal.warnText else 0xFFC9CFDB.toInt()
            c.drawText(fmtDist(a.along), w - 12 * s, y + 6 * s, num)
        }
        if (items.isEmpty()) { txt.textSize = 14 * s; txt.typeface = Typeface.DEFAULT; txt.color = 0xFF9AA3B5.toInt(); c.drawText("Nothing known ahead", 14 * s, h / 2, txt); txt.color = 0xFFF2F4F8.toInt() }
        // you
        val cx = w / 2; val cy = h - 30 * s
        c.drawCircle(cx, cy, 20 * s, you)
        box.color = Pal.bg
        val arrow = Path().apply { moveTo(cx, cy - 10 * s); lineTo(cx + 8 * s, cy + 9 * s); lineTo(cx, cy + 5 * s); lineTo(cx - 8 * s, cy + 9 * s); close() }
        c.drawPath(arrow, box)
    }
}

class RoadAheadWidget(a: Activity, s: WidgetSpec) : HomeWidget(a, s) {
    private val rv = RoadAheadView(a)
    private val rangeLabel = a.text("", 14f, Pal.dim)
    override val view: View = a.card(18) {
        addView(a.row { addView(a.label("Road ahead"), lp(0, WRAP, 1f)); addView(rangeLabel) })
        addView(FrameLayout(a).apply { background = rounded(Pal.bg, a.dpf(18f)); clipToOutline = true; addView(rv) }, lp(MATCH, 0, 1f).apply { topMargin = a.dp(10) })
    }
    override fun refresh() {
        rv.range = spec.opts.optDouble("range", 1500.0)
        rangeLabel.text = "next ${fmtDist(rv.range)}"
        rv.items = Live.ahead.filter { it.along <= rv.range }
    }
    override fun settings(onDone: () -> Unit) {
        val opts = listOf(500.0, 1000.0, 1500.0, 3000.0)
        a.dialog().setTitle("Look ahead").setItems(opts.map { fmtDist(it) }.toTypedArray()) { _, i -> spec.opts.put("range", opts[i]); onDone() }.show()
    }
}

// ------------------------------------------------------------------ map

class MapWidget(a: Activity, s: WidgetSpec) : HomeWidget(a, s) {
    private val map = TileMapView(a).apply { interactive = false; zoom = 16.5 }
    private var lastLoad = 0L
    override val view: View = FrameLayout(a).apply {
        background = rounded(0xFF0E131B.toInt(), a.dpf(24f)); clipToOutline = true
        addView(map)
        addView(a.text("Road map", 13f).apply { setPadding(a.dp(12), a.dp(7), a.dp(12), a.dp(7)); background = rounded(0xEB151A24.toInt(), a.dpf(17f)) },
            FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.START).apply { setMargins(a.dp(10), a.dp(10), 0, 0) })
        isClickable = true
        setOnClickListener { a.startActivity(Intent(a, RoadMapActivity::class.java)) }
    }
    override fun refresh() {
        map.zoom = spec.opts.optDouble("zoom", 16.5)
        map.headingUp = App.settings.headingUp
        if (Live.lat != 0.0) map.setYou(Live.lat, Live.lon, Live.heading, Live.acc)
        val now = System.currentTimeMillis()
        if (now - lastLoad > 15_000 && Live.lat != 0.0) {
            lastLoad = now
            val lat = Live.lat; val lon = Live.lon
            Thread {
                val dLat = Geo.latSpan(2000.0); val dLon = Geo.lonSpan(lat, 2000.0)
                val lines = TileMapView.qualityLines(lat - dLat, lat + dLat, lon - dLon, lon + dLon)
                val pins = App.db.clustersNear(lat, lon, 2000.0).filter { it.state != "fading" }.map { MapPin(it.id, it.lat, it.lon, it.type, it.state == "candidate" && !it.mine, mine = it.mine) }
                App.main.post { map.lines = lines; map.pins = pins }
            }.start()
        }
    }
    override fun settings(onDone: () -> Unit) {
        val z = listOf("Close (street)" to 17.5, "Medium" to 16.5, "Wide (area)" to 15.0)
        a.dialog().setTitle("Map zoom").setItems(z.map { it.first }.toTypedArray()) { _, i -> spec.opts.put("zoom", z[i].second); onDone() }.show()
    }
}

// ------------------------------------------------------------------ engine

object ObdReadings {
    data class R(val key: String, val label: String, val unit: String, val min: Float, val max: Float, val warnAbove: Float?, val warnBelow: Float?)
    val all = listOf(
        R("rpm", "RPM", "", 0f, 7000f, 5000f, null),
        R("coolant", "Coolant", "°C", 40f, 130f, 105f, null),
        R("volts", "Battery", "V", 10f, 16f, 15f, 12f),
        R("load", "Engine load", "%", 0f, 100f, 90f, null),
        R("intake", "Intake air", "°C", 0f, 80f, null, null),
        R("throttle", "Throttle", "%", 0f, 100f, null, null),
        R("fuel", "Fuel level", "%", 0f, 100f, null, 10f),
        R("speed", "Speed", "km/h", 0f, 200f, null, null)
    )
    fun value(d: ObdData?, key: String): Float? = when (key) {
        "rpm" -> d?.rpm?.toFloat(); "coolant" -> d?.coolantC?.toFloat(); "volts" -> d?.volts; "load" -> d?.loadPct?.toFloat()
        "intake" -> d?.intakeC?.toFloat(); "throttle" -> d?.throttlePct?.toFloat(); "fuel" -> d?.fuelPct?.toFloat(); "speed" -> d?.speedKmh?.toFloat()
        else -> null
    }
    fun fmt(key: String, v: Float?): String = when {
        v == null -> "--"
        key == "volts" -> String.format(java.util.Locale.US, "%.1f", v)
        key == "rpm" -> String.format(java.util.Locale.US, "%,d", v.roundToInt())
        else -> v.roundToInt().toString()
    }
    fun warn(r: R, v: Float?): Boolean {
        if (v == null) return false
        val s = App.settings
        val above = r.warnAbove?.let { s.obdAlert(r.key + "_hi", it) }
        val below = r.warnBelow?.let { s.obdAlert(r.key + "_lo", it) }
        return (above != null && v >= above) || (below != null && v <= below)
    }
}

class EngineWidget(a: Activity, s: WidgetSpec) : HomeWidget(a, s) {
    private val status = a.text("", 13f, Pal.dim)
    private val grid = GridLayout(a).apply { columnCount = 2; useDefaultMargins = false }
    private var builtFor = ""
    private val tiles = HashMap<String, Triple<LinearLayout, TextView, View>>()

    override val view: View = a.card(14) {
        addView(a.row { addView(a.label("Engine · OBD-II"), lp(0, WRAP, 1f)); addView(status) })
        addView(grid, lp(MATCH, 0, 1f).apply { topMargin = a.dp(8) })
        isClickable = true
        setOnClickListener { a.startActivity(Intent(a, ObdSetupActivity::class.java)) }
    }

    private fun build(keys: List<String>) {
        grid.removeAllViews(); tiles.clear()
        grid.columnCount = if (keys.size > 4 && spec.w >= 6) 3 else 2
        val rows = (keys.size + grid.columnCount - 1) / grid.columnCount
        for (k in keys) {
            val r = ObdReadings.all.first { it.key == k }
            val value = a.text("--", 26f, num = true)
            val fill = View(a)
            val barBox = FrameLayout(a).apply { background = rounded(Pal.line, a.dpf(3f)); addView(fill, FrameLayout.LayoutParams(0, MATCH)) }
            val t = a.col(0, 4) {
                setPadding(a.dp(12), a.dp(8), a.dp(12), a.dp(8))
                addView(a.text(r.label, 12f, Pal.dim)); addView(value); addView(barBox, lp(MATCH, a.dp(5)))
            }
            grid.addView(t, GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED, 1f), GridLayout.spec(GridLayout.UNDEFINED, 1f)).apply {
                width = 0; height = 0; setMargins(a.dp(4), a.dp(4), a.dp(4), a.dp(4))
            })
            tiles[k] = Triple(t, value, fill)
        }
        grid.rowCount = rows.coerceAtLeast(1)
    }

    override fun refresh() {
        val keys = (spec.opts.optString("keys", "").split(",").filter { it.isNotBlank() }.ifEmpty { App.settings.obdShow.toList() })
            .filter { k -> ObdReadings.all.any { it.key == k } }.ifEmpty { listOf("rpm", "coolant", "volts", "load") }
        val sig = keys.joinToString(",") + spec.w
        if (sig != builtFor) { build(keys); builtFor = sig }
        val d = Live.obd
        status.text = if (Live.obdConnected) "● connected" else if (App.settings.obdAddress == null) "tap to set up" else "connecting…"
        status.setTextColor(if (Live.obdConnected) Pal.ok else Pal.dim)
        for ((k, t) in tiles) {
            val r = ObdReadings.all.first { it.key == k }
            val v = ObdReadings.value(d, k)
            val w = ObdReadings.warn(r, v)
            t.second.text = ObdReadings.fmt(k, v) + if (v != null && r.unit.isNotEmpty()) " ${r.unit}" else ""
            t.second.setTextColor(if (w) Pal.warnText else Pal.text)
            t.first.background = rounded(if (w) Pal.warnBg else Pal.card2, a.dpf(16f))
            val frac = if (v == null) 0f else ((v - r.min) / (r.max - r.min)).coerceIn(0f, 1f)
            t.third.background = rounded(if (w) Pal.warn else Pal.accent, a.dpf(3f))
            (t.third.parent as View).let { p -> t.third.layoutParams = FrameLayout.LayoutParams((p.width * frac).toInt(), MATCH) }
        }
    }

    override fun settings(onDone: () -> Unit) {
        val cur = spec.opts.optString("keys", "").split(",").filter { it.isNotBlank() }.ifEmpty { App.settings.obdShow.toList() }.toMutableSet()
        val labels = ObdReadings.all.map { it.label }.toTypedArray()
        val checked = ObdReadings.all.map { it.key in cur }.toBooleanArray()
        a.dialog().setTitle("Readings to show").setMultiChoiceItems(labels, checked) { _, i, b -> if (b) cur += ObdReadings.all[i].key else cur -= ObdReadings.all[i].key }
            .setPositiveButton("Done") { _, _ -> spec.opts.put("keys", ObdReadings.all.map { it.key }.filter { it in cur }.joinToString(",")); onDone() }.show()
    }
}

class GaugeWidget(a: Activity, s: WidgetSpec) : HomeWidget(a, s) {
    private val g = GaugeView(a)
    override val view: View = a.card(12) { addView(g, lp(MATCH, 0, 1f)) }
    override fun refresh() {
        val k = spec.opts.optString("key", "coolant")
        val r = ObdReadings.all.firstOrNull { it.key == k } ?: ObdReadings.all[1]
        g.setup(r.label.uppercase(), r.unit, r.min, r.max, r.warnAbove ?: Float.MAX_VALUE, if (k == "volts") 1 else 0)
        g.setValue(ObdReadings.value(Live.obd, k))
    }
    override fun settings(onDone: () -> Unit) {
        a.dialog().setTitle("Reading").setItems(ObdReadings.all.map { it.label }.toTypedArray()) { _, i -> spec.opts.put("key", ObdReadings.all[i].key); onDone() }.show()
    }
}

// ------------------------------------------------------------------ small widgets

class TodayWidget(a: Activity, s: WidgetSpec) : HomeWidget(a, s) {
    private val j = a.text("0", 30f, num = true); private val al = a.text("0", 30f, num = true); private val n = a.text("0", 30f, num = true)
    override val view: View = a.card(16) {
        addView(a.label("Today on the road"))
        addView(a.row {
            for ((v, l) in listOf(j to "jerks", al to "alerts", n to "new hazards")) addView(a.col { addView(v); addView(a.text(l, 12f, Pal.dim)) }, lp(0, WRAP, 1f))
        }, lp(MATCH, 0, 1f))
    }
    override fun refresh() { j.text = "${Live.todayJerks}"; al.text = "${Live.todayAlerts}"; n.text = "${Live.todayNew}" }
}

class RoadScoreWidget(a: Activity, s: WidgetSpec) : HomeWidget(a, s) {
    private val grade = a.text("--", 40f, num = true)
    private val desc = a.text("", 14f, Pal.dim)
    override val view: View = a.card(16) {
        addView(a.label("This stretch"))
        addView(a.row(16) { addView(grade); addView(desc, lp(0, WRAP, 1f)) }, lp(MATCH, 0, 1f))
    }
    override fun refresh() {
        val r = Live.roughNow
        if (!Live.recording) { grade.text = "--"; desc.text = "Starts when you drive"; return }
        val k = Thresholds.sensitivityScale(App.settings)
        val (g, d) = when { r < 0.05f * k -> "A" to "Smooth"; r < 0.08f * k -> "B" to "Mostly smooth"; r < 0.12f * k -> "C" to "Rough"; r < 0.18f * k -> "D" to "Very rough"; else -> "E" to "Broken road" }
        grade.text = g; desc.text = d
        grade.setTextColor(TileMapView.roughColor(r))
    }
}

class TagWidget(a: Activity, s: WidgetSpec) : HomeWidget(a, s) {
    override val view: View = FrameLayout(a).apply {
        ripple(Pal.warn, a.dpf(40f))
        addView(a.row(12) {
            gravity = Gravity.CENTER
            addView(a.icon(R.drawable.ic_tag, 32, Pal.onWarn)); addView(a.text("TAG ROAD", 22f, Pal.onWarn, bold = true))
        }, FrameLayout.LayoutParams(MATCH, MATCH))
        isClickable = true
        setOnClickListener { a.startActivity(Intent(a, QuickTagActivity::class.java)) }
    }
}

class SpeedWidget(a: Activity, s: WidgetSpec) : HomeWidget(a, s) {
    private val g = GaugeView(a)
    override val view: View = a.card(12) { addView(g, lp(MATCH, 0, 1f)) }
    override fun refresh() {
        val max = spec.opts.optInt("max", 200).toFloat()
        val alert = spec.opts.optInt("alert", 100).toFloat()
        g.setup(if (Live.obdConnected) "SPEED · OBD" else "SPEED · GPS", "km/h", 0f, max, alert)
        g.setValue(if (Live.hasFix || Live.obdConnected) Live.speedKmh else null)
    }
    override fun settings(onDone: () -> Unit) {
        val opts = listOf(120, 160, 200, 240)
        a.dialog().setTitle("Dial maximum").setItems(opts.map { "$it km/h" }.toTypedArray()) { _, i ->
            spec.opts.put("max", opts[i])
            val alerts = listOf(60, 80, 100, 120)
            a.dialog().setTitle("Turn orange above").setItems(alerts.map { "$it km/h" }.toTypedArray()) { _, k -> spec.opts.put("alert", alerts[k]); onDone() }.show()
        }.show()
    }
}

class ClockWidget(a: Activity, s: WidgetSpec) : HomeWidget(a, s) {
    override val view: View = a.card(18) {
        gravity = Gravity.CENTER_VERTICAL
        addView(TextClock(a).apply {
            format12Hour = "h:mm"; format24Hour = "HH:mm"; textSize = 60f; setTextColor(Pal.text); typeface = Pal.lightFont
            if (App.settings.clock24) format12Hour = "HH:mm"
        })
        addView(TextClock(a).apply { format12Hour = "EEEE, d MMMM"; format24Hour = "EEEE, d MMMM"; textSize = 17f; setTextColor(Pal.dim) })
    }
}

class NowPlayingWidget(a: Activity, s: WidgetSpec) : HomeWidget(a, s) {
    private val art = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; background = rounded(0xFF2B3346.toInt(), a.dpf(14f)); clipToOutline = true }
    private val title = a.text("Nothing playing", 19f, lines = 1)
    private val artist = a.text("", 14f, Pal.dim, lines = 1)
    private val play = a.iconButton(R.drawable.ic_play, "Play or pause", 60, Pal.accent, Pal.onAccent) { if (!MediaHub.access) openAccess() else MediaHub.toggle() }
    private val l: () -> Unit = { update() }
    override val view: View = a.card(14) {
        gravity = Gravity.CENTER_VERTICAL
        addView(a.row(14) {
            addView(art, LinearLayout.LayoutParams(a.dp(72), a.dp(72)))
            addView(a.col { addView(title); addView(artist) }, lp(0, WRAP, 1f))
            addView(a.iconButton(R.drawable.ic_prev, "Previous", 52, 0) { MediaHub.prev() })
            addView(play)
            addView(a.iconButton(R.drawable.ic_next, "Next", 52, 0) { MediaHub.next() })
        })
    }
    init { MediaHub.listen(l) }
    private fun openAccess() { a.toast("Turn on \"DriveDeck\" here, then come back"); a.startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
    private fun update() {
        if (!MediaHub.access) { title.text = "Tap ▶ to allow media access"; artist.text = ""; return }
        title.text = MediaHub.title ?: "Nothing playing"; artist.text = MediaHub.artist ?: ""
        MediaHub.art?.let { art.setImageBitmap(it) } ?: art.setImageDrawable(null)
        ((play as FrameLayout).getChildAt(0) as ImageView).setImageResource(if (MediaHub.playing) R.drawable.ic_pause else R.drawable.ic_play)
    }
    override fun destroy() { MediaHub.unlisten(l) }
}

class ShortcutsWidget(a: Activity, s: WidgetSpec) : HomeWidget(a, s) {
    private val box = a.row(12).apply { gravity = Gravity.CENTER }
    private var built = ""
    override val view: View = a.card(14) { gravity = Gravity.CENTER; addView(box, lp(MATCH, 0, 1f)) }
    override fun refresh() {
        val apps = spec.opts.optString("apps", "")
        if (apps == built) return
        built = apps; box.removeAllViews()
        val list = apps.split("|").filter { it.isNotBlank() }
        if (list.isEmpty()) { box.addView(a.text("Tap ⚙ in edit mode to pick apps", 14f, Pal.dim)); return }
        for (k in list) {
            val cn = ComponentName.unflattenFromString(k) ?: continue
            val ic = try { a.packageManager.getActivityIcon(cn) } catch (e: Exception) { null } ?: continue
            box.addView(ImageView(a).apply {
                setImageDrawable(ic); setPadding(a.dp(4), a.dp(4), a.dp(4), a.dp(4))
                setOnClickListener { launchApp(a, cn) }
            }, LinearLayout.LayoutParams(a.dp(72), a.dp(72)))
        }
    }
    override fun settings(onDone: () -> Unit) {
        val apps = installedApps(a)
        val cur = spec.opts.optString("apps", "").split("|").filter { it.isNotBlank() }.toMutableList()
        a.dialog().setTitle("Pick up to 6 apps").setMultiChoiceItems(apps.map { it.first }.toTypedArray(), apps.map { it.second.flattenToString() in cur }.toBooleanArray()) { _, i, b ->
            val k = apps[i].second.flattenToString(); if (b) { if (cur.size < 6) cur += k } else cur -= k
        }.setPositiveButton("Done") { _, _ -> spec.opts.put("apps", cur.joinToString("|")); built = "-"; onDone() }.show()
    }
}

fun installedApps(c: Context): List<Pair<String, ComponentName>> {
    val pm = c.packageManager
    @Suppress("DEPRECATION")
    return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .filter { it.activityInfo.packageName != c.packageName }
        .map { it.loadLabel(pm).toString() to ComponentName(it.activityInfo.packageName, it.activityInfo.name) }
        .sortedBy { it.first.lowercase() }
}

fun launchApp(c: Context, cn: ComponentName) {
    try {
        c.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(cn)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
    } catch (e: Exception) { c.toast("Can't open app") }
}
