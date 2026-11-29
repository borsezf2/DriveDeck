package com.harsh.drivedeck

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONObject

data class Drive(
    val id: Long, val start: Long, val end: Long, val meters: Double, val jerks: Int, val alerts: Int,
    val newHazards: Int, val title: String, val rawFile: String?, val rawBytes: Long
)

data class TrackPt(val t: Long, val lat: Double, val lon: Double, val speed: Float, val bearing: Float, val rough: Float, val peak: Float)

data class Event(
    var id: Long = 0, var driveId: Long = 0, var t: Long = 0, var lat: Double = 0.0, var lon: Double = 0.0,
    var acc: Float = 10f, var speed: Float = 0f, var bearing: Float = 0f,
    var type: String = HazardType.BUMP, var autoType: String = HazardType.BUMP,
    var pBump: Float = 0f, var pHole: Float = 0f, var pRough: Float = 0f,
    var severity: Int = 1, var peakUp: Float = 0f, var peakDown: Float = 0f, var duration: Float = 0f,
    var peaks: Int = 1, var slowed: Float = 0f, var source: String = "auto", var status: String = "pending",
    var reason: String? = null, var clusterId: Long = 0, var markings: Int = 0, var lengthM: Float = 0f
) {
    val confidence: Float get() = when (autoType) { HazardType.BUMP -> pBump; HazardType.HOLE -> pHole; HazardType.ROUGH -> pRough; else -> 1f }
}

data class Cluster(
    var id: Long = 0, var type: String = HazardType.BUMP, var lat: Double = 0.0, var lon: Double = 0.0,
    var sumW: Double = 0.0, var acc: Float = 10f, var hits: Int = 0, var misses: Int = 0, var consecMisses: Int = 0,
    var rejects: Int = 0, var confirms: Int = 0, var votes: MutableMap<String, Int> = mutableMapOf(),
    var state: String = "candidate", var bearing: Float = 0f, var bothWays: Boolean = false,
    var created: Long = 0, var lastSeen: Long = 0, var lastHit: Long = 0, var locked: Boolean = false,
    var userType: String? = null, var severity: Int = 1, var markings: Int = 0, var alerts: Int = 0,
    var lengthM: Float = 0f, var hitWeight: Double = 0.0, var manual: Int = 0, var voice: Int = 0
) {
    /** Confirmed by you by voice (or by hand on screen): top priority, never fades on its own. */
    val mine get() = voice > 0
    /** Beta-style confidence: hits push it up, misses and rejections pull it down. */
    val confidence: Double get() {
        if (locked || voice > 0) return 0.99
        val a = 0.3 + hitWeight + 2.0 * confirms + 1.2 * manual
        val b = 1.0 + 0.8 * misses + 3.0 * rejects
        return a / (a + b)
    }
    val alive get() = state != "removed" && state != "rejected" && state != "filtered"
}

data class Pass(val id: Long, val clusterId: Long, val driveId: Long, val t: Long, val hit: Boolean, val eventId: Long, val lat: Double, val lon: Double, val conf: Float)

class Db(context: Context) : SQLiteOpenHelper(context, "drivedeck.db", null, 2) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE drives(id INTEGER PRIMARY KEY AUTOINCREMENT, start INTEGER, end_t INTEGER, meters REAL,
            jerks INTEGER, alerts INTEGER, newHazards INTEGER, title TEXT, rawFile TEXT, rawBytes INTEGER)""")
        db.execSQL("""CREATE TABLE track(driveId INTEGER, t INTEGER, lat REAL, lon REAL, speed REAL, bearing REAL, rough REAL, peak REAL)""")
        db.execSQL("CREATE INDEX track_drive ON track(driveId, t)")
        db.execSQL("CREATE INDEX track_geo ON track(lat, lon)")
        db.execSQL("""CREATE TABLE events(id INTEGER PRIMARY KEY AUTOINCREMENT, driveId INTEGER, t INTEGER, lat REAL, lon REAL, acc REAL,
            speed REAL, bearing REAL, type TEXT, autoType TEXT, pBump REAL, pHole REAL, pRough REAL, severity INTEGER,
            peakUp REAL, peakDown REAL, duration REAL, peaks INTEGER, slowed REAL, source TEXT, status TEXT, reason TEXT,
            clusterId INTEGER, markings INTEGER, lengthM REAL)""")
        db.execSQL("CREATE INDEX events_t ON events(t)")
        db.execSQL("""CREATE TABLE clusters(id INTEGER PRIMARY KEY AUTOINCREMENT, type TEXT, lat REAL, lon REAL, sumW REAL, acc REAL,
            hits INTEGER, misses INTEGER, consecMisses INTEGER, rejects INTEGER, confirms INTEGER, votes TEXT, state TEXT,
            bearing REAL, bothWays INTEGER, created INTEGER, lastSeen INTEGER, lastHit INTEGER, locked INTEGER, userType TEXT,
            severity INTEGER, markings INTEGER, alerts INTEGER, lengthM REAL, hitWeight REAL, manual INTEGER, voice INTEGER DEFAULT 0)""")
        db.execSQL("CREATE INDEX clusters_geo ON clusters(lat, lon)")
        db.execSQL("""CREATE TABLE passes(id INTEGER PRIMARY KEY AUTOINCREMENT, clusterId INTEGER, driveId INTEGER, t INTEGER, hit INTEGER,
            eventId INTEGER, lat REAL, lon REAL, conf REAL)""")
        db.execSQL("CREATE INDEX passes_c ON passes(clusterId)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) db.execSQL("ALTER TABLE clusters ADD COLUMN voice INTEGER DEFAULT 0")
    }

    private fun Cursor.d(c: String) = getDouble(getColumnIndexOrThrow(c))
    private fun Cursor.f(c: String) = getFloat(getColumnIndexOrThrow(c))
    private fun Cursor.l(c: String) = getLong(getColumnIndexOrThrow(c))
    private fun Cursor.i(c: String) = getInt(getColumnIndexOrThrow(c))
    private fun Cursor.s(c: String): String? = getString(getColumnIndexOrThrow(c))

    // ---------------------------------------------------------------- drives
    fun newDrive(start: Long): Long = writableDatabase.insert("drives", null, ContentValues().apply {
        put("start", start); put("end_t", start); put("meters", 0.0); put("jerks", 0); put("alerts", 0)
        put("newHazards", 0); put("title", "Drive"); put("rawBytes", 0)
    })

    fun updateDrive(id: Long, end: Long, meters: Double, jerks: Int, alerts: Int, newHazards: Int, rawFile: String?, rawBytes: Long) {
        writableDatabase.update("drives", ContentValues().apply {
            put("end_t", end); put("meters", meters); put("jerks", jerks); put("alerts", alerts); put("newHazards", newHazards)
            put("rawFile", rawFile); put("rawBytes", rawBytes)
        }, "id=?", arrayOf(id.toString()))
    }

    fun renameDrive(id: Long, title: String) {
        writableDatabase.update("drives", ContentValues().apply { put("title", title) }, "id=?", arrayOf(id.toString()))
    }

    fun drives(limit: Int = 200): List<Drive> = readableDatabase.rawQuery(
        "SELECT * FROM drives WHERE meters > 50 ORDER BY start DESC LIMIT $limit", null).use { c ->
        val out = ArrayList<Drive>()
        while (c.moveToNext()) out += Drive(c.l("id"), c.l("start"), c.l("end_t"), c.d("meters"), c.i("jerks"), c.i("alerts"),
            c.i("newHazards"), c.s("title") ?: "Drive", c.s("rawFile"), c.l("rawBytes"))
        out
    }

    fun deleteDrive(id: Long) {
        writableDatabase.delete("track", "driveId=?", arrayOf(id.toString()))
        writableDatabase.delete("drives", "id=?", arrayOf(id.toString()))
    }

    fun clearRaw(id: Long) {
        writableDatabase.update("drives", ContentValues().apply { putNull("rawFile"); put("rawBytes", 0) }, "id=?", arrayOf(id.toString()))
    }

    // ---------------------------------------------------------------- track
    fun addTrack(driveId: Long, p: TrackPt) {
        writableDatabase.insert("track", null, ContentValues().apply {
            put("driveId", driveId); put("t", p.t); put("lat", p.lat); put("lon", p.lon); put("speed", p.speed)
            put("bearing", p.bearing); put("rough", p.rough); put("peak", p.peak)
        })
    }

    fun track(driveId: Long): List<TrackPt> = readableDatabase.rawQuery(
        "SELECT * FROM track WHERE driveId=? ORDER BY t", arrayOf(driveId.toString())).use { c ->
        val out = ArrayList<TrackPt>()
        while (c.moveToNext()) out += TrackPt(c.l("t"), c.d("lat"), c.d("lon"), c.f("speed"), c.f("bearing"), c.f("rough"), c.f("peak"))
        out
    }

    /** Recent track points inside a box, thinned, for drawing road quality. */
    fun trackInBox(minLat: Double, maxLat: Double, minLon: Double, maxLon: Double, limit: Int = 6000): List<Pair<Long, TrackPt>> =
        readableDatabase.rawQuery("SELECT * FROM track WHERE lat BETWEEN ? AND ? AND lon BETWEEN ? AND ? ORDER BY driveId, t LIMIT $limit",
            arrayOf(minLat.toString(), maxLat.toString(), minLon.toString(), maxLon.toString())).use { c ->
            val out = ArrayList<Pair<Long, TrackPt>>()
            while (c.moveToNext()) out += c.l("driveId") to TrackPt(c.l("t"), c.d("lat"), c.d("lon"), c.f("speed"), c.f("bearing"), c.f("rough"), c.f("peak"))
            out
        }

    // ---------------------------------------------------------------- events
    private fun evValues(e: Event) = ContentValues().apply {
        put("driveId", e.driveId); put("t", e.t); put("lat", e.lat); put("lon", e.lon); put("acc", e.acc); put("speed", e.speed)
        put("bearing", e.bearing); put("type", e.type); put("autoType", e.autoType); put("pBump", e.pBump); put("pHole", e.pHole)
        put("pRough", e.pRough); put("severity", e.severity); put("peakUp", e.peakUp); put("peakDown", e.peakDown)
        put("duration", e.duration); put("peaks", e.peaks); put("slowed", e.slowed); put("source", e.source); put("status", e.status)
        put("reason", e.reason); put("clusterId", e.clusterId); put("markings", e.markings); put("lengthM", e.lengthM)
    }

    fun insertEvent(e: Event): Long { e.id = writableDatabase.insert("events", null, evValues(e)); return e.id }
    fun updateEvent(e: Event) { writableDatabase.update("events", evValues(e), "id=?", arrayOf(e.id.toString())) }
    fun deleteEvent(id: Long) { writableDatabase.delete("events", "id=?", arrayOf(id.toString())) }

    private fun Cursor.event() = Event(l("id"), l("driveId"), l("t"), d("lat"), d("lon"), f("acc"), f("speed"), f("bearing"),
        s("type") ?: "other", s("autoType") ?: "other", f("pBump"), f("pHole"), f("pRough"), i("severity"), f("peakUp"), f("peakDown"),
        f("duration"), i("peaks"), f("slowed"), s("source") ?: "auto", s("status") ?: "pending", s("reason"), l("clusterId"),
        i("markings"), f("lengthM"))

    fun events(where: String, args: Array<String> = emptyArray(), order: String = "t DESC", limit: Int = 500): List<Event> =
        readableDatabase.rawQuery("SELECT * FROM events WHERE $where ORDER BY $order LIMIT $limit", args).use { c ->
            val out = ArrayList<Event>(); while (c.moveToNext()) out += c.event(); out
        }

    fun event(id: Long): Event? = events("id=?", arrayOf(id.toString())).firstOrNull()

    fun count(sql: String, args: Array<String> = emptyArray()): Int =
        readableDatabase.rawQuery(sql, args).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    // ---------------------------------------------------------------- clusters
    private fun clValues(c: Cluster) = ContentValues().apply {
        put("type", c.type); put("lat", c.lat); put("lon", c.lon); put("sumW", c.sumW); put("acc", c.acc); put("hits", c.hits)
        put("misses", c.misses); put("consecMisses", c.consecMisses); put("rejects", c.rejects); put("confirms", c.confirms)
        put("votes", JSONObject(c.votes as Map<*, *>).toString()); put("state", c.state); put("bearing", c.bearing)
        put("bothWays", if (c.bothWays) 1 else 0); put("created", c.created); put("lastSeen", c.lastSeen); put("lastHit", c.lastHit)
        put("locked", if (c.locked) 1 else 0); put("userType", c.userType); put("severity", c.severity); put("markings", c.markings)
        put("alerts", c.alerts); put("lengthM", c.lengthM); put("hitWeight", c.hitWeight); put("manual", c.manual); put("voice", c.voice)
    }

    fun insertCluster(c: Cluster): Long { c.id = writableDatabase.insert("clusters", null, clValues(c)); return c.id }
    fun updateCluster(c: Cluster) { writableDatabase.update("clusters", clValues(c), "id=?", arrayOf(c.id.toString())) }
    fun deleteCluster(id: Long) {
        writableDatabase.delete("clusters", "id=?", arrayOf(id.toString()))
        writableDatabase.delete("passes", "clusterId=?", arrayOf(id.toString()))
    }

    private fun Cursor.cluster(): Cluster {
        val votes = mutableMapOf<String, Int>()
        try { val j = JSONObject(s("votes") ?: "{}"); j.keys().forEach { k -> votes[k] = j.getInt(k) } } catch (_: Exception) {}
        return Cluster(l("id"), s("type") ?: "other", d("lat"), d("lon"), d("sumW"), f("acc"), i("hits"), i("misses"), i("consecMisses"),
            i("rejects"), i("confirms"), votes, s("state") ?: "candidate", f("bearing"), i("bothWays") == 1, l("created"), l("lastSeen"),
            l("lastHit"), i("locked") == 1, s("userType"), i("severity"), i("markings"), i("alerts"), f("lengthM"), d("hitWeight"), i("manual"), i("voice"))
    }

    fun clusters(where: String = "1", args: Array<String> = emptyArray(), limit: Int = 5000): List<Cluster> =
        readableDatabase.rawQuery("SELECT * FROM clusters WHERE $where LIMIT $limit", args).use { c ->
            val out = ArrayList<Cluster>(); while (c.moveToNext()) out += c.cluster(); out
        }

    fun cluster(id: Long): Cluster? = clusters("id=?", arrayOf(id.toString())).firstOrNull()

    fun clustersNear(lat: Double, lon: Double, meters: Double): List<Cluster> {
        val dLat = Geo.latSpan(meters); val dLon = Geo.lonSpan(lat, meters)
        return clusters("lat BETWEEN ? AND ? AND lon BETWEEN ? AND ? AND state NOT IN ('removed','rejected','filtered')",
            arrayOf((lat - dLat).toString(), (lat + dLat).toString(), (lon - dLon).toString(), (lon + dLon).toString()))
    }

    /** Includes hidden ('filtered') ones, for rescoring. */
    fun allClusters(): List<Cluster> = clusters("state NOT IN ('removed','rejected')")

    // ---------------------------------------------------------------- passes
    fun addPass(clusterId: Long, driveId: Long, t: Long, hit: Boolean, eventId: Long, lat: Double, lon: Double, conf: Float) {
        writableDatabase.insert("passes", null, ContentValues().apply {
            put("clusterId", clusterId); put("driveId", driveId); put("t", t); put("hit", if (hit) 1 else 0)
            put("eventId", eventId); put("lat", lat); put("lon", lon); put("conf", conf)
        })
    }

    fun passes(clusterId: Long): List<Pass> = readableDatabase.rawQuery(
        "SELECT * FROM passes WHERE clusterId=? ORDER BY t", arrayOf(clusterId.toString())).use { c ->
        val out = ArrayList<Pass>()
        while (c.moveToNext()) out += Pass(c.l("id"), c.l("clusterId"), c.l("driveId"), c.l("t"), c.i("hit") == 1, c.l("eventId"), c.d("lat"), c.d("lon"), c.f("conf"))
        out
    }

    fun movePasses(from: Long, to: Long) {
        writableDatabase.execSQL("UPDATE passes SET clusterId=? WHERE clusterId=?", arrayOf(to, from))
        writableDatabase.execSQL("UPDATE events SET clusterId=? WHERE clusterId=?", arrayOf(to, from))
    }
}
