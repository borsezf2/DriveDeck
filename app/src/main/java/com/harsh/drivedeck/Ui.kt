package com.harsh.drivedeck

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import kotlin.math.roundToInt

/** Colours. Night mode swaps to a warm, dim palette. */
object Pal {
    var night = false
    val bg get() = if (night) 0xFF000000.toInt() else 0xFF0B0E14.toInt()
    val card get() = if (night) 0xFF0C0B0A.toInt() else 0xFF151A24.toInt()
    val card2 get() = if (night) 0xFF141210.toInt() else 0xFF1C2230.toInt()
    val line get() = if (night) 0xFF1E1C19.toInt() else 0xFF262E3D.toInt()
    val border get() = if (night) 0xFF2A2622.toInt() else 0xFF2E3747.toInt()
    val text get() = if (night) 0xFFE8E1D6.toInt() else 0xFFF2F4F8.toInt()
    val dim get() = if (night) 0xFF8A8378.toInt() else 0xFF9AA3B5.toInt()
    val soft get() = if (night) 0xFFC8C2B8.toInt() else 0xFFC9CFDB.toInt()
    val accent get() = if (night) 0xFFE0A458.toInt() else 0xFF29D3F5.toInt()
    val onAccent get() = if (night) 0xFF000000.toInt() else 0xFF0B0E14.toInt()
    val accentTint get() = if (night) 0xFF241B10.toInt() else 0xFF102A33.toInt()
    const val warn = 0xFFFF8A3D.toInt()
    const val warnText = 0xFFFFB27A.toInt()
    const val warnBg = 0xFF2A1E14.toInt()
    const val onWarn = 0xFF1A0E05.toInt()
    const val ok = 0xFF5BE39A.toInt()
    const val okBg = 0xFF12281E.toInt()
    const val red = 0xFFE5484D.toInt()
    const val amber = 0xFFE0A458.toInt()
    const val rec = 0xFFFF6B6B.toInt()
    val numFont: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    val lightFont: Typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()
fun Context.dpf(v: Float): Float = v * resources.displayMetrics.density
fun Context.toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

fun rounded(color: Int, radiusPx: Float, strokeColor: Int = 0, strokePx: Int = 0, dashPx: Float = 0f): GradientDrawable =
    GradientDrawable().apply {
        setColor(color); cornerRadius = radiusPx
        if (strokePx > 0) {
            if (dashPx > 0) setStroke(strokePx, strokeColor, dashPx, dashPx) else setStroke(strokePx, strokeColor)
        }
    }

fun View.ripple(color: Int, radiusPx: Float, strokeColor: Int = 0, strokePx: Int = 0) {
    background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), rounded(color, radiusPx, strokeColor, strokePx), rounded(Color.WHITE, radiusPx))
}

fun lp(w: Int = ViewGroup.LayoutParams.MATCH_PARENT, h: Int = ViewGroup.LayoutParams.WRAP_CONTENT, weight: Float = 0f) =
    LinearLayout.LayoutParams(w, h, weight)

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun Context.col(pad: Int = 0, gap: Int = 0, block: LinearLayout.() -> Unit = {}): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        if (pad > 0) setPadding(dp(pad), dp(pad), dp(pad), dp(pad))
        if (gap > 0) { dividerDrawable = GradientDrawable().apply { setSize(1, dp(gap)) }; showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE }
        block()
    }

fun Context.row(gap: Int = 0, block: LinearLayout.() -> Unit = {}): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        if (gap > 0) { dividerDrawable = GradientDrawable().apply { setSize(dp(gap), 1) }; showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE }
        block()
    }

fun Context.card(pad: Int = 18, color: Int = Pal.card, radius: Int = 24, block: LinearLayout.() -> Unit = {}): LinearLayout =
    col(0) {
        background = rounded(color, dpf(radius.toFloat()))
        setPadding(dp(pad), dp(pad), dp(pad), dp(pad))
        block()
    }

fun Context.text(s: CharSequence, size: Float = 16f, color: Int = Pal.text, bold: Boolean = false, num: Boolean = false, lines: Int = 0): TextView =
    TextView(this).apply {
        text = s; textSize = size; setTextColor(color)
        typeface = when { num -> Pal.numFont; bold -> Typeface.DEFAULT_BOLD; else -> Typeface.DEFAULT }
        if (lines > 0) { maxLines = lines; ellipsize = TextUtils.TruncateAt.END }
    }

fun Context.label(s: String): TextView = text(s.uppercase(), 13f, Pal.dim).apply { letterSpacing = 0.08f }

fun Context.icon(res: Int, sizeDp: Int = 24, tint: Int = Pal.text): ImageView =
    ImageView(this).apply {
        setImageResource(res); imageTintList = ColorStateList.valueOf(tint)
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
    }

/** Pill button. style: 0 = primary (accent), 1 = outline, 2 = soft card, 3 = warn, 4 = danger outline */
fun Context.pill(label: String, style: Int = 1, heightDp: Int = 52, iconRes: Int = 0, onClick: () -> Unit): View {
    val (bg, fg, stroke) = when (style) {
        0 -> Triple(Pal.accent, Pal.onAccent, 0)
        2 -> Triple(Pal.card2, Pal.text, 0)
        3 -> Triple(Pal.warn, Pal.onWarn, 0)
        4 -> Triple(Color.TRANSPARENT, Pal.warnText, 0xFF5A3A2A.toInt())
        else -> Triple(Color.TRANSPARENT, Pal.text, Pal.border)
    }
    val r = row(8) {
        gravity = Gravity.CENTER
        setPadding(dp(18), 0, dp(18), 0)
        minimumHeight = dp(heightDp)
        ripple(bg, dpf(heightDp / 2f), stroke, if (stroke != 0) dp(1) else 0)
        if (iconRes != 0) addView(icon(iconRes, 22, fg))
        addView(text(label, 15f, fg, bold = style == 0 || style == 3))
        isClickable = true
        setOnClickListener { onClick() }
    }
    return r
}

fun Context.iconButton(res: Int, desc: String, sizeDp: Int = 52, bg: Int = Pal.card2, tint: Int = Pal.text, onClick: () -> Unit): View =
    FrameLayout(this).apply {
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        ripple(bg, dpf(sizeDp / 2f))
        contentDescription = desc
        addView(icon(res, (sizeDp * 0.46).toInt(), tint).apply {
            layoutParams = FrameLayout.LayoutParams(dp((sizeDp * 0.46).toInt()), dp((sizeDp * 0.46).toInt()), Gravity.CENTER)
        })
        isClickable = true
        setOnClickListener { onClick() }
    }

/** Segmented control: returns the view; calls onPick(index). */
fun Context.segmented(options: List<String>, selected: Int, onPick: (Int) -> Unit): LinearLayout {
    val group = row(0) {
        background = rounded(Pal.bg, dpf(16f)); setPadding(dp(4), dp(4), dp(4), dp(4))
    }
    fun render(sel: Int) {
        group.removeAllViews()
        options.forEachIndexed { i, o ->
            group.addView(text(o, 15f, if (i == sel) Pal.onAccent else Pal.soft, bold = i == sel).apply {
                gravity = Gravity.CENTER
                setPadding(dp(16), 0, dp(16), 0)
                minHeight = dp(44)
                background = if (i == sel) rounded(Pal.accent, dpf(12f)) else null
                setOnClickListener { render(i); onPick(i) }
            })
        }
    }
    render(selected)
    return group
}

/** A settings row: title + subtitle on the left, control on the right. */
fun Context.settingRow(title: String, sub: String? = null, control: View? = null, onClick: (() -> Unit)? = null): LinearLayout =
    row(16) {
        setPadding(0, dp(14), 0, dp(14))
        addView(col {
            addView(text(title, 17f))
            if (sub != null) addView(text(sub, 13f, Pal.dim).apply { setPadding(0, dp(3), 0, 0) })
        }, lp(0, WRAP, 1f))
        if (control != null) addView(control)
        if (onClick != null) { isClickable = true; setOnClickListener { onClick() }; background = RippleDrawable(ColorStateList.valueOf(0x22FFFFFF), null, null) }
    }

fun Context.divider(): View = View(this).apply { setBackgroundColor(Pal.line); layoutParams = lp(MATCH, 1) }

fun Context.switchView(on: Boolean, onChange: (Boolean) -> Unit): Switch =
    Switch(this).apply {
        isChecked = on
        thumbTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(Pal.onAccent, Pal.soft))
        trackTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(Pal.accent, Pal.border))
        scaleX = 1.3f; scaleY = 1.3f
        setOnCheckedChangeListener { _, b -> onChange(b) }
    }

fun Context.stepper(value: String, onMinus: () -> String, onPlus: () -> String): LinearLayout {
    lateinit var tv: TextView
    return row(8) {
        addView(iconlessRound("−") { tv.text = onMinus() })
        tv = text(value, 18f, num = true).apply { gravity = Gravity.CENTER; minWidth = dp(90) }
        addView(tv)
        addView(iconlessRound("+") { tv.text = onPlus() })
    }
}

private fun Context.iconlessRound(sym: String, onClick: () -> Unit): TextView =
    text(sym, 22f).apply {
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        ripple(Pal.card2, dpf(24f))
        setOnClickListener { onClick() }
    }

fun Context.slider(max: Int, value: Int, onChange: (Int) -> Unit): SeekBar =
    SeekBar(this).apply {
        this.max = max; progress = value
        progressTintList = ColorStateList.valueOf(Pal.accent); thumbTintList = ColorStateList.valueOf(Pal.accent)
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { if (fromUser) onChange(p) }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
    }

/** Dropdown-looking pill that opens a list dialog. */
fun Activity.chooser(options: List<String>, selected: Int, onPick: (Int) -> Unit): TextView {
    val tv = text("${options.getOrElse(selected) { options[0] }}  ▾", 14f)
    tv.setPadding(dp(14), dp(10), dp(14), dp(10))
    tv.ripple(0, dpf(21f), Pal.border, dp(1))
    tv.setOnClickListener {
        dialog().setItems(options.toTypedArray()) { _, i -> tv.text = "${options[i]}  ▾"; onPick(i) }.show()
    }
    return tv
}

fun Context.dialog(): AlertDialog.Builder = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)

fun Context.chip(label: String, selected: Boolean, color: Int = Pal.accent, onClick: () -> Unit): TextView =
    text(label, 14f, if (selected) color else Pal.soft, bold = selected).apply {
        setPadding(dp(14), dp(10), dp(14), dp(10))
        background = if (selected) rounded((color and 0x00FFFFFF) or 0x22000000, dpf(22f), color, dp(2)) else rounded(0, dpf(22f), Pal.border, dp(1))
        setOnClickListener { onClick() }
    }

/** Horizontal bar 0..1 */
fun Context.bar(frac: Float, color: Int, heightDp: Int = 8): View =
    FrameLayout(this).apply {
        background = rounded(Pal.line, dpf(heightDp / 2f))
        layoutParams = lp(MATCH, dp(heightDp))
        addView(View(context).apply { background = rounded(color, dpf(heightDp / 2f)) },
            FrameLayout.LayoutParams(0, MATCH))
        post {
            getChildAt(0).layoutParams = FrameLayout.LayoutParams((width * frac.coerceIn(0f, 1f)).toInt(), MATCH)
            requestLayout()
        }
    }

/** Common screen shell: back button, title, optional right views, scrollable body. */
fun Activity.screen(title: String, sub: String? = null, scroll: Boolean = true, right: LinearLayout.() -> Unit = {}, body: LinearLayout.() -> Unit): LinearLayout {
    applyWindow(this)
    val root = col(0) { setBackgroundColor(Pal.bg); setPadding(dp(20), dp(16), dp(20), dp(16)) }
    root.addView(row(14) {
        addView(iconButton(R.drawable.ic_back, "Back", 48) { finish() })
        addView(col {
            addView(text(title, 24f, bold = true))
            if (sub != null) addView(text(sub, 14f, Pal.dim))
        }, lp(0, WRAP, 1f))
        right()
    }, lp(MATCH, WRAP).apply { bottomMargin = dp(14) })
    val content = col(0, 14)
    content.body()
    if (scroll) root.addView(ScrollView(this).apply { isFillViewport = true; addView(content) }, lp(MATCH, 0, 1f))
    else root.addView(content, lp(MATCH, 0, 1f))
    setContentView(root)
    return content
}

@Suppress("DEPRECATION")
fun applyWindow(a: Activity) {
    a.window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Pal.bg))
    a.window.statusBarColor = Pal.bg
    a.window.navigationBarColor = Pal.bg
    val s = App.settings
    val decor = a.window.decorView   // make sure the window's decor exists before touching insets
    if (s.hideBars) try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            decor.windowInsetsController?.let {
                it.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            decor.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
        }
    } catch (_: Exception) { }
    val lpw = a.window.attributes
    lpw.screenBrightness = if (Pal.night) s.nightBrightness / 100f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
    a.window.attributes = lpw
}

fun hazardColor(type: String): Int = when (type) {
    HazardType.BUMP -> Pal.warn
    HazardType.HOLE -> Pal.red
    HazardType.ROUGH -> 0xFFB7791F.toInt()
    HazardType.RUMBLE -> 0xFF7C8CFF.toInt()
    HazardType.WATER -> 0xFF29D3F5.toInt()
    HazardType.WORK -> 0xFFFFB547.toInt()
    HazardType.RAIL -> 0xFF5BE39A.toInt()
    else -> 0xFFC9CFDB.toInt()
}

fun hazardIcon(type: String): Int = when (type) {
    HazardType.BUMP -> R.drawable.ic_bump
    HazardType.HOLE -> R.drawable.ic_hole
    HazardType.ROUGH -> R.drawable.ic_rough
    HazardType.RUMBLE -> R.drawable.ic_rumble
    HazardType.WATER -> R.drawable.ic_water
    HazardType.WORK -> R.drawable.ic_work
    HazardType.RAIL -> R.drawable.ic_rail
    else -> R.drawable.ic_other
}

object HazardType {
    const val BUMP = "bump"; const val HOLE = "hole"; const val ROUGH = "rough"; const val RUMBLE = "rumble"
    const val WATER = "water"; const val WORK = "work"; const val RAIL = "rail"; const val OTHER = "other"
    val all = listOf(BUMP, HOLE, ROUGH, RUMBLE, WATER, WORK, RAIL, OTHER)
    fun name(t: String) = when (t) {
        BUMP -> "Speed breaker"; HOLE -> "Pothole"; ROUGH -> "Bad patch"; RUMBLE -> "Rumble strips"
        WATER -> "Waterlogging"; WORK -> "Road work"; RAIL -> "Railway crossing"; else -> "Something else"
    }
    fun spoken(t: String) = when (t) {
        BUMP -> "Speed breaker"; HOLE -> "Pothole"; ROUGH -> "Bad road"; RUMBLE -> "Rumble strips"
        WATER -> "Waterlogging"; WORK -> "Road work"; RAIL -> "Railway crossing"; else -> "Hazard"
    }
}

fun severityName(s: Int) = when (s) { 0 -> "mild"; 2 -> "severe"; else -> "medium" }

fun fmtDist(m: Double): String = if (m < 1000) "${(m / 10).roundToInt() * 10} m" else String.format(java.util.Locale.US, "%.1f km", m / 1000)
