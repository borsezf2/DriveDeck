package com.harsh.drivedeck

import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** All apps: search, A–Z or most used, hidden list, long-press menu. */
class AppsActivity : Base() {
    private class Entry(val label: String, val cn: ComponentName) { var icon: Drawable? = null }
    private var all: List<Entry> = emptyList()
    private var shown: List<Entry> = emptyList()
    private var query = ""
    private var sortUsed = false
    private var showHidden = false
    private lateinit var grid: GridView
    private lateinit var chips: LinearLayout
    private val adapter = Adapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyWindow(this)
        all = installedApps(this).map { Entry(it.first, it.second) }
        val root = col(0, 16) { setBackgroundColor(Pal.bg); setPadding(dp(32), dp(24), dp(32), dp(24)) }
        root.addView(row(14) {
            addView(iconButton(R.drawable.ic_back, "Back", 52) { finish() })
            addView(row(12) {
                setPadding(dp(20), 0, dp(20), 0); background = rounded(Pal.card, dpf(28f))
                addView(icon(R.drawable.ic_search, 20, Pal.dim))
                addView(EditText(context).apply {
                    hint = "Search apps"; setHintTextColor(Pal.dim); setTextColor(Pal.text); background = null; textSize = 17f; isSingleLine = true
                    addTextChangedListener(object : TextWatcher {
                        override fun afterTextChanged(s: Editable?) { query = s.toString(); filter() }
                        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    })
                }, lp(0, WRAP, 1f))
            }, lp(0, dp(56), 1f))
            addView(segmented(listOf("A–Z", "Most used"), 0) { sortUsed = it == 1; filter() })
        })
        chips = row(10); root.addView(chips)
        grid = GridView(this).apply {
            numColumns = GridView.AUTO_FIT; columnWidth = dp(130); stretchMode = GridView.STRETCH_COLUMN_WIDTH; verticalSpacing = dp(14)
            adapter = this@AppsActivity.adapter
            setOnItemClickListener { _, _, pos, _ -> open(shown[pos]) }
            setOnItemLongClickListener { _, _, pos, _ -> menu(shown[pos]); true }
        }
        root.addView(grid, lp(MATCH, 0, 1f))
        setContentView(root)
        filter()
    }

    private fun filter() {
        val hidden = App.settings.hiddenApps
        var l = all.filter { (it.cn.flattenToString() in hidden) == showHidden }
        if (query.isNotBlank()) l = l.filter { it.label.contains(query, true) }
        if (sortUsed) l = l.sortedByDescending { App.settings.sp.getInt("used_" + it.cn.packageName, 0) }
        shown = l
        chips.removeAllViews()
        chips.addView(chip("All · ${all.size - hidden.size}", !showHidden) { showHidden = false; filter() })
        chips.addView(chip("Hidden · ${hidden.size}", showHidden) { showHidden = true; filter() })
        adapter.notifyDataSetChanged()
    }

    private fun open(e: Entry) {
        App.settings.put("used_" + e.cn.packageName, App.settings.sp.getInt("used_" + e.cn.packageName, 0) + 1)
        launchApp(this, e.cn); finish()
    }

    private fun menu(e: Entry) {
        val s = App.settings
        val key = e.cn.flattenToString()
        val pinned = key in s.dock; val hidden = key in s.hiddenApps
        val items = arrayOf(if (pinned) "Remove from bottom bar" else "Pin to bottom bar", "Open on car start", if (hidden) "Show in this list" else "Hide from this list", "App info")
        dialog().setTitle(e.label).setItems(items) { _, i ->
            when (i) {
                0 -> if (pinned) s.dock = s.dock - key else if (s.dock.size >= 8) toast("Bottom bar is full (8)") else { s.dock = s.dock + key; toast("${e.label} pinned") }
                1 -> { s.startApp = e.cn.packageName; toast("${e.label} will open when the car starts") }
                2 -> { s.hiddenApps = if (hidden) s.hiddenApps - key else s.hiddenApps + key; filter() }
                3 -> startActivity(Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + e.cn.packageName)))
            }
        }.show()
    }

    private inner class Adapter : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(p: Int): Any = shown[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, convert: View?, parent: ViewGroup?): View {
            val cell = (convert as? LinearLayout) ?: col {
                gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(6), dp(12), dp(6), dp(12))
                addView(ImageView(context), LinearLayout.LayoutParams(dp(72), dp(72)))
                addView(text("", 15f, lines = 2).apply { gravity = Gravity.CENTER; setPadding(0, dp(8), 0, 0) })
            }
            val e = shown[p]
            val ic = e.icon ?: try { packageManager.getActivityIcon(e.cn) } catch (x: Exception) { null }.also { e.icon = it }
            (cell.getChildAt(0) as ImageView).setImageDrawable(ic)
            (cell.getChildAt(1) as TextView).text = e.label
            return cell
        }
    }
}
