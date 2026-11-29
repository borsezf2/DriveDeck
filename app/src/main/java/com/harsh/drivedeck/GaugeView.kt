package com.harsh.drivedeck

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

/** Round arc gauge: 270° track, value arc turns red past [warnAt]. Value null shows "--". */
class GaugeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var label = ""
    private var unit = ""
    private var minV = 0f
    private var maxV = 100f
    private var warnAt = Float.MAX_VALUE
    private var decimals = 0

    private var shown = 0f
    private var target: Float? = null
    private var animator: ValueAnimator? = null

    private val accent = 0xFF29D3F5.toInt()
    private val warn = 0xFFFF5A5F.toInt()

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = 0xFF2A2F3A.toInt()
    }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = accent
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    }
    private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF8A93A6.toInt()
        textAlign = Paint.Align.CENTER
    }
    private val rect = RectF()

    fun setup(label: String, unit: String, min: Float, max: Float,
              warnAt: Float = Float.MAX_VALUE, decimals: Int = 0) {
        if (label == this.label && unit == this.unit && min == minV && max == maxV && warnAt == this.warnAt && decimals == this.decimals) return
        this.label = label
        this.unit = unit
        this.minV = min
        this.maxV = max
        this.warnAt = warnAt
        this.decimals = decimals
        shown = min
        invalidate()
    }

    fun setLabel(text: String) {
        if (text != label) { label = text; invalidate() }
    }

    fun setValue(v: Float?) {
        if (v == target) return
        val from = if (target == null) minV else shown
        target = v
        animator?.cancel()
        if (v == null) { invalidate(); return }
        animator = ValueAnimator.ofFloat(from, v).apply {
            duration = 450
            addUpdateListener {
                shown = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = min(width, height).toFloat()
        if (size <= 0f) return
        val stroke = size * 0.07f
        trackPaint.strokeWidth = stroke
        valuePaint.strokeWidth = stroke

        val cx = width / 2f
        val cy = height / 2f + size * 0.04f
        val r = size / 2f - stroke
        rect.set(cx - r, cy - r, cx + r, cy + r)

        canvas.drawArc(rect, 135f, 270f, false, trackPaint)

        val t = target
        if (t != null) {
            val frac = ((shown - minV) / (maxV - minV)).coerceIn(0f, 1f)
            valuePaint.color = if (shown >= warnAt) warn else accent
            if (frac > 0.002f) canvas.drawArc(rect, 135f, 270f * frac, false, valuePaint)
        }

        val text = when {
            t == null -> "--"
            decimals == 0 -> shown.roundToInt().toString()
            else -> String.format(Locale.US, "%.${decimals}f", shown)
        }
        textPaint.textSize = r * 0.52f
        canvas.drawText(text, cx, cy + textPaint.textSize * 0.35f, textPaint)

        subPaint.textSize = r * 0.17f
        canvas.drawText(unit, cx, cy + r * 0.45f, subPaint)
        subPaint.textSize = r * 0.15f
        canvas.drawText(label, cx, cy + r * 0.88f, subPaint)
    }
}
