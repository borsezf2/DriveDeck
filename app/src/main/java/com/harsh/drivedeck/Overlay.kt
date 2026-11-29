package com.harsh.drivedeck

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.PixelFormat
import android.provider.Settings as AndroidSettings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.roundToInt

/** Hazard banner + Quick-tag bubble drawn on top of other apps (needs "Display over other apps"). */
class Overlay(private val ctx: Context) {
    private val wm = ctx.getSystemService(WindowManager::class.java)
    private var banner: View? = null
    private var bannerFor = 0L
    private var bubble: View? = null

    private fun allowed() = AndroidSettings.canDrawOverlays(ctx)

    private fun params(w: Int, h: Int, gravity: Int, focusable: Boolean = false) = WindowManager.LayoutParams(
        w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        (if (focusable) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT).apply { this.gravity = gravity }

    fun update() {
        if (!allowed() || Live.homeVisible) { hideAll(); return }
        val a = Live.activeAlert
        val vp = Live.voicePrompt
        if (vp != null) showListen(vp) else if (a != null) showBanner(a) else hideBanner()
        if (Live.recording || Live.ahead.isNotEmpty()) showBubble() else hideBubble()
    }

    private var bannerKey = ""
    private fun showBanner(a: Ahead) {
        val st = App.settings
        if (!st.alertBanner) { hideBanner(); return }
        if (listenView != null) hideBanner()
        val c = a.cluster
        val count = Live.alertCount
        val key = "${c.id}|$count|${st.bannerSize}|${st.bannerPos}|${st.bannerColor}"
        if (banner != null && key != bannerKey) hideBanner()
        if (banner == null) {
            val sub = if (c.mine) "★ marked by you" else "${if (c.markings == 2) "unmarked · " else if (c.markings == 1) "marked · " else ""}${severityName(c.severity)} · seen ${c.hits}×"
            val v = AlertFx.bannerView(ctx, c.type, c.severity, c.mine, count, sub, st) { RecordingService.instance?.feedback(bannerFor, false) }
            val p = params(AlertFx.bannerWidth(ctx, st), WRAP, AlertFx.gravity(st)).apply { y = when (st.bannerPos) { 1 -> 0; 2 -> ctx.dp(150); else -> ctx.dp(110) } }
            try { wm.addView(v, p); banner = v; bannerKey = key } catch (_: Exception) { return }
        }
        bannerFor = c.id
        banner?.findViewWithTag<TextView>("dist")?.text = "${(a.along / 10).roundToInt().coerceAtLeast(0) * 10} m"
    }

    private var listenView: TextView? = null
    private fun showListen(text: String) {
        if (banner != null && listenView == null) hideBanner()
        if (banner == null) {
            val tv = ctx.text(text, 22f, Pal.onAccent, bold = true).apply {
                setPadding(ctx.dp(24), ctx.dp(18), ctx.dp(24), ctx.dp(18)); background = rounded(Pal.accent, ctx.dpf(24f)); elevation = ctx.dpf(12f)
            }
            val p = params(WRAP, WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { y = ctx.dp(110) }
            try { wm.addView(tv, p); banner = tv; listenView = tv } catch (_: Exception) { return }
        }
        listenView?.text = "🎤  $text"
    }

    private fun hideBanner() { banner?.let { try { wm.removeView(it) } catch (_: Exception) {} }; banner = null; listenView = null; bannerKey = "" }

    private fun showBubble() {
        if (bubble != null) return
        val size = ctx.dp(84)
        val v = FrameLayout(ctx).apply {
            background = rounded(Pal.card, size / 2f, Pal.warn, ctx.dp(3))
            elevation = ctx.dpf(10f)
            contentDescription = "Quick tag the road"
            addView(ImageView(ctx).apply {
                setImageResource(R.drawable.ic_tag); imageTintList = ColorStateList.valueOf(Pal.warn)
            }, FrameLayout.LayoutParams(ctx.dp(38), ctx.dp(38), Gravity.CENTER))
            addView(View(ctx).apply { background = rounded(Pal.rec, ctx.dpf(6f)) }, FrameLayout.LayoutParams(ctx.dp(12), ctx.dp(12), Gravity.TOP or Gravity.END).apply { setMargins(0, ctx.dp(10), ctx.dp(10), 0) })
        }
        val p = params(size, size, Gravity.TOP or Gravity.START).apply {
            x = App.settings.sp.getInt("bubble_x", ctx.resources.displayMetrics.widthPixels - size - ctx.dp(20))
            y = App.settings.sp.getInt("bubble_y", ctx.resources.displayMetrics.heightPixels - size - ctx.dp(140))
        }
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var downAt = 0L; var moved = false
        v.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = p.x; startY = p.y; downAt = System.currentTimeMillis(); moved = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (abs(dx) + abs(dy) > ctx.dp(8)) moved = true
                    if (moved) { p.x = startX + dx.toInt(); p.y = startY + dy.toInt(); try { wm.updateViewLayout(v, p) } catch (_: Exception) {} }
                }
                MotionEvent.ACTION_UP -> {
                    Live.lastTouch = System.currentTimeMillis()
                    if (moved) { App.settings.put("bubble_x", p.x); App.settings.put("bubble_y", p.y) }
                    else if (System.currentTimeMillis() - downAt > 600) ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    else ctx.startActivity(Intent(ctx, QuickTagActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
            true
        }
        try { wm.addView(v, p); bubble = v } catch (_: Exception) {}
    }

    private fun hideBubble() { bubble?.let { try { wm.removeView(it) } catch (_: Exception) {} }; bubble = null }

    fun hideAll() { hideBanner(); hideBubble() }
}
