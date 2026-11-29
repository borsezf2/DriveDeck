package com.harsh.drivedeck

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** A hazard built from many passes: pass scatter, confidence over time, votes, merge / split / lock. */
class ClusterDetailActivity : Base() {
    private lateinit var c: Cluster

    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState) }

    override fun onResume() {
        super.onResume()
        c = App.db.cluster(intent.getLongExtra("id", 0)) ?: return finish()
        build()
    }

    private fun build() {
        applyWindow(this)
        val passes = App.db.passes(c.id)
        val events = App.db.events("clusterId=?", arrayOf(c.id.toString()), "t ASC")
        val df = SimpleDateFormat("d MMM", Locale.getDefault())
        val root = col(0, 14) { setBackgroundColor(Pal.bg); setPadding(dp(20), dp(16), dp(20), dp(16)) }
        root.addView(row(14) {
            addView(iconButton(R.drawable.ic_back, "Back", 44) { finish() })
            addView(col {
                addView(text("${HazardType.name(c.type)} · ${Geo.fmtCoord(c.lat, c.lon)}", 22f, bold = true))
                addView(text("Cluster #${c.id} · built from ${passes.size} drives past this spot since ${df.format(Date(c.created))}", 14f, Pal.dim))
            }, lp(0, WRAP, 1f))
            for (st in listOf("candidate", "likely", "confirmed", "fading")) {
                val on = c.state == st
                addView(text(st.replaceFirstChar { it.uppercase() }, 13f, if (on) Pal.ok else Pal.dim, bold = on).apply {
                    setPadding(dp(12), dp(7), dp(12), dp(7)); background = if (on) rounded(Pal.okBg, dpf(17f), Pal.ok, dp(1)) else rounded(0, dpf(17f), Pal.border, dp(1))
                })
            }
        })

        val body = row(14) { gravity = Gravity.TOP }
        // pass scatter
        val hits = passes.count { it.hit }; val misses = passes.size - hits
        val first = events.firstOrNull()
        body.addView(card(18) {
            addView(label("Every pass, zoomed in (30 × 30 m)"))
            addView(PassPlotView(context).apply {
                centerLat = c.lat; centerLon = c.lon; accNow = c.acc.coerceIn(1f, 15f); accFirst = (first?.acc ?: 11f).coerceIn(3f, 15f)
                points = passes.map { (it.lat to it.lon) to it.hit }
                background = rounded(Pal.bg, dpf(18f))
            }, lp(MATCH, 0, 1f).apply { topMargin = dp(10); bottomMargin = dp(10) })
            addView(text("●  Felt it · $hits      ○  Drove over, nothing · $misses\nNow ±${c.acc.roundToInt()} m (first pass ±${(first?.acc ?: 11f).roundToInt()} m)", 13f, Pal.soft))
        }, LinearLayout.LayoutParams(dp(380), MATCH))

        // confidence
        body.addView(card(18) {
            addView(row { addView(label("Confidence over time"), lp(0, WRAP, 1f)); addView(text("${(c.confidence * 100).roundToInt()}%", 40f, if (c.confidence >= 0.8) Pal.ok else Pal.amber, num = true)) })
            addView(ConfidenceChart(context).apply { this.passes = passes; background = rounded(Pal.bg, dpf(16f)) }, lp(MATCH, 0, 1f).apply { topMargin = dp(10) })
            addView(text("green line = confirmed (80%)", 11f, Pal.dim))
            val peak = events.filter { it.source == "auto" }.map { maxOf(it.peakUp, -it.peakDown) }.average().let { if (it.isNaN()) 0.0 else it }
            addView(row(8) {
                for ((v, l) in listOf(String.format(Locale.US, "+%.2f g", peak) to "typical peak · $hits hits", "±${c.acc.roundToInt()} m" to "position", (if (c.lengthM > 0) "${c.lengthM.roundToInt()} m long" else if (c.bothWays) "both ways" else "one way") to "extent"))
                    addView(col { setPadding(dp(12), dp(10), dp(12), dp(10)); background = rounded(Pal.card2, dpf(14f)); addView(text(v, 18f, num = true)); addView(text(l, 12f, Pal.dim)) }, lp(0, WRAP, 1f))
            }, lp(MATCH, WRAP).apply { topMargin = dp(10) })
            addView(text("Each hit within ${App.settings.clusterRadius} m joins this cluster and pulls the pin to the average. Driving over with nothing felt lowers confidence. Miss it ${App.settings.fadeMisses} times in a row and it fades — probably fixed.", 13f, Pal.soft).apply { setPadding(0, dp(10), 0, 0) })
        }, LinearLayout.LayoutParams(0, MATCH, 1f))

        // votes + actions
        val right = col(0, 14) {
            addView(label("What the passes say"))
            val total = c.votes.values.sum().coerceAtLeast(1)
            for ((t, n) in c.votes.entries.sortedByDescending { it.value }) {
                addView(row { addView(text(HazardType.name(t), 14f), lp(0, WRAP, 1f)); addView(text("$n of $total", 14f, num = true)) })
                addView(bar(n / total.toFloat(), hazardColor(t)))
            }
            addView(row { addView(text("Your own label", 14f, Pal.dim), lp(0, WRAP, 1f)); addView(text(c.userType?.let { HazardType.name(it) + " ✓" } ?: "—", 14f)) })
            addView(divider())
            val lf = SimpleDateFormat("d MMM, h:mm a", Locale.getDefault())
            for ((k, v) in listOf("Last felt" to (if (c.lastHit > 0) lf.format(Date(c.lastHit)) else "—"), "Direction" to (if (c.bothWays) "both ways" else "one way"), "Alerts given" to "${c.alerts}", "Severity" to severityName(c.severity)))
                addView(row { addView(text(k, 14f, Pal.soft), lp(0, WRAP, 1f)); addView(text(v, 14f)) })
            val near = App.db.clustersNear(c.lat, c.lon, 40.0).filter { it.id != c.id && Geo.dist(c.lat, c.lon, it.lat, it.lon) < 35 }
                .minByOrNull { Geo.dist(c.lat, c.lon, it.lat, it.lon) }
            if (near != null) addView(text("A ${HazardType.name(near.type).lowercase()} cluster ${Geo.dist(c.lat, c.lon, near.lat, near.lon).roundToInt()} m away may be the same one. Merge them?", 13f, Pal.soft).apply {
                setPadding(dp(12), dp(12), dp(12), dp(12)); background = rounded(Pal.card2, dpf(14f))
            })
            addView(View(context), lp(MATCH, 0, 1f))
            if (near != null) addView(pill("Merge with nearby", 0) { Clusterer.merge(c, near); toast("Merged"); recreate() })
            addView(row(8) {
                addView(pill("Split", 1, 46) { if (Clusterer.split(c)) { toast("Split into two"); recreate() } else toast("Needs at least 2 separate hits") }, lp(0, WRAP, 1f))
                addView(pill(if (c.locked) "Unlock" else "Lock as confirmed", 1, 46) { c.locked = !c.locked; Clusterer.updateState(c); App.db.updateCluster(c); recreate() }, lp(0, WRAP, 1f))
            })
            addView(row(8) {
                addView(pill("Change type", 1, 46) {
                    dialog().setItems(HazardType.all.map { HazardType.name(it) }.toTypedArray()) { _, i -> c.userType = HazardType.all[i]; c.type = c.userType!!; App.db.updateCluster(c); recreate() }.show()
                }, lp(0, WRAP, 1f))
                addView(pill("Delete", 4, 46) {
                    dialog().setTitle("Delete this hazard and its passes?").setPositiveButton("Delete") { _, _ -> App.db.deleteCluster(c.id); finish() }.setNegativeButton("Cancel", null).show()
                }, lp(0, WRAP, 1f))
            })
            val lastEv = events.lastOrNull()
            if (lastEv != null) addView(pill("See each pass's sensor data", 2, 46) { startActivity(Intent(this@ClusterDetailActivity, EventDetailActivity::class.java).putExtra("id", lastEv.id)) })
        }
        body.addView(card(18) { addView(ScrollView(context).apply { isFillViewport = true; addView(right) }, lp(MATCH, MATCH)) }, LinearLayout.LayoutParams(dp(340), MATCH))
        root.addView(body, lp(MATCH, 0, 1f))
        setContentView(root)
    }
}
