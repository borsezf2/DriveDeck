package com.harsh.drivedeck

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Past drives; pick one to replay its route with the jerk timeline underneath. */
class DriveHistoryActivity : Base() {
    private lateinit var list: LinearLayout
    private lateinit var title: TextView
    private lateinit var sub: TextView
    private lateinit var map: TileMapView
    private lateinit var trace: TraceView
    private lateinit var speedTrace: TraceView
    private lateinit var pos: TextView
    private lateinit var playBtn: View
    private var drives: List<Drive> = emptyList()
    private var sel: Drive? = null
    private var track: List<TrackPt> = emptyList()
    private var events: List<Event> = emptyList()
    private var cursor = 0
    private var playing = false
    private var speed = 10
    private val tf = SimpleDateFormat("h:mm:ss a", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyWindow(this)
        val root = row(16) { setBackgroundColor(Pal.bg); setPadding(dp(20), dp(20), dp(20), dp(20)); gravity = Gravity.TOP }
        list = col(0, 8)
        root.addView(card(14) {
            addView(row(12) { setPadding(dp(4), 0, 0, dp(10)); addView(iconButton(R.drawable.ic_back, "Back", 44) { finish() }); addView(text("Drives", 22f, bold = true), lp(0, WRAP, 1f)) })
            addView(ScrollView(context).apply { addView(list) }, lp(MATCH, 0, 1f))
        }, LinearLayout.LayoutParams(dp(330), MATCH))

        title = text("", 22f, bold = true); sub = text("", 14f, Pal.dim)
        map = TileMapView(this).apply { follow = false }
        pos = text("", 16f, num = true).apply { setPadding(dp(16), dp(10), dp(16), dp(10)); background = rounded(0xEB151A24.toInt(), dpf(22f)) }
        trace = TraceView(this).apply { color = Pal.accent; onScrub = { i -> seek(i) } }
        speedTrace = TraceView(this).apply { color = Pal.amber; zeroLine = false; onScrub = { i -> seek(i) } }
        lateinit var playIcon: android.widget.ImageView
        playBtn = iconButton(R.drawable.ic_play, "Play", 48, Pal.accent, Pal.onAccent) { playing = !playing; playIcon.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play); if (playing) App.main.post(player) }
        playIcon = (playBtn as FrameLayout).getChildAt(0) as android.widget.ImageView

        val main = col(0, 14) {
            addView(row(12) {
                addView(col { addView(title); addView(sub) }, lp(0, WRAP, 1f))
                addView(pill("Rename", 1, 44) { rename() })
                addView(pill("Export", 1, 44) { export() })
                addView(pill("Delete raw data", 4, 44) { deleteRaw() })
            })
            addView(FrameLayout(context).apply {
                background = rounded(0xFF0E131B.toInt(), dpf(24f)); clipToOutline = true
                addView(map); addView(pos, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.START).apply { setMargins(dp(16), dp(16), 0, 0) })
            }, lp(MATCH, 0, 1f))
            addView(card(14) {
                addView(row(10) {
                    addView(playBtn)
                    addView(segmented(listOf("1×", "10×", "60×"), 1) { speed = listOf(1, 10, 60)[it] })
                    addView(pill("‹ Prev jerk", 1, 42) { jump(-1) })
                    addView(pill("Next jerk ›", 1, 42) { jump(1) })
                    addView(View(context), lp(0, 1, 1f))
                    addView(pill("Tag this moment", 3, 42) { tagMoment() })
                })
                addView(FrameLayout(context).apply { background = rounded(Pal.bg, dpf(14f)); setPadding(dp(6), dp(6), dp(6), dp(6)); addView(trace) }, lp(MATCH, dp(90)).apply { topMargin = dp(10) })
                addView(FrameLayout(context).apply { background = rounded(Pal.bg, dpf(10f)); setPadding(dp(6), dp(4), dp(6), dp(4)); addView(speedTrace) }, lp(MATCH, dp(40)).apply { topMargin = dp(6) })
                addView(text("━ vertical jerk   ━ speed   dots = detected events · drag the graph to scrub", 12f, Pal.dim).apply { setPadding(0, dp(6), 0, 0) })
            }, lp(MATCH, WRAP))
        }
        root.addView(main, LinearLayout.LayoutParams(0, MATCH, 1f))
        setContentView(root)
        load()
    }

    private fun load() {
        Thread {
            val d = App.db.drives()
            App.main.post {
                drives = d; renderList()
                if (d.isEmpty()) { title.text = "No drives yet"; sub.text = "Drives are recorded automatically when you move above ${App.settings.minSpeed} km/h." }
                else select(d.first())
            }
        }.start()
    }

    private fun renderList() {
        list.removeAllViews()
        val df = SimpleDateFormat("EEE d MMM · h:mm a", Locale.getDefault())
        for (d in drives) list.addView(col {
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = if (d.id == sel?.id) rounded(Pal.accentTint, dpf(16f), Pal.accent, dp(2)) else rounded(Pal.card2, dpf(16f))
            addView(row { addView(text(d.title, 15f, bold = true), lp(0, WRAP, 1f)); addView(text(String.format(Locale.US, "%.1f km", d.meters / 1000), 15f, num = true)) })
            addView(row { addView(text(df.format(Date(d.start)), 13f, Pal.dim), lp(0, WRAP, 1f)); addView(text("${d.jerks} jerks", 13f, Pal.dim)) })
            setOnClickListener { select(d) }
        })
    }

    private fun select(d: Drive) {
        sel = d; playing = false; cursor = 0; renderList()
        val df = SimpleDateFormat("EEE d MMM, h:mm a", Locale.getDefault()); val ef = SimpleDateFormat("h:mm a", Locale.getDefault())
        title.text = "${d.title} · ${df.format(Date(d.start))}–${ef.format(Date(d.end))}"
        sub.text = String.format(Locale.US, "%.1f km · %d min · %d jerks · %d alerts · %d new hazards · raw data %s", d.meters / 1000, (d.end - d.start) / 60000, d.jerks, d.alerts, d.newHazards,
            if (d.rawFile != null && File(d.rawFile).exists()) "${d.rawBytes / 1_000_000} MB" else "none")
        Thread {
            val t = App.db.track(d.id)
            val ev = App.db.events("driveId=? AND status!='ignored'", arrayOf(d.id.toString()), "t ASC")
            App.main.post { track = t; events = ev; show() }
        }.start()
    }

    private fun show() {
        if (track.isEmpty()) return
        val lines = ArrayList<MapLine>()
        var cur = ArrayList<Pair<Double, Double>>(); var col = TileMapView.roughColor(track[0].rough)
        for (p in track) {
            val c = TileMapView.roughColor(p.rough)
            if (c != col && cur.size >= 2) { lines += MapLine(cur, col, 7f); cur = arrayListOf(cur.last()) }
            col = c; cur.add(p.lat to p.lon)
        }
        if (cur.size >= 2) lines += MapLine(cur, col, 7f)
        map.lines = lines
        map.pins = events.map { MapPin(it.id, it.lat, it.lon, it.type, it.status == "pending") }
        map.post { map.fit(track.map { it.lat to it.lon }) }
        map.onPinTap = { p -> startActivity(Intent(this, EventDetailActivity::class.java).putExtra("id", p.id)) }
        trace.data = FloatArray(track.size) { track[it].peak.coerceAtMost(2f) }
        trace.zeroLine = false
        speedTrace.data = FloatArray(track.size) { track[it].speed }
        trace.markers = events.map { e -> track.indexOfFirst { it.t >= e.t }.coerceAtLeast(0) to hazardColor(e.type) }
        seek(0)
    }

    private fun seek(i: Int) {
        if (track.isEmpty()) return
        cursor = i.coerceIn(0, track.size - 1)
        val p = track[cursor]
        map.marker = p.lat to p.lon
        trace.cursor = cursor; speedTrace.cursor = cursor
        pos.text = "${tf.format(Date(p.t))} · ${p.speed.roundToInt()} km/h"
    }

    private fun jump(dir: Int) {
        val idx = trace.markers.map { it.first }.sorted()
        val target = if (dir > 0) idx.firstOrNull { it > cursor } else idx.lastOrNull { it < cursor }
        if (target != null) { seek(target); val p = track[target]; map.centerOn(p.lat, p.lon, 17.5) } else toast("No more jerks that way")
    }

    private val player = object : Runnable {
        override fun run() {
            if (!playing || track.isEmpty()) return
            if (cursor >= track.size - 1) { playing = false; return }
            seek(cursor + 1)
            App.main.postDelayed(this, (1000L / speed).coerceAtLeast(16))
        }
    }

    private fun tagMoment() {
        if (track.isEmpty()) return
        val p = track[cursor]
        startActivity(Intent(this, QuickTagActivity::class.java).putExtra("lat", p.lat).putExtra("lon", p.lon).putExtra("t", p.t).putExtra("drive", sel?.id ?: 0L))
    }

    private fun rename() {
        val d = sel ?: return
        val input = android.widget.EditText(this).apply { setText(d.title); setTextColor(Pal.text) }
        dialog().setTitle("Name this drive").setView(input).setPositiveButton("Save") { _, _ -> App.db.renameDrive(d.id, input.text.toString()); load() }.setNegativeButton("Cancel", null).show()
    }

    private fun deleteRaw() {
        val d = sel ?: return
        dialog().setTitle("Delete raw sensor data for this drive?").setMessage("The route, detected events and hazards are kept.")
            .setPositiveButton("Delete") { _, _ -> d.rawFile?.let { File(it).delete() }; App.db.clearRaw(d.id); toast("Raw data deleted"); load() }
            .setNegativeButton("Cancel", null).show()
    }

    private fun export() {
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/csv").putExtra(Intent.EXTRA_TITLE, "drive-${sel?.id}.csv"), 31)
    }

    @Deprecated("Deprecated in Android")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri: Uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        val sb = StringBuilder("time_ms,lat,lon,speed_kmh,heading,rough_g,peak_g,event\n")
        val evAt = events.associateBy { e -> track.indexOfFirst { it.t >= e.t } }
        track.forEachIndexed { i, p -> sb.append("${p.t},${p.lat},${p.lon},${p.speed},${p.bearing},${p.rough},${p.peak},${evAt[i]?.type ?: ""}\n") }
        try { contentResolver.openOutputStream(uri)?.use { it.write(sb.toString().toByteArray()) }; toast("Exported") } catch (e: Exception) { toast("Export failed") }
    }

    override fun onDestroy() { playing = false; App.main.removeCallbacks(player); super.onDestroy() }
}
