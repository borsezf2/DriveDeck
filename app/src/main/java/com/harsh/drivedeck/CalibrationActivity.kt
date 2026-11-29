package com.harsh.drivedeck

import android.graphics.Canvas
import android.graphics.Paint
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Mount calibration: learn "down" while parked, "forward" from a gentle brake on a straight road. */
class CalibrationActivity : Base() {
    private lateinit var step1: LinearLayout; private lateinit var step2: LinearLayout; private lateinit var step3: LinearLayout
    private lateinit var s1Sub: TextView; private lateinit var s2Sub: TextView; private lateinit var s3Sub: TextView
    private lateinit var progFill: View; private lateinit var progBox: View; private lateinit var progText: TextView
    private lateinit var tilt: TextView; private lateinit var turn: TextView; private lateinit var grav: TextView
    private lateinit var carView: CarView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyWindow(this)
        val root = col(0, 14) { setBackgroundColor(Pal.bg); setPadding(dp(20), dp(16), dp(20), dp(16)) }
        root.addView(row(14) {
            addView(iconButton(R.drawable.ic_back, "Back", 44) { finish() })
            addView(col { addView(text("Calibrate the tablet mount", 24f, bold = true)); addView(text("Once, and again only if you move the holder. Lets the app tell “up” from “forward”.", 14f, Pal.dim)) })
        })
        val body = row(14) { gravity = Gravity.TOP }
        fun step(n: String, title: String): Triple<LinearLayout, TextView, LinearLayout> {
            val sub = text("", 14f, Pal.soft)
            val inner = col()
            val box = row(16) {
                gravity = Gravity.TOP; setPadding(dp(16), dp(16), dp(16), dp(16))
                addView(text(n, 18f, bold = true).apply { gravity = Gravity.CENTER; tag = "badge" }, LinearLayout.LayoutParams(dp(40), dp(40)))
                addView(col { addView(text(title, 18f, bold = true)); addView(sub); addView(inner) }, lp(0, WRAP, 1f))
            }
            return Triple(box, sub, inner)
        }
        val (b1, t1, _) = step("1", "Park on flat ground and keep still"); step1 = b1; s1Sub = t1
        val (b2, t2, in2) = step("2", "Drive straight, then brake gently a few times"); step2 = b2; s2Sub = t2
        progFill = View(this); progText = text("", 13f, Pal.accent)
        progBox = android.widget.FrameLayout(this).apply { background = rounded(Pal.bg, dpf(5f)); addView(progFill, android.widget.FrameLayout.LayoutParams(0, MATCH)) }
        in2.addView(progBox, lp(MATCH, dp(10)).apply { topMargin = dp(12) }); in2.addView(progText)
        val (b3, t3, _) = step("3", "Mount wobble check"); step3 = b3; s3Sub = t3
        body.addView(card(22) {
            addView(step1); addView(View(context), lp(MATCH, dp(14))); addView(step2); addView(View(context), lp(MATCH, dp(14))); addView(step3)
            addView(View(context), lp(MATCH, 0, 1f))
            addView(row(10) {
                addView(pill("Start over", 1) { RecordingService.send(this@CalibrationActivity, RecordingService.ACTION_RECAL); toast("Calibration reset") })
                addView(View(context), lp(0, 1, 1f))
                addView(pill("Done", 2) { finish() })
            })
        }, LinearLayout.LayoutParams(0, MATCH, 1f))
        tilt = text("", 22f, num = true); turn = text("", 22f, num = true); grav = text("", 22f, num = true)
        carView = CarView(this)
        body.addView(card(22) {
            addView(label("Live · tablet vs car"))
            addView(carView.apply { background = rounded(Pal.bg, dpf(18f)) }, lp(MATCH, 0, 1f).apply { topMargin = dp(12); bottomMargin = dp(12) })
            addView(row(8) {
                for ((v, l) in listOf(tilt to "tilt back", turn to "turned", grav to "gravity"))
                    addView(col { setPadding(dp(12), dp(12), dp(12), dp(12)); background = rounded(Pal.card2, dpf(14f)); addView(v); addView(text(l, 12f, Pal.dim)) }, lp(0, WRAP, 1f))
            })
        }, LinearLayout.LayoutParams(dp(460), MATCH))
        root.addView(body, lp(MATCH, 0, 1f))
        setContentView(root)
        App.startService()
        tick.run()
    }

    private fun mark(box: LinearLayout, state: Int) {   // 0 todo, 1 active, 2 done
        val badge = box.findViewWithTag<TextView>("badge")
        when (state) {
            2 -> { box.background = rounded(Pal.okBg, dpf(18f)); badge.text = "✓"; badge.setTextColor(Pal.bg); badge.background = rounded(Pal.ok, dpf(20f)) }
            1 -> { box.background = rounded(Pal.accentTint, dpf(18f), Pal.accent, dp(2)); badge.setTextColor(Pal.onAccent); badge.background = rounded(Pal.accent, dpf(20f)) }
            else -> { box.background = rounded(0, dpf(18f), Pal.border, dp(1)); badge.setTextColor(Pal.dim); badge.background = rounded(Pal.card2, dpf(20f)) }
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            if (isFinishing) return
            val up = Live.upOk
            mark(step1, if (up) 2 else 1)
            s1Sub.text = if (up) String.format(Locale.US, "Found which way is down · tablet tilted %d° back", Live.tiltDeg.roundToInt()) else "Keep the car still for a few seconds…"
            val p = Live.fwdProgress
            mark(step2, if (p >= 1f) 2 else if (up) 1 else 0)
            s2Sub.text = if (p >= 1f) String.format(Locale.US, "Found which way the car points · tablet turned %d°", Live.turnDeg.roundToInt()) else "Finds which way the car points. Any straight road above 15 km/h works."
            progFill.layoutParams = android.widget.FrameLayout.LayoutParams((progBox.width * p).toInt(), MATCH); progFill.background = rounded(Pal.accent, dpf(5f)); progFill.requestLayout()
            progText.text = if (p >= 1f) "" else "Listening… ${(p * 100).roundToInt()}%"
            val wob = Live.wobble
            mark(step3, if (wob in 0f..0.02f && up) 2 else if (up) 1 else 0)
            s3Sub.text = when {
                wob < 0 -> "A loose holder shakes on its own and causes false bumps"
                wob < 0.02f -> String.format(Locale.US, "Steady · %.3f g of shake when parked", wob)
                else -> String.format(Locale.US, "Holder shakes %.3f g when parked — tighten it if you can", wob)
            }
            tilt.text = if (up) "${Live.tiltDeg.roundToInt()}°" else "--"
            turn.text = if (p >= 1f) "${Live.turnDeg.roundToInt()}°" else "--"
            grav.text = if (Live.gravityG > 0) String.format(Locale.US, "%.2f g", Live.gravityG) else "--"
            carView.turn = if (p >= 1f) Live.turnDeg else 0f; carView.known = p >= 1f; carView.invalidate()
            App.main.postDelayed(this, 500)
        }
    }

    override fun onDestroy() { App.main.removeCallbacks(tick); super.onDestroy() }
}

/** Top view of the car with the car's forward arrow and what the tablet thinks is forward. */
class CarView(ctx: android.content.Context) : View(ctx) {
    var turn = 0f; var known = false
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ctx.dpf(3f); color = 0xFF3A4458.toInt() }
    private val car = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = ctx.dpf(4f); color = 0xFF5BE39A.toInt() }
    private val tab = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = ctx.dpf(4f); color = 0xFF29D3F5.toInt(); pathEffect = android.graphics.DashPathEffect(floatArrayOf(16f, 12f), 0f) }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = ctx.dpf(13f) }
    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f; val s = minOf(width, height) / 320f
        c.drawRoundRect(cx - 50 * s, cy - 110 * s, cx + 50 * s, cy + 110 * s, 40 * s, 40 * s, outline)
        c.drawLine(cx, cy, cx, cy - 140 * s, car)
        txt.color = 0xFF5BE39A.toInt(); c.drawText("car forward", cx - 140 * s, cy - 110 * s, txt)
        if (known) {
            val a = Math.toRadians(turn.toDouble())
            c.drawLine(cx, cy, cx + (130 * s * sin(a)).toFloat(), cy - (130 * s * cos(a)).toFloat(), tab)
            txt.color = 0xFF29D3F5.toInt(); c.drawText("tablet thinks", cx + 30 * s, cy - 90 * s, txt)
        }
    }
}
