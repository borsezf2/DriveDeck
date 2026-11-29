package com.harsh.drivedeck

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Full road map: road quality, all hazards, filters, nearest-first list. Also used as a pin picker. */
class RoadMapActivity : Base() {
    private lateinit var map: TileMapView
    private lateinit var listBox: LinearLayout
    private lateinit var card: LinearLayout
    private val show = mutableSetOf(HazardType.BUMP, HazardType.HOLE, HazardType.ROUGH, "other")
    private var source = 0   // 0 all, 1 auto, 2 mine
    private var colourRoads = true
    private var all: List<Cluster> = emptyList()
    private var pickFor = 0L
    private lateinit var compass: TextView
    private val liveL: () -> Unit = { if (Live.lat != 0.0) map.setYou(Live.lat, Live.lon, Live.heading, Live.acc) }
    private fun updateCompass() { compass.text = if (map.headingUp) "▲" else "N"; compass.rotation = 0f; compass.setTextColor(if (map.headingUp) Pal.accent else Pal.text) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pickFor = intent.getLongExtra("pick_cluster", 0L)
        applyWindow(this)
        val root = row(16) { setBackgroundColor(Pal.bg); setPadding(dp(20), dp(20), dp(20), dp(20)); gravity = Gravity.TOP }

        // filters
        root.addView(card(18) {
            addView(row(12) { addView(iconButton(R.drawable.ic_back, "Back", 44) { finish() }); addView(text(if (pickFor > 0) "Move pin" else "Road map", 22f, bold = true)) })
            if (pickFor > 0) {
                addView(text("Drag the map so the cross sits on the hazard, then tap Save.", 15f, Pal.soft).apply { setPadding(0, dp(14), 0, dp(14)) })
                addView(pill("Save position", 0) { savePick() })
                addView(View(context), lp(MATCH, 0, 1f))
                return@card
            }
            addView(label("Show").apply { setPadding(0, dp(16), 0, dp(6)) })
            for ((t, name) in listOf(HazardType.BUMP to "Speed breakers", HazardType.HOLE to "Potholes", HazardType.ROUGH to "Bad patches", "other" to "Other tags")) {
                addView(row(10) {
                    setPadding(dp(12), 0, dp(12), 0); background = rounded(Pal.card2, dpf(14f)); minimumHeight = dp(48)
                    addView(CheckBox(context).apply { isChecked = t in show; buttonTintList = android.content.res.ColorStateList.valueOf(hazardColor(t)); setOnCheckedChangeListener { _, b -> if (b) show += t else show -= t; render() } })
                    addView(View(context).apply { background = rounded(hazardColor(t), dpf(6f)) }, LinearLayout.LayoutParams(dp(12), dp(12)))
                    addView(text(name, 15f), lp(0, WRAP, 1f))
                    addView(text("", 15f, Pal.dim, num = true).apply { tag = "count_$t" })
                }, lp(MATCH, WRAP).apply { topMargin = dp(8) })
            }
            addView(label("Source").apply { setPadding(0, dp(14), 0, dp(6)) })
            addView(segmented(listOf("All", "Auto", "My tags"), 0) { source = it; render() })
            addView(row(10) {
                setPadding(0, dp(12), 0, 0)
                addView(CheckBox(context).apply { isChecked = true; buttonTintList = android.content.res.ColorStateList.valueOf(Pal.accent); setOnCheckedChangeListener { _, b -> colourRoads = b; loadLines() } })
                addView(text("Colour roads by quality", 15f, Pal.soft))
            })
            addView(View(context), lp(MATCH, 0, 1f))
            addView(row(10) { addView(legend(0xFF3FBF7F.toInt(), "Smooth")); addView(legend(Pal.amber, "Rough")); addView(legend(Pal.red, "Very rough")) })
        }, LinearLayout.LayoutParams(dp(280), MATCH))

        // map
        map = TileMapView(this)
        card = col(0, 8) { background = rounded(Pal.card, dpf(20f)); setPadding(dp(16), dp(16), dp(16), dp(16)); visibility = View.GONE; elevation = dpf(8f) }
        val mapBox = FrameLayout(this).apply {
            background = rounded(0xFF0E131B.toInt(), dpf(24f)); clipToOutline = true
            addView(map)
            addView(iconButton(R.drawable.ic_target, "Centre on me", 48, 0xEB151A24.toInt(), Pal.accent) { map.follow = true; if (Live.lat != 0.0) map.setYou(Live.lat, Live.lon, Live.heading, Live.acc) },
                FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.END).apply { setMargins(0, dp(16), dp(16), 0) })
            compass = text("N", 16f, Pal.text, bold = true).apply {
                gravity = Gravity.CENTER; background = rounded(0xEB151A24.toInt(), dpf(24f)); contentDescription = "North up or direction up"
                setOnClickListener {
                    App.settings.headingUp = !App.settings.headingUp; map.headingUp = App.settings.headingUp
                    if (map.headingUp) { map.follow = true; map.setYou(Live.lat, Live.lon, Live.heading, Live.acc) }
                    toast(if (map.headingUp) "Map turns with you" else "North up"); updateCompass()
                }
            }
            addView(compass, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.END).apply { setMargins(0, dp(72), dp(16), 0) })
            addView(card, FrameLayout.LayoutParams(dp(320), WRAP, Gravity.BOTTOM or Gravity.START).apply { setMargins(dp(16), 0, 0, dp(40)) })
            if (pickFor > 0) addView(text("+", 44f, Pal.text).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(dp(60), dp(60), Gravity.CENTER))
        }
        root.addView(mapBox, LinearLayout.LayoutParams(0, MATCH, 1f))

        // list
        if (pickFor == 0L) {
            listBox = col(0, 10)
            root.addView(card(18) {
                addView(label("On your road · nearest first"))
                addView(ScrollView(context).apply { addView(listBox) }, lp(MATCH, 0, 1f).apply { topMargin = dp(10) })
                addView(row { tag = "stats" })
            }, LinearLayout.LayoutParams(dp(300), MATCH))
        } else listBox = col()
        setContentView(root)

        map.headingUp = App.settings.headingUp && pickFor == 0L
        map.onBearingChanged = { b -> if (map.headingUp) compass.rotation = -b }
        updateCompass()
        map.onPinTap = { p -> showCard(all.firstOrNull { it.id == p.id }) }
        map.onMapTap = { _, _ -> card.visibility = View.GONE; map.selectedPin = 0 }
        map.onUserMoved = { loadLinesSoon() }
        val start = if (pickFor > 0) App.db.cluster(pickFor) else null
        if (start != null) { map.follow = false; map.centerOn(start.lat, start.lon, 19.0) }
        else if (Live.lat != 0.0) map.centerOn(Live.lat, Live.lon, 15.5)
        else map.centerOn(App.settings.sp.getFloat("last_lat", 22.72f).toDouble(), App.settings.sp.getFloat("last_lon", 75.86f).toDouble(), 14.0)
        load()
    }

    private fun legend(c: Int, t: String) = row(6) { addView(View(context).apply { background = rounded(c, dpf(3f)) }, LinearLayout.LayoutParams(dp(24), dp(5))); addView(text(t, 12f, Pal.dim)) }

    private fun load() {
        Thread {
            val list = App.db.clusters("state NOT IN ('removed','rejected','filtered')")
            App.main.post { all = list; render() }
        }.start()
        loadLines()
    }

    private var linesPending = false
    private fun loadLinesSoon() { if (linesPending) return; linesPending = true; App.main.postDelayed({ linesPending = false; loadLines() }, 600) }

    private fun loadLines() {
        if (!colourRoads) { map.lines = emptyList(); return }
        val (la1, lo1) = map.screenToLatLon(0f, 0f); val (la2, lo2) = map.screenToLatLon(map.width.toFloat(), map.height.toFloat())
        if (map.width == 0) { map.post { loadLines() }; return }
        Thread {
            val lines = TileMapView.qualityLines(minOf(la1, la2), maxOf(la1, la2), minOf(lo1, lo2), maxOf(lo1, lo2))
            App.main.post { map.lines = lines }
        }.start()
    }

    private fun bucket(t: String) = if (t == HazardType.BUMP || t == HazardType.HOLE || t == HazardType.ROUGH) t else "other"

    private fun render() {
        val vis = all.filter { bucket(it.type) in show }.filter {
            when (source) { 1 -> it.manual == 0 && !it.mine; 2 -> it.manual > 0 || it.mine; else -> true }
        }
        map.pins = vis.map { MapPin(it.id, it.lat, it.lon, it.type, !it.mine && (it.state == "candidate" || it.state == "fading"), mine = it.mine) }
        for (t in listOf(HazardType.BUMP, HazardType.HOLE, HazardType.ROUGH, "other"))
            window.decorView.findViewWithTag<TextView>("count_$t")?.text = "${all.count { bucket(it.type) == t }}"
        if (pickFor > 0) return
        listBox.removeAllViews()
        val lat = if (Live.lat != 0.0) Live.lat else map.centerLat; val lon = if (Live.lon != 0.0) Live.lon else map.centerLon
        val ahead = Live.ahead.map { it.cluster.id to it.along }.toMap()
        val sorted = vis.sortedBy { ahead[it.id] ?: (100000 + Geo.dist(lat, lon, it.lat, it.lon)) }.take(40)
        for (c in sorted) {
            val d = ahead[c.id] ?: Geo.dist(lat, lon, c.lat, c.lon)
            listBox.addView(col {
                setPadding(dp(14), dp(12), dp(14), dp(12)); ripple(Pal.card2, dpf(16f))
                addView(row { addView(text(HazardType.name(c.type), 15f), lp(0, WRAP, 1f)); addView(text(fmtDist(d), 15f, if (c.id in ahead && d < 200) Pal.warnText else Pal.text, num = true)) })
                addView(text(if (c.mine) "★ Marked by you" else "${c.state.replaceFirstChar { it.uppercase() }} · seen ${c.hits}×${if (c.manual > 0) " · my tag" else ""}", 13f, if (c.mine) Pal.accent else Pal.dim))
                setOnClickListener { map.follow = false; map.centerOn(c.lat, c.lon, 18.0); showCard(c) }
            })
        }
        if (sorted.isEmpty()) listBox.addView(text("No hazards saved yet. Drive with DriveDeck recording, or tap TAG ROAD.", 15f, Pal.dim))
        val km = App.db.count("SELECT CAST(SUM(meters)/1000 AS INTEGER) FROM drives")
        (window.decorView.findViewWithTag<LinearLayout>("stats"))?.let { st ->
            st.removeAllViews()
            st.addView(col { addView(text("${all.size}", 26f, num = true)); addView(text("hazards saved", 13f, Pal.dim)) }, lp(0, WRAP, 1f))
            st.addView(col { addView(text("$km", 26f, num = true)); addView(text("km recorded", 13f, Pal.dim)) }, lp(0, WRAP, 1f))
        }
    }

    private fun showCard(c: Cluster?) {
        if (c == null) return
        map.selectedPin = c.id
        card.removeAllViews()
        card.addView(row(10) { addView(View(context).apply { background = rounded(hazardColor(c.type), dpf(6f)) }, LinearLayout.LayoutParams(dp(12), dp(12))); addView(text("${HazardType.name(c.type)} · ${severityName(c.severity)}", 18f, bold = true)) })
        val df = SimpleDateFormat("d MMM, h:mm a", Locale.getDefault())
        card.addView(text("${if (c.mine) "★ Confirmed by your voice" else if (c.manual > 0) "Tagged by you" else "Auto-detected"} · seen ${c.hits}× · ${(c.confidence * 100).toInt()}% sure\nLast ${df.format(Date(c.lastSeen))}", 14f, Pal.dim))
        card.addView(row(8) {
            addView(pill("Open & edit", 0, 44) { startActivity(Intent(this@RoadMapActivity, ClusterDetailActivity::class.java).putExtra("id", c.id)) }, lp(0, WRAP, 1f))
            addView(pill("Fixed now", 1, 44) {
                c.state = "removed"; App.db.updateCluster(c); card.visibility = View.GONE; toast("Marked as fixed"); load()
            })
        })
        card.visibility = View.VISIBLE
    }

    private fun savePick() {
        val c = App.db.cluster(pickFor) ?: return finish()
        c.lat = map.centerLat; c.lon = map.centerLon; c.locked = true; c.acc = 3f
        Clusterer.updateState(c); App.db.updateCluster(c)
        toast("Position saved"); finish()
    }

    override fun onResume() { super.onResume(); Live.listen(liveL); if (::map.isInitialized && Live.lat != 0.0) map.setYou(Live.lat, Live.lon, Live.heading, Live.acc); if (::map.isInitialized) load() }
    override fun onPause() { super.onPause(); Live.unlisten(liveL) }
}
