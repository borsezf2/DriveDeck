package com.harsh.drivedeck

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/** Where one widget sits on the home grid. */
data class WidgetSpec(val id: Long, val type: String, var col: Int, var row: Int, var w: Int, var h: Int, val opts: JSONObject = JSONObject()) {
    fun toJson() = JSONObject().put("id", id).put("type", type).put("col", col).put("row", row).put("w", w).put("h", h).put("opts", opts)
    companion object {
        fun fromJson(j: JSONObject) = WidgetSpec(j.getLong("id"), j.getString("type"), j.getInt("col"), j.getInt("row"), j.getInt("w"), j.getInt("h"), j.optJSONObject("opts") ?: JSONObject())
        fun listToJson(l: List<WidgetSpec>) = JSONArray().also { a -> l.forEach { a.put(it.toJson()) } }.toString()
        fun listFromJson(s: String?): List<WidgetSpec>? {
            if (s == null) return null
            return try { val a = JSONArray(s); (0 until a.length()).map { fromJson(a.getJSONObject(it)) } } catch (e: Exception) { null }
        }
        fun defaults() = listOf(
            WidgetSpec(1, "road_ahead", 0, 0, 3, 7),
            WidgetSpec(2, "next_hazard", 3, 0, 5, 7),
            WidgetSpec(3, "map", 8, 0, 4, 4),
            WidgetSpec(4, "engine", 8, 4, 4, 3)
        )
    }
}

/**
 * A 12 × 7 grid of widgets. In edit mode every widget gets a dashed frame,
 * drag-to-move, a corner resize handle, × to remove and ⚙ to set it up.
 */
class HomeGrid(context: Context) : ViewGroup(context) {
    val cols = 12; val rows = 7
    private val gap = context.dp(14)
    var editing = false; set(v) { field = v; for (i in 0 until childCount) (getChildAt(i) as Cell).applyEdit(); invalidate() }
    var snap = true
    var onChanged: (() -> Unit)? = null
    var onRemove: ((WidgetSpec) -> Unit)? = null
    var onSettings: ((WidgetSpec) -> Unit)? = null
    var onSelect: ((WidgetSpec) -> Unit)? = null
    var selectedId = 0L; set(v) { field = v; for (i in 0 until childCount) (getChildAt(i) as Cell).applyEdit() }

    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF232A38.toInt() }

    init { setWillNotDraw(false) }

    private fun cellW() = (width - gap * (cols - 1)) / cols.toFloat()
    private fun cellH() = (height - gap * (rows - 1)) / rows.toFloat()

    fun addWidget(spec: WidgetSpec, content: View) { addView(Cell(context, spec, content)) }
    fun specs(): List<WidgetSpec> = (0 until childCount).map { (getChildAt(it) as Cell).spec }
    fun removeSpec(id: Long) { for (i in 0 until childCount) if ((getChildAt(i) as Cell).spec.id == id) { removeViewAt(i); return } }

    /** First free spot for a w × h widget, or null. */
    fun freeSpot(w: Int, h: Int): Pair<Int, Int>? {
        val used = Array(rows) { BooleanArray(cols) }
        specs().forEach { s -> for (r in s.row until (s.row + s.h).coerceAtMost(rows)) for (c in s.col until (s.col + s.w).coerceAtMost(cols)) used[r][c] = true }
        for (r in 0..rows - h) for (c in 0..cols - w) {
            var ok = true
            loop@ for (rr in r until r + h) for (cc in c until c + w) if (used[rr][cc]) { ok = false; break@loop }
            if (ok) return c to r
        }
        return null
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec); val h = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w, h)
        val cw = (w - gap * (cols - 1)) / cols.toFloat(); val ch = (h - gap * (rows - 1)) / rows.toFloat()
        for (i in 0 until childCount) {
            val c = getChildAt(i) as Cell
            val s = c.spec
            val pw = (s.w * cw + (s.w - 1) * gap).roundToInt(); val ph = (s.h * ch + (s.h - 1) * gap).roundToInt()
            c.measure(MeasureSpec.makeMeasureSpec(pw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(ph, MeasureSpec.EXACTLY))
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val cw = cellW(); val ch = cellH()
        for (i in 0 until childCount) {
            val c = getChildAt(i) as Cell
            val x = (c.spec.col * (cw + gap)).roundToInt() + c.dragDx.roundToInt()
            val y = (c.spec.row * (ch + gap)).roundToInt() + c.dragDy.roundToInt()
            c.layout(x, y, x + c.measuredWidth, y + c.measuredHeight)
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (!editing) return
        val cw = cellW(); val ch = cellH()
        for (r in 0..rows) for (c in 0..cols) canvas.drawCircle(c * (cw + gap) - gap / 2f, r * (ch + gap) - gap / 2f, context.dpf(2f), dot)
    }

    inner class Cell(ctx: Context, val spec: WidgetSpec, val content: View) : FrameLayout(ctx) {
        var dragDx = 0f; var dragDy = 0f
        private val chrome = FrameLayout(ctx)
        private val sizeLabel = ctx.text("", 12f, Pal.dim)
        private var resizing = false
        private var downX = 0f; private var downY = 0f; private var startW = 0; private var startH = 0

        init {
            addView(content, LayoutParams(MATCH, MATCH))
            addView(chrome, LayoutParams(MATCH, MATCH))
            val close = ctx.text("×", 20f).apply {
                gravity = Gravity.CENTER; background = rounded(0xFF3A4458.toInt(), ctx.dpf(18f)); contentDescription = "Remove widget"
                setOnClickListener { onRemove?.invoke(spec) }
            }
            chrome.addView(close, LayoutParams(ctx.dp(36), ctx.dp(36), Gravity.TOP or Gravity.END).apply { setMargins(0, ctx.dp(4), ctx.dp(4), 0) })
            val gear = ctx.iconButton(R.drawable.ic_gear, "Widget settings", 44, Pal.card2) { onSettings?.invoke(spec) }
            chrome.addView(gear, LayoutParams(ctx.dp(44), ctx.dp(44), Gravity.TOP or Gravity.END).apply { setMargins(0, ctx.dp(4), ctx.dp(46), 0) })
            val handle = View(ctx).apply { background = rounded(Pal.accent, ctx.dpf(14f), Pal.bg, ctx.dp(4)); contentDescription = "Resize" }
            chrome.addView(handle, LayoutParams(ctx.dp(30), ctx.dp(30), Gravity.BOTTOM or Gravity.END))
            chrome.addView(sizeLabel, LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.START).apply { setMargins(ctx.dp(14), 0, 0, ctx.dp(10)) })
            handle.setOnTouchListener { _, e -> resizeTouch(e); true }
            applyEdit()
        }

        fun applyEdit() {
            chrome.visibility = if (editing) VISIBLE else GONE
            sizeLabel.text = "${spec.w} × ${spec.h}"
            foreground = if (editing) rounded(0, context.dpf(24f), if (spec.id == selectedId) Pal.accent else 0xFF3A4458.toInt(),
                context.dp(2), if (spec.id == selectedId) 0f else context.dpf(8f)) else null
            content.isEnabled = !editing
        }

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = editing && ev.action == MotionEvent.ACTION_DOWN && !overChrome(ev)

        private fun overChrome(ev: MotionEvent): Boolean = ev.x > width - context.dp(96) && ev.y < context.dp(52) || ev.x > width - context.dp(40) && ev.y > height - context.dp(40)

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (!editing) return super.onTouchEvent(e)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; bringToFront(); selectedId = spec.id; onSelect?.invoke(spec) }
                MotionEvent.ACTION_MOVE -> { dragDx = e.rawX - downX; dragDy = e.rawY - downY; this@HomeGrid.requestLayout() }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val cw = cellW() + gap; val ch = cellH() + gap
                    spec.col = (spec.col + (dragDx / cw).roundToInt()).coerceIn(0, cols - spec.w)
                    spec.row = (spec.row + (dragDy / ch).roundToInt()).coerceIn(0, rows - spec.h)
                    dragDx = 0f; dragDy = 0f
                    this@HomeGrid.requestLayout(); onChanged?.invoke()
                }
            }
            return true
        }

        private fun resizeTouch(e: MotionEvent) {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { resizing = true; downX = e.rawX; downY = e.rawY; startW = spec.w; startH = spec.h; selectedId = spec.id }
                MotionEvent.ACTION_MOVE -> {
                    val cw = cellW() + gap; val ch = cellH() + gap
                    spec.w = (startW + ((e.rawX - downX) / cw).roundToInt()).coerceIn(2, cols - spec.col)
                    spec.h = (startH + ((e.rawY - downY) / ch).roundToInt()).coerceIn(1, rows - spec.row)
                    sizeLabel.text = "${spec.w} × ${spec.h}"
                    this@HomeGrid.requestLayout()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { resizing = false; onChanged?.invoke() }
            }
        }
    }
}
