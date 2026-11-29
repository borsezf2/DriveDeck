package com.harsh.drivedeck

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.LruCache
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sinh
import kotlin.math.tan

data class MapLine(val pts: List<Pair<Double, Double>>, val color: Int, val widthDp: Float = 6f)
data class MapPin(val id: Long, val lat: Double, val lon: Double, val type: String, val dashed: Boolean = false, val big: Boolean = false, val mine: Boolean = false)

/**
 * Minimal OpenStreetMap slippy map: free tiles, cached on disk for offline use, dark-tinted,
 * with overlays for road quality, hazard pins and your position.
 */
class TileMapView(context: Context) : View(context) {
    var centerLat = 22.7196; var centerLon = 75.8577
    var zoom = 16.0
    var follow = true
    var lines: List<MapLine> = emptyList(); set(v) { field = v; invalidate() }
    var pins: List<MapPin> = emptyList(); set(v) { field = v; invalidate() }
    var youLat = 0.0; var youLon = 0.0; var youHeading = 0f; var youAcc = 0f; var showYou = false
    var marker: Pair<Double, Double>? = null; set(v) { field = v; invalidate() }
    var selectedPin = 0L; set(v) { field = v; invalidate() }
    var interactive = true
    /** Map rotation in degrees: with heading-up on, the direction you drive points to the top of the screen. */
    var bearing = 0f
    var headingUp = false; set(v) { field = v; if (!v) bearing = 0f; invalidate() }
    var onBearingChanged: ((Float) -> Unit)? = null
    var onPinTap: ((MapPin) -> Unit)? = null
    var onMapTap: ((Double, Double) -> Unit)? = null
    var onUserMoved: (() -> Unit)? = null

    private val tileSize = 256
    private val dens = context.resources.displayMetrics.density
    private val scale get() = dens.coerceIn(1f, 2f)   // draw tiles a bit larger on dense screens

    private val tilePaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        val m = ColorMatrix(floatArrayOf(
            -0.85f, 0f, 0f, 0f, 235f,
            0f, -0.85f, 0f, 0f, 240f,
            0f, 0f, -0.80f, 0f, 250f,
            0f, 0f, 0f, 1f, 0f))
        val sat = ColorMatrix().apply { setSaturation(0.25f) }
        m.postConcat(sat)
        colorFilter = ColorMatrixColorFilter(m)
    }
    private val bgPaint = Paint().apply { color = 0xFF0E131B.toInt() }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val pinPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFF0B0E14.toInt() }
    private val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFF29D3F5.toInt(); pathEffect = DashPathEffect(floatArrayOf(8f, 6f), 0f) }
    private val youPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF29D3F5.toInt() }
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x2429D3F5 }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCCC9CFDB.toInt(); textSize = 11f * dens; textAlign = Paint.Align.RIGHT }

    private val mem = object : LruCache<String, Bitmap>(80) {}
    private val loading = HashSet<String>()
    private val failed = HashMap<String, Long>()

    private var lastX = 0f; private var lastY = 0f; private var panning = false
    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            zoom = (zoom + ln(d.scaleFactor.toDouble()) / ln(2.0)).coerceIn(3.0, 19.0); follow = false; onUserMoved?.invoke(); invalidate(); return true
        }
    })
    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onDoubleTap(e: MotionEvent): Boolean { zoom = (zoom + 1).coerceAtMost(19.0); invalidate(); return true }
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            val hit = pinAt(e.x, e.y)
            if (hit != null) onPinTap?.invoke(hit) else { val (la, lo) = screenToLatLon(e.x, e.y); onMapTap?.invoke(la, lo) }
            return true
        }
    })

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!interactive) return false
        parent?.requestDisallowInterceptTouchEvent(true)
        scaleDetector.onTouchEvent(e); gestures.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { lastX = e.x; lastY = e.y; panning = false }
            MotionEvent.ACTION_POINTER_DOWN -> panning = false
            MotionEvent.ACTION_MOVE -> if (e.pointerCount == 1 && !scaleDetector.isInProgress) {
                val sx = lastX - e.x; val sy = lastY - e.y
                val rb = Math.toRadians(bearing.toDouble())
                val dx = (sx * kotlin.math.cos(rb) - sy * kotlin.math.sin(rb)).toFloat()
                val dy = (sx * kotlin.math.sin(rb) + sy * kotlin.math.cos(rb)).toFloat()
                if (panning || kotlin.math.abs(sx) + kotlin.math.abs(sy) > 8 * dens) {
                    panning = true
                    val ppt = worldPx()
                    val (cx, cy) = project(centerLat, centerLon, ppt)
                    val (la, lo) = unproject(cx + dx, cy + dy, ppt)
                    centerLat = la; centerLon = lo; follow = false; onUserMoved?.invoke(); invalidate()
                    lastX = e.x; lastY = e.y
                }
            } else { lastX = e.getX(0); lastY = e.getY(0) }
        }
        return true
    }

    fun setYou(lat: Double, lon: Double, heading: Float, acc: Float) {
        youLat = lat; youLon = lon; youHeading = heading; youAcc = acc; showYou = lat != 0.0
        if (follow && showYou) {
            if (headingUp) {
                // turn smoothly towards the heading (shortest way round)
                val diff = ((heading - bearing + 540f) % 360f) - 180f
                bearing = (bearing + diff * 0.35f + 360f) % 360f
                onBearingChanged?.invoke(bearing)
                // look ahead: put you in the lower part of the screen
                val ahead = (height * 0.22) * metersPerPixel()
                val (la, lo) = Geo.offset(lat, lon, bearing.toDouble(), ahead)
                centerLat = la; centerLon = lo
            } else { centerLat = lat; centerLon = lon }
        }
        invalidate()
    }

    fun centerOn(lat: Double, lon: Double, z: Double? = null) { centerLat = lat; centerLon = lon; if (z != null) zoom = z; invalidate() }

    /** Fit a set of points. */
    fun fit(pts: List<Pair<Double, Double>>) {
        if (pts.isEmpty() || width == 0) return
        val minLa = pts.minOf { it.first }; val maxLa = pts.maxOf { it.first }
        val minLo = pts.minOf { it.second }; val maxLo = pts.maxOf { it.second }
        centerLat = (minLa + maxLa) / 2; centerLon = (minLo + maxLo) / 2
        var z = 18.0
        while (z > 4) {
            val ppt = tileSize * scale * 2.0.pow(z)
            val (x1, y1) = project(maxLa, minLo, ppt); val (x2, y2) = project(minLa, maxLo, ppt)
            if (x2 - x1 < width * 0.85 && y2 - y1 < height * 0.85) break
            z -= 0.5
        }
        zoom = z; follow = false; invalidate()
    }

    // ---- projection (Web Mercator, in "world pixels" at the current zoom)
    private fun worldPx() = tileSize * scale * 2.0.pow(zoom)
    private fun project(lat: Double, lon: Double, ppt: Double): Pair<Double, Double> {
        val x = (lon + 180) / 360 * ppt
        val r = Math.toRadians(lat.coerceIn(-85.0, 85.0))
        val y = (1 - ln(tan(r) + 1 / cos(r)) / PI) / 2 * ppt
        return x to y
    }
    private fun unproject(x: Double, y: Double, ppt: Double): Pair<Double, Double> {
        val lon = x / ppt * 360 - 180
        val n = PI - 2 * PI * y / ppt
        val lat = Math.toDegrees(atan(sinh(n)))
        return lat to lon
    }
    /** Unrotated screen position (used while the canvas itself is rotated). */
    private fun toScreenRaw(lat: Double, lon: Double): Pair<Float, Float> {
        val ppt = worldPx(); val (cx, cy) = project(centerLat, centerLon, ppt); val (x, y) = project(lat, lon, ppt)
        return (x - cx + width / 2).toFloat() to (y - cy + height / 2).toFloat()
    }
    private fun rotate(x: Float, y: Float, deg: Float): Pair<Float, Float> {
        if (deg == 0f) return x to y
        val r = Math.toRadians(deg.toDouble()); val cx = width / 2f; val cy = height / 2f
        val dx = x - cx; val dy = y - cy
        return (cx + dx * kotlin.math.cos(r) - dy * kotlin.math.sin(r)).toFloat() to (cy + dx * kotlin.math.sin(r) + dy * kotlin.math.cos(r)).toFloat()
    }
    fun toScreen(lat: Double, lon: Double): Pair<Float, Float> { val (x, y) = toScreenRaw(lat, lon); return rotate(x, y, -bearing) }
    fun screenToLatLon(sx: Float, sy: Float): Pair<Double, Double> {
        val (ux, uy) = rotate(sx, sy, bearing)
        val ppt = worldPx(); val (cx, cy) = project(centerLat, centerLon, ppt)
        return unproject(cx + ux - width / 2, cy + uy - height / 2, ppt)
    }
    fun metersPerPixel(): Double = 156543.03392 * cos(Math.toRadians(centerLat)) / 2.0.pow(zoom) / scale

    override fun onDraw(c: Canvas) {
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
        val z = floor(zoom).toInt().coerceIn(3, 19)
        val tileWorld = tileSize * scale * 2.0.pow(zoom - z)   // on-screen size of one tile at integer zoom z
        val ppt = worldPx()
        val (cx, cy) = project(centerLat, centerLon, ppt)
        val left = cx - width / 2; val top = cy - height / 2
        val diag = Math.hypot(width.toDouble(), height.toDouble())
        val padX = if (bearing != 0f) (diag - width) / 2 else 0.0; val padY = if (bearing != 0f) (diag - height) / 2 else 0.0
        val tx0 = floor((left - padX) / tileWorld).toInt(); val ty0 = floor((top - padY) / tileWorld).toInt()
        val tx1 = floor((left + width + padX) / tileWorld).toInt(); val ty1 = floor((top + height + padY) / tileWorld).toInt()
        c.save(); c.rotate(-bearing, width / 2f, height / 2f)
        val max = 1 shl z
        val dst = RectF()
        for (tx in tx0..tx1) for (ty in ty0..ty1) {
            if (ty < 0 || ty >= max) continue
            val wx = ((tx % max) + max) % max
            val bmp = tile(z, wx, ty) ?: fallback(z, wx, ty, dst, tx, ty, tileWorld, left, top, c)
            if (bmp != null) {
                dst.set((tx * tileWorld - left).toFloat(), (ty * tileWorld - top).toFloat(), ((tx + 1) * tileWorld - left).toFloat(), ((ty + 1) * tileWorld - top).toFloat())
                c.drawBitmap(bmp, null, dst, tilePaint)
            }
        }
        // road quality lines
        for (l in lines) {
            if (l.pts.size < 2) continue
            linePaint.color = l.color; linePaint.strokeWidth = l.widthDp * dens
            val p = Path()
            l.pts.forEachIndexed { i, (la, lo) -> val (x, y) = toScreenRaw(la, lo); if (i == 0) p.moveTo(x, y) else p.lineTo(x, y) }
            c.drawPath(p, linePaint)
        }
        c.restore()
        // pins
        val sorted = pins.sortedBy { it.id == selectedPin }
        for (pin in sorted) drawPin(c, pin)
        marker?.let { (la, lo) -> val (x, y) = toScreen(la, lo); youPaint.color = 0xFFF2F4F8.toInt(); c.drawCircle(x, y, 9 * dens, youPaint); youPaint.color = 0xFF29D3F5.toInt() }
        if (showYou) {
            val (x, y) = toScreen(youLat, youLon)
            val r = (youAcc / metersPerPixel()).toFloat().coerceIn(14 * dens, 200 * dens)
            c.drawCircle(x, y, r, haloPaint)
            c.drawCircle(x, y, 13 * dens, strokePaint.apply { strokeWidth = 4 * dens })
            c.drawCircle(x, y, 13 * dens, youPaint)
            c.save(); c.rotate(youHeading - bearing, x, y)
            val a = Path().apply { moveTo(x, y - 8 * dens); lineTo(x + 6 * dens, y + 6 * dens); lineTo(x, y + 3 * dens); lineTo(x - 6 * dens, y + 6 * dens); close() }
            pinPaint.color = 0xFF0B0E14.toInt(); c.drawPath(a, pinPaint); c.restore()
        }
        c.drawText("© OpenStreetMap contributors", width - 8 * dens, height - 8 * dens, textPaint)
    }

    private val iconCache = HashMap<String, android.graphics.drawable.Drawable>()

    private fun drawPin(c: Canvas, pin: MapPin) {
        val (x, y) = toScreen(pin.lat, pin.lon)
        if (x < -50 || y < -80 || x > width + 50 || y > height + 50) return
        val s = dens * (if (pin.big || pin.id == selectedPin) 1.3f else if (pin.mine) 1.25f else 1f)
        val path = Path().apply {
            moveTo(x, y)
            cubicTo(x - 9 * s, y - 12 * s, x - 14 * s, y - 19 * s, x - 14 * s, y - 28 * s)
            arcTo(RectF(x - 14 * s, y - 42 * s, x + 14 * s, y - 14 * s), 180f, 180f)
            cubicTo(x + 14 * s, y - 19 * s, x + 9 * s, y - 12 * s, x, y)
            close()
        }
        if (pin.dashed) {
            pinPaint.color = 0xFF0B0E14.toInt(); c.drawPath(path, pinPaint)
            dashPaint.strokeWidth = 2.5f * dens; c.drawPath(path, dashPaint)
        } else {
            pinPaint.color = hazardColor(pin.type); c.drawPath(path, pinPaint)
            if (pin.mine) { strokePaint.color = 0xFFFFFFFF.toInt(); strokePaint.strokeWidth = 3.5f * dens; c.drawPath(path, strokePaint); strokePaint.color = 0xFF0B0E14.toInt() }
            else { strokePaint.strokeWidth = 2.5f * dens; c.drawPath(path, strokePaint) }
        }
        val d = iconCache.getOrPut(pin.type) { context.getDrawable(hazardIcon(pin.type))!!.mutate() }
        d.setTint(if (pin.dashed) 0xFF29D3F5.toInt() else if (pin.type == HazardType.BUMP) Pal.onWarn else 0xFFFFFFFF.toInt())
        val r = (9 * s).toInt()
        d.setBounds((x - r).toInt(), (y - 28 * s - r).toInt(), (x + r).toInt(), (y - 28 * s + r).toInt()); d.draw(c)
        if (pin.mine) { pinPaint.color = 0xFFFFFFFF.toInt(); c.drawCircle(x + 11 * s, y - 39 * s, 6 * s, pinPaint); pinPaint.color = 0xFF29D3F5.toInt(); c.drawCircle(x + 11 * s, y - 39 * s, 3.5f * s, pinPaint) }
        if (pin.id == selectedPin) { strokePaint.strokeWidth = 3 * dens; strokePaint.color = 0xFFF2F4F8.toInt(); c.drawCircle(x, y - 28 * s, 18 * s, strokePaint); strokePaint.color = 0xFF0B0E14.toInt() }
    }

    private fun pinAt(sx: Float, sy: Float): MapPin? {
        var best: MapPin? = null; var bd = Float.MAX_VALUE
        for (p in pins) {
            val (x, y) = toScreen(p.lat, p.lon)
            val dx = sx - x; val dy = sy - (y - 28 * dens)
            val d = dx * dx + dy * dy
            if (d < (30 * dens) * (30 * dens) && d < bd) { bd = d; best = p }
        }
        return best
    }

    // ---- tiles
    private fun key(z: Int, x: Int, y: Int) = "$z/$x/$y"
    private fun file(z: Int, x: Int, y: Int) = File(context.filesDir, "tiles/$z/$x/$y.png")

    private fun tile(z: Int, x: Int, y: Int): Bitmap? {
        val k = key(z, x, y)
        mem.get(k)?.let { return it }
        val f = file(z, x, y)
        if (!loading.contains(k)) {
            val failedAt = failed[k]
            if (failedAt == null || System.currentTimeMillis() - failedAt > 30_000) {
                loading += k
                pool.execute {
                    var bmp: Bitmap? = null
                    try {
                        if (f.exists()) bmp = BitmapFactory.decodeFile(f.absolutePath)
                        if (bmp == null) {
                            val conn = URL("https://tile.openstreetmap.org/$z/$x/$y.png").openConnection() as HttpURLConnection
                            conn.setRequestProperty("User-Agent", "DriveDeck/1.0 (personal car dashboard; Android)")
                            conn.connectTimeout = 8000; conn.readTimeout = 8000
                            val bytes = conn.inputStream.use { it.readBytes() }
                            conn.disconnect()
                            f.parentFile?.mkdirs(); f.writeBytes(bytes)
                            bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        }
                    } catch (_: Exception) { }
                    post {
                        loading -= k
                        if (bmp != null) { mem.put(k, bmp); invalidate() } else failed[k] = System.currentTimeMillis()
                    }
                }
            }
        }
        return null
    }

    /** While a tile loads, draw the parent tile scaled up if we have it. */
    private fun fallback(z: Int, x: Int, y: Int, dst: RectF, tx: Int, ty: Int, tw: Double, left: Double, top: Double, c: Canvas): Bitmap? {
        if (z <= 3) return null
        val parent = mem.get(key(z - 1, x / 2, y / 2)) ?: return null
        val half = parent.width / 2
        val src = android.graphics.Rect((x % 2) * half, (y % 2) * half, (x % 2) * half + half, (y % 2) * half + half)
        dst.set((tx * tw - left).toFloat(), (ty * tw - top).toFloat(), ((tx + 1) * tw - left).toFloat(), ((ty + 1) * tw - top).toFloat())
        c.drawBitmap(parent, src, dst, tilePaint)
        return null
    }

    companion object {
        private val pool = Executors.newFixedThreadPool(2)
        @Suppress("unused") private fun e() = exp(0.0)

        /** Road-quality coloured lines from recorded track points inside the box. */
        fun qualityLines(minLat: Double, maxLat: Double, minLon: Double, maxLon: Double): List<MapLine> {
            val pts = App.db.trackInBox(minLat, maxLat, minLon, maxLon)
            val out = ArrayList<MapLine>()
            var cur = ArrayList<Pair<Double, Double>>(); var curColor = 0; var lastDrive = -1L; var lastT = 0L
            for ((d, p) in pts) {
                val col = roughColor(p.rough)
                if (d != lastDrive || p.t - lastT > 5000 || col != curColor) {
                    if (cur.size >= 2) out += MapLine(cur, curColor)
                    val prevLast = if (d == lastDrive && p.t - lastT <= 5000) cur.lastOrNull() else null
                    cur = ArrayList(); prevLast?.let { cur += it }; curColor = col
                }
                cur += p.lat to p.lon; lastDrive = d; lastT = p.t
            }
            if (cur.size >= 2) out += MapLine(cur, curColor)
            return out
        }

        fun roughColor(rms: Float): Int {
            val k = Thresholds.sensitivityScale(App.settings) * Thresholds.vehicle(App.settings) / 0.95f
            return when {
                rms < 0.07f * k -> 0xFF3FBF7F.toInt()
                rms < 0.13f * k -> 0xFFE0A458.toInt()
                else -> 0xFFE5484D.toInt()
            }
        }
    }
}
