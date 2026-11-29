package com.harsh.drivedeck

import kotlin.math.max
import kotlin.math.sqrt

/**
 * Groups repeated detections at the same spot into one hazard ("cluster").
 * Every hit pulls the position to a weighted average and raises confidence;
 * driving over the spot with nothing felt is a miss and lowers it; many misses in a row = fading, then removed.
 */
object Clusterer {
    private val db get() = App.db
    private val s get() = App.settings

    private fun weight(e: Event): Double = if (e.source == "manual") 1.5 else e.confidence.toDouble().coerceAtLeast(0.2)

    /** Attach an event to an existing cluster or start a new one. Returns the cluster. */
    fun add(e: Event, driveId: Long): Cluster {
        val radius = s.clusterRadius.toDouble()
        val near = db.clustersNear(e.lat, e.lon, max(radius * 3, e.lengthM.toDouble()))
        var best: Cluster? = null; var bestD = Double.MAX_VALUE; var opposite = false
        for (c in near) {
            val d = Geo.dist(e.lat, e.lon, c.lat, c.lon)
            val r = if (c.type == HazardType.ROUGH || e.type == HazardType.ROUGH) max(radius, max(c.lengthM, e.lengthM) / 2.0) else radius
            if (d > r + e.acc.coerceAtMost(15f)) continue
            val diff = Geo.angleDiff(e.bearing.toDouble(), c.bearing.toDouble())
            val same = diff < 50 || c.manual > 0 && c.hits <= 1 || e.speed < 5
            val opp = diff > 130
            if (!same && !opp) continue
            if (d < bestD) { best = c; bestD = d; opposite = opp && !same }
        }
        val now = e.t
        val c = best ?: Cluster(type = e.type, lat = e.lat, lon = e.lon, created = now, bearing = e.bearing, severity = e.severity,
            markings = e.markings, lengthM = e.lengthM).also { it.sumW = 0.0 }
        val w = 1.0 / (e.acc.coerceIn(3f, 30f).toDouble().let { it * it })
        if (best == null) {
            c.sumW = w; c.lat = e.lat; c.lon = e.lon
        } else {
            c.lat = (c.lat * c.sumW + e.lat * w) / (c.sumW + w)
            c.lon = (c.lon * c.sumW + e.lon * w) / (c.sumW + w)
            c.sumW += w
            if (opposite) c.bothWays = true
        }
        c.acc = sqrt(1.0 / c.sumW).toFloat()
        c.hits++; c.consecMisses = 0; c.lastHit = now; c.lastSeen = now
        c.votes[e.type] = (c.votes[e.type] ?: 0) + 1
        if (e.source == "manual") c.manual++ else c.hitWeight += weight(e)
        c.type = c.userType ?: c.votes.maxByOrNull { it.value }?.key ?: e.type
        c.severity = max(c.severity, e.severity).let { if (c.hits > 3) (c.severity + e.severity + 1) / 2 else it }
        if (e.lengthM > c.lengthM) c.lengthM = e.lengthM
        val wasConfirmed = c.state == "confirmed"
        updateState(c)
        if (best == null) db.insertCluster(c) else db.updateCluster(c)
        if (!wasConfirmed && c.state == "confirmed") Live.todayNew++
        e.clusterId = c.id
        db.updateEvent(e)
        db.addPass(c.id, driveId, now, true, e.id, e.lat, e.lon, c.confidence.toFloat())
        return c
    }

    fun miss(c: Cluster, driveId: Long, t: Long, lat: Double, lon: Double) {
        if (c.locked && !c.mine) return
        c.misses++; c.consecMisses++; c.lastSeen = t
        updateState(c)
        db.updateCluster(c)
        db.addPass(c.id, driveId, t, false, 0, lat, lon, c.confidence.toFloat())
    }

    fun updateState(c: Cluster) {
        val fade = s.fadeMisses
        c.state = when {
            c.state == "rejected" -> "rejected"
            c.state == "removed" && c.mine -> "removed"
            c.mine -> "confirmed"          // your voice labels never fade on their own
            c.locked -> "confirmed"
            c.consecMisses >= fade + 3 -> "removed"
            c.consecMisses >= fade -> "fading"
            c.confidence >= 0.8 && (c.hits >= s.confirmHits || c.confirms > 0 || c.manual > 0) -> "confirmed"
            c.confidence >= 0.5 || c.manual > 0 -> "likely"
            else -> "candidate"
        }
    }

    /** User reviewed an event in this cluster. userType null = not a hazard. */
    fun review(e: Event, userType: String?) {
        App.learner.record(e, userType)
        val c = db.cluster(e.clusterId)
        if (userType == null) {
            e.status = "rejected"; db.updateEvent(e)
            if (c != null) {
                c.rejects++; c.votes[e.type]?.let { if (it > 0) c.votes[e.type] = it - 1 }
                if (c.hits <= 1 && c.confirms == 0) c.state = "rejected" else updateState(c)
                db.updateCluster(c)
            }
            return
        }
        val old = e.type
        e.type = userType; e.status = "confirmed"; db.updateEvent(e)
        if (c != null) {
            if (old != userType) { c.votes[old]?.let { if (it > 0) c.votes[old] = it - 1 }; c.votes[userType] = (c.votes[userType] ?: 0) + 1 }
            c.confirms++
            c.type = c.userType ?: c.votes.maxByOrNull { it.value }?.key ?: userType
            updateState(c); db.updateCluster(c)
        }
    }

    fun merge(keep: Cluster, other: Cluster) {
        keep.lat = (keep.lat * keep.sumW + other.lat * other.sumW) / (keep.sumW + other.sumW)
        keep.lon = (keep.lon * keep.sumW + other.lon * other.sumW) / (keep.sumW + other.sumW)
        keep.sumW += other.sumW; keep.acc = sqrt(1.0 / keep.sumW).toFloat()
        keep.hits += other.hits; keep.misses += other.misses; keep.confirms += other.confirms; keep.rejects += other.rejects
        keep.manual += other.manual; keep.hitWeight += other.hitWeight; keep.alerts += other.alerts
        other.votes.forEach { (k, v) -> keep.votes[k] = (keep.votes[k] ?: 0) + v }
        keep.bothWays = keep.bothWays || other.bothWays || Geo.angleDiff(keep.bearing.toDouble(), other.bearing.toDouble()) > 130
        keep.lastHit = max(keep.lastHit, other.lastHit); keep.lastSeen = max(keep.lastSeen, other.lastSeen)
        keep.type = keep.userType ?: keep.votes.maxByOrNull { it.value }?.key ?: keep.type
        updateState(keep)
        db.updateCluster(keep)
        db.movePasses(other.id, keep.id)
        db.deleteCluster(other.id)
    }

    /** Split a cluster in two along its longest spread (2-means on hit positions). */
    fun split(c: Cluster): Boolean {
        val evs = db.events("clusterId=? AND status!='rejected'", arrayOf(c.id.toString()), "t ASC")
        if (evs.size < 2) return false
        var a = evs.first(); var b = evs.maxByOrNull { Geo.dist(it.lat, it.lon, a.lat, a.lon) }!!
        var ca = a.lat to a.lon; var cb = b.lat to b.lon
        var ga = listOf<Event>(); var gb = listOf<Event>()
        repeat(6) {
            ga = evs.filter { Geo.dist(it.lat, it.lon, ca.first, ca.second) <= Geo.dist(it.lat, it.lon, cb.first, cb.second) }
            gb = evs - ga.toSet()
            if (ga.isEmpty() || gb.isEmpty()) return false
            ca = ga.map { it.lat }.average() to ga.map { it.lon }.average()
            cb = gb.map { it.lat }.average() to gb.map { it.lon }.average()
        }
        val n = Cluster(type = gb.groupingBy { it.type }.eachCount().maxByOrNull { it.value }!!.key, lat = cb.first, lon = cb.second,
            created = gb.minOf { it.t }, bearing = gb.first().bearing, sumW = gb.size / 25.0, acc = 5f)
        gb.forEach { n.votes[it.type] = (n.votes[it.type] ?: 0) + 1; if (it.source == "manual") n.manual++ else n.hitWeight += weight(it) }
        n.hits = gb.size; n.lastHit = gb.maxOf { it.t }; n.lastSeen = n.lastHit
        updateState(n); db.insertCluster(n)
        gb.forEach { it.clusterId = n.id; db.updateEvent(it) }
        c.lat = ca.first; c.lon = ca.second; c.hits = ga.size
        c.votes.clear(); c.hitWeight = 0.0; c.manual = 0
        ga.forEach { c.votes[it.type] = (c.votes[it.type] ?: 0) + 1; if (it.source == "manual") c.manual++ else c.hitWeight += weight(it) }
        c.type = c.userType ?: c.votes.maxByOrNull { it.value }?.key ?: c.type
        updateState(c); db.updateCluster(c)
        return true
    }

    /** You said "yes speed breaker" / "yes pothole": top-priority label. */
    fun voiceLabel(c: Cluster, type: String) {
        c.voice++; c.userType = type; c.type = type; c.consecMisses = 0
        c.votes[type] = (c.votes[type] ?: 0) + 2
        c.lastHit = System.currentTimeMillis(); c.lastSeen = c.lastHit
        if (c.state == "filtered" || c.state == "fading") c.state = "confirmed"
        updateState(c); db.updateCluster(c)
    }

    /**
     * Re-check every past automatic jerk against the current sensitivity:
     * ones now below the line are hidden ('filtered'), ones above it come back.
     * Clusters are rebuilt from what remains. Nothing is deleted, so it is fully reversible.
     */
    fun rescore(): Pair<Int, Int> {
        val evs = db.events("source='auto' AND status IN ('pending','filtered')", emptyArray(), "t ASC", 100000)
        var hidden = 0; var shown = 0
        for (e in evs) {
            val m = maxOf(e.peakUp, -e.peakDown)
            val thr = if (e.type == HazardType.ROUGH && e.lengthM > 0) Thresholds.jerk(s, e.speed) * 0.5f else Thresholds.jerk(s, e.speed)
            val below = m < thr
            if (below && e.status == "pending") { e.status = "filtered"; db.updateEvent(e); hidden++ }
            else if (!below && e.status == "filtered") { e.status = "pending"; db.updateEvent(e); shown++ }
        }
        for (c in db.allClusters()) {
            if (c.mine || c.manual > 0 || c.locked) continue
            val ce = db.events("clusterId=?", arrayOf(c.id.toString()), "t ASC", 10000).filter { it.status == "pending" || it.status == "confirmed" }
            c.hits = ce.size
            c.votes.clear(); ce.forEach { c.votes[it.type] = (c.votes[it.type] ?: 0) + 1 }
            c.hitWeight = ce.filter { it.source == "auto" }.sumOf { weight(it) }
            if (ce.isEmpty()) c.state = "filtered"
            else {
                if (c.state == "filtered") c.state = "candidate"
                c.type = c.userType ?: c.votes.maxByOrNull { it.value }?.key ?: c.type
                updateState(c)
            }
            db.updateCluster(c)
        }
        Live.pendingReview = db.count("SELECT COUNT(*) FROM events WHERE status='pending'")
        return hidden to shown
    }
}
