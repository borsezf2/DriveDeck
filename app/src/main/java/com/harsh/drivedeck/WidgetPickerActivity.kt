package com.harsh.drivedeck

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject

/** Add widget: categories, catalogue, size choice. Returns type/w/h/opts to the home screen. */
class WidgetPickerActivity : Base() {
    private var category = "All widgets"
    private var selected: WidgetInfo = WidgetCatalog.all[0]
    private var size = 1
    private lateinit var grid: GridLayout
    private lateinit var detail: LinearLayout
    private val navViews = mutableListOf<TextView>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyWindow(this)
        val root = row(20) { setBackgroundColor(0xFF06080C.toInt()); setPadding(dp(24), dp(24), dp(24), dp(24)); gravity = Gravity.TOP }
        val cats = listOf("All widgets") + WidgetCatalog.all.map { it.category }.distinct()
        root.addView(card(12) {
            addView(row(12) { setPadding(dp(8), 0, 0, dp(14)); addView(iconButton(R.drawable.ic_back, "Back", 44) { finish() }); addView(text("Add widget", 20f, bold = true)) })
            for (c in cats) {
                val tv = text(c, 16f).apply { setPadding(dp(16), 0, dp(16), 0); gravity = Gravity.CENTER_VERTICAL; minHeight = dp(52); setOnClickListener { category = c; render() } }
                navViews += tv; addView(tv)
            }
            addView(View(context), lp(MATCH, 0, 1f))
            addView(text("Speedometer, music and clock are still here if you ever want them back.", 13f, Pal.dim).apply { setPadding(dp(16), dp(12), dp(16), 0) })
        }, LinearLayout.LayoutParams(dp(250), MATCH))
        grid = GridLayout(this).apply { columnCount = 3 }
        root.addView(ScrollView(this).apply { addView(grid) }, LinearLayout.LayoutParams(0, MATCH, 1f))
        detail = card(22) { }
        root.addView(detail, LinearLayout.LayoutParams(dp(300), MATCH))
        setContentView(root)
        render()
    }

    private fun render() {
        navViews.forEach { val on = it.text == category; it.setTextColor(if (on) Pal.accent else Pal.soft); it.background = if (on) rounded(Pal.card2, dpf(14f)) else null }
        grid.removeAllViews()
        val items = WidgetCatalog.all.filter { category == "All widgets" || it.category == category }
        for (w in items) {
            val on = w.type == selected.type
            val cell = col(0, 8) {
                setPadding(dp(16), dp(16), dp(16), dp(16))
                background = if (on) rounded(Pal.card, dpf(20f), Pal.accent, dp(2)) else rounded(Pal.card, dpf(20f))
                addView(row(10) {
                    gravity = Gravity.CENTER; minimumHeight = dp(80); background = rounded(Pal.card2, dpf(14f))
                    addView(icon(previewIcon(w.type), 40, Pal.accent))
                })
                addView(row(8) { addView(text(w.name, 16f, bold = true)); if (w.obd) addView(text("OBD", 11f, Pal.warnText, bold = true).apply { setPadding(dp(6), dp(2), dp(6), dp(2)); background = rounded(0, dpf(8f), Pal.warn, dp(1)) }) })
                addView(text(w.desc, 13f, Pal.dim))
                setOnClickListener { selected = w; size = 1; render() }
            }
            grid.addView(cell, GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f)).apply { width = 0; setMargins(dp(7), dp(7), dp(7), dp(7)) })
        }
        renderDetail()
    }

    private fun previewIcon(t: String) = when (t) {
        "next_hazard", "road_score" -> R.drawable.ic_bump; "road_ahead" -> R.drawable.ic_road; "map" -> R.drawable.ic_map
        "today" -> R.drawable.ic_history; "tag_button" -> R.drawable.ic_tag; "engine", "gauge" -> R.drawable.ic_engine
        "speed" -> R.drawable.ic_target; "clock" -> R.drawable.ic_history; "now_playing" -> R.drawable.ic_music; else -> R.drawable.ic_apps
    }

    private fun sizes(w: WidgetInfo) = listOf((w.w - 1).coerceAtLeast(2) to (w.h - 1).coerceAtLeast(1), w.w to w.h, (w.w + 2).coerceAtMost(12) to (w.h + 1).coerceAtMost(7))

    private fun renderDetail() {
        detail.removeAllViews()
        val w = selected
        detail.addView(label("Selected"))
        detail.addView(text(w.name, 24f, bold = true).apply { setPadding(0, dp(10), 0, dp(6)) })
        detail.addView(text(w.desc + if (w.obd) ". Needs an OBD-II adapter; shows “--” until connected." else ".", 14f, Pal.soft))
        detail.addView(label("Size").apply { setPadding(0, dp(18), 0, dp(8)) })
        val sz = sizes(w)
        detail.addView(segmented(sz.map { "${it.first}×${it.second}" }, size) { size = it })
        detail.addView(View(this), lp(MATCH, 0, 1f))
        detail.addView(text("Placed in the first free space. Move it afterwards.", 13f, Pal.dim).apply { setPadding(0, 0, 0, dp(12)) })
        detail.addView(pill("Add to home", 0, 56) {
            val (ww, hh) = sizes(selected)[size]
            setResult(RESULT_OK, Intent().putExtra("type", selected.type).putExtra("w", ww).putExtra("h", hh).putExtra("opts", JSONObject().toString()))
            finish()
        })
    }
}
