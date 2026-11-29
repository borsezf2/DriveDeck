package com.harsh.drivedeck

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Simple line chart for one series, with an optional highlighted span and draggable span edges. */
class TraceView(ctx: Context) : View(ctx) {
    var data: FloatArray = FloatArray(0); set(v) { field = v; invalidate() }
    var color = 0xFF29D3F5.toInt()
    var zeroLine = true
    var spanStart = -1; var spanEnd = -1
    var editableSpan = false
    var onSpanChanged: ((Int, Int) -> Unit)? = null
    var markers: List<Pair<Int, Int>> = emptyList()   // (index, color) dots along the top
    var cursor = -1; set(v) { field = v; invalidate() }
    var onScrub: ((Int) -> Unit)? = null
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ctx.dpf(1.6f) }
    private val z = Paint().apply { color = 0xFF262E3D.toInt(); strokeWidth = ctx.dpf(1f) }
    private val span = Paint().apply { color = 0x24FF8A3D }
    private val edge = Paint().apply { color = 0xFFFF8A3D.toInt(); strokeWidth = ctx.dpf(2f) }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cur = Paint().apply { color = 0xFFF2F4F8.toInt(); strokeWidth = ctx.dpf(2f) }
    private var dragging = 0

    private fun xOf(i: Int) = if (data.size <= 1) 0f else i * width / (data.size - 1f)
    private fun iOf(x: Float) = ((x / width) * (data.size - 1)).toInt().coerceIn(0, max(0, data.size - 1))

    override fun onDraw(c: Canvas) {
        if (data.isEmpty()) return
        var lo = data.minOrNull() ?: 0f; var hi = data.maxOrNull() ?: 1f
        if (zeroLine) { val m = max(abs(lo), abs(hi)).coerceAtLeast(0.05f); lo = -m; hi = m }
        if (hi - lo < 1e-3f) { hi += 1; lo -= 1 }
        val h = height.toFloat()
        fun yOf(v: Float) = h - (v - lo) / (hi - lo) * h
        if (spanStart >= 0 && spanEnd >= spanStart) {
            c.drawRect(xOf(spanStart), 0f, xOf(spanEnd), h, span)
            c.drawLine(xOf(spanStart), 0f, xOf(spanStart), h, edge); c.drawLine(xOf(spanEnd), 0f, xOf(spanEnd), h, edge)
        }
        if (zeroLine) c.drawLine(0f, yOf(0f), width.toFloat(), yOf(0f), z)
        p.color = color
        val path = Path()
        val step = max(1, data.size / (width.coerceAtLeast(1)))
        var i = 0
        while (i < data.size) { val x = xOf(i); val y = yOf(data[i]); if (i == 0) path.moveTo(x, y) else path.lineTo(x, y); i += step }
        c.drawPath(path, p)
        for ((idx, col) in markers) { dot.color = col; c.drawCircle(xOf(idx), context.dpf(7f), context.dpf(5f), dot) }
        if (cursor >= 0) c.drawLine(xOf(cursor), 0f, xOf(cursor), h, cur)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (onScrub != null) {
            parent?.requestDisallowInterceptTouchEvent(true)
            cursor = iOf(e.x); onScrub?.invoke(cursor); return true
        }
        if (!editableSpan || spanStart < 0) return false
        when (e.action) {
            MotionEvent.ACTION_DOWN -> {
                dragging = if (abs(e.x - xOf(spanStart)) < abs(e.x - xOf(spanEnd))) 1 else 2
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                val i = iOf(e.x)
                if (dragging == 1) spanStart = min(i, spanEnd - 1) else spanEnd = max(i, spanStart + 1)
                invalidate()
            }
            MotionEvent.ACTION_UP -> { onSpanChanged?.invoke(spanStart, spanEnd); dragging = 0 }
        }
        return true
    }
}

/** Confidence after each pass: hits as orange dots, misses as hollow dots, confirm line at 80%. */
class ConfidenceChart(ctx: Context) : View(ctx) {
    var passes: List<Pass> = emptyList(); set(v) { field = v; invalidate() }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ctx.dpf(3f); color = 0xFF29D3F5.toInt() }
    private val grid = Paint().apply { color = 0xFF1C2230.toInt(); strokeWidth = ctx.dpf(1f) }
    private val conf = Paint().apply { color = 0x995BE39A.toInt(); strokeWidth = ctx.dpf(1.5f); pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f) }
    private val hit = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFF8A3D.toInt() }
    private val miss = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ctx.dpf(2f); color = 0xFF9AA3B5.toInt() }
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF0B0E14.toInt() }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val pad = context.dpf(12f)
        for (f in listOf(0.25f, 0.5f, 0.75f)) c.drawLine(0f, h - f * h, w, h - f * h, grid)
        c.drawLine(0f, h - 0.8f * h, w, h - 0.8f * h, conf)
        if (passes.isEmpty()) return
        val n = passes.size
        fun x(i: Int) = if (n == 1) w / 2 else pad + i * (w - 2 * pad) / (n - 1)
        fun y(v: Float) = h - pad - v.coerceIn(0f, 1f) * (h - 2 * pad)
        val path = Path()
        passes.forEachIndexed { i, p -> if (i == 0) path.moveTo(x(i), y(p.conf)) else path.lineTo(x(i), y(p.conf)) }
        c.drawPath(path, line)
        val r = context.dpf(5f)
        passes.forEachIndexed { i, p -> if (p.hit) c.drawCircle(x(i), y(p.conf), r, hit) else { c.drawCircle(x(i), y(p.conf), r, bg); c.drawCircle(x(i), y(p.conf), r, miss) } }
    }
}

/** Every pass around a cluster centre, in a 30 × 30 m box. */
class PassPlotView(ctx: Context) : View(ctx) {
    var centerLat = 0.0; var centerLon = 0.0; var accNow = 3f; var accFirst = 11f
    var points: List<Pair<Pair<Double, Double>, Boolean>> = emptyList(); set(v) { field = v; invalidate() }
    private val road = Paint().apply { color = 0xFF161C27.toInt() }
    private val hit = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFF8A3D.toInt() }
    private val miss = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ctx.dpf(2.5f); color = 0xFF9AA3B5.toInt() }
    private val nowC = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ctx.dpf(2f); color = 0xFF5BE39A.toInt() }
    private val firstC = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ctx.dpf(1.5f); color = 0xFF29D3F5.toInt(); pathEffect = DashPathEffect(floatArrayOf(10f, 10f), 0f) }
    private val cross = Paint().apply { color = 0xFFF2F4F8.toInt(); strokeWidth = ctx.dpf(2.5f) }

    override fun onDraw(c: Canvas) {
        val s = min(width, height).toFloat(); val cx = width / 2f; val cy = height / 2f
        val ppm = s / 30f
        c.drawRect(cx - 5 * ppm, 0f, cx + 5 * ppm, height.toFloat(), road)
        c.drawCircle(cx, cy, (accFirst * ppm).coerceAtMost(s / 2), firstC)
        c.drawCircle(cx, cy, accNow * ppm, nowC)
        for ((ll, isHit) in points) {
            val (x, y) = Geo.local(centerLat, centerLon, ll.first, ll.second)
            val px = cx + (x * ppm).toFloat(); val py = cy - (y * ppm).toFloat()
            if (isHit) c.drawCircle(px, py, context.dpf(7f), hit) else c.drawCircle(px, py, context.dpf(7f), miss)
        }
        c.drawLine(cx, cy - 8 * context.dpf(1f), cx, cy + 8 * context.dpf(1f), cross); c.drawLine(cx - 8 * context.dpf(1f), cy, cx + 8 * context.dpf(1f), cy, cross)
    }
}
