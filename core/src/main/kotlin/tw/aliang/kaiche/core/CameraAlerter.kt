package tw.aliang.kaiche.core

data class CameraAhead(val cam: Camera, val distM: Double)

/** Which level the driver says they are on, where an elevated road runs over a ground road. AUTO = not chosen. */
enum class LevelChoice(val label: String) { AUTO("自動"), UPPER("高架/國道上"), LOWER("平面道路") }

/** How close (metres) the car must be to a shaped road for it to count as the road the car is on. */
const val ON_PATH_M = 20.0

object Level {
    /** +1 = upper level (elevated road, freeway), -1 = ground road, 0 = could be either. */
    fun of(c: Camera): Int = when {
        c.layer == Layer.UPPER -> 1
        c.layer == Layer.LOWER -> -1
        c.road == RoadType.FREEWAY -> 1
        c.road == RoadType.GENERAL -> -1
        else -> 0
    }
    fun word(c: Camera): String = when {
        c.layer == Layer.UPPER -> "高架上"
        c.layer == Layer.LOWER -> "平面道路"
        c.road == RoadType.FREEWAY -> "國道上"
        c.road == RoadType.GENERAL -> "平面道路"
        else -> ""
    }
    fun allowed(c: Camera, choice: LevelChoice): Boolean = when (choice) {
        LevelChoice.AUTO -> true
        LevelChoice.UPPER -> of(c) >= 0
        LevelChoice.LOWER -> of(c) <= 0
    }
}

sealed class Alert {
    abstract val speech: String
    /**
     * [others] are cameras on the other level of a two-level road at the same spot, said together with [c]
     * while the driver has not said which level they are on.
     */
    data class CameraFirst(val c: CameraAhead, val others: List<Camera> = emptyList()) : Alert() {
        override val speech get() = "前方${Speak.dist(c.distM)}測速照相" + Speak.limits(c.cam, others)
    }
    data class CameraSecond(val c: CameraAhead, val others: List<Camera> = emptyList()) : Alert() {
        override val speech get() = "測速照相${Speak.dist(c.distM)}" + Speak.limits(c.cam, others)
    }
    data class Overspeed(val limit: Int, val speed: Int) : Alert() {
        override val speech get() = "超速，限速$limit"
    }
}

object Speak {
    /** "，限速90" or, on a two-level road, "，高架上限速90，平面道路限速50". */
    fun limits(cam: Camera, others: List<Camera>): String {
        if (others.isEmpty()) return if (cam.limit > 0) "，限速${cam.limit}" else ""
        return (listOf(cam) + others).distinctBy { Level.word(it) to it.limit }.joinToString("") { c ->
            val w = Level.word(c).ifEmpty { "這條路" }
            "，$w" + (if (c.limit > 0) "限速${c.limit}" else "有測速")
        }
    }

    /** Round to a number that sounds natural when spoken: 1000 -> 1公里, 680 -> 700公尺, 141 -> 150公尺. */
    fun dist(m: Double): String = when {
        m >= 950 -> { val km = Math.round(m / 100.0) / 10.0; (if (km == Math.floor(km)) km.toInt().toString() else km.toString()) + "公里" }
        m >= 500 -> "${(Math.round(m / 100.0) * 100)}公尺"
        m >= 100 -> "${(Math.round(m / 50.0) * 50)}公尺"    // close in, 141 m is said as 150, not 100
        else -> "${(Math.round(m / 10.0) * 10)}公尺"
    }
}

/**
 * Decides when to speak about speed cameras. Feed it GPS fixes in order.
 * A camera counts as "ahead" when it sits within 35 m of the line the car is driving along,
 * in front of the car, and (if it has a direction) watches the car's direction of travel.
 */
class CameraAlerter(private val index: CameraIndex, var settings: AlertSettings = AlertSettings()) {
    /**
     * The road ahead along 國道/省道/快速道路 (from the TDX shapes), so a camera round a bend is found as early as
     * one on a straight road, at its distance along the road. Null on other roads: then the straight look is used.
     */
    var road: ((lat: Double, lon: Double, heading: Double, lengthM: Double) -> Path?)? = null
    // camera id -> when it was announced and which way the car was going; forgotten after 10 minutes.
    // Passing the same camera the other way (a camera watching both ways, on the way back) is announced again.
    private class Said(val atMs: Long, val heading: Double)
    private val first = HashMap<Int, MutableList<Said>>(); private val second = HashMap<Int, MutableList<Said>>()
    private fun HashMap<Int, MutableList<Said>>.has(id: Int, heading: Double) = this[id]?.any { Geo.angleDiff(it.heading, heading) < 90 } == true
    private fun HashMap<Int, MutableList<Said>>.put(id: Int, s: Said) { getOrPut(id) { ArrayList() }.add(s) }
    private fun HashMap<Int, MutableList<Said>>.forget(nowMs: Long) { values.forEach { l -> l.removeIf { nowMs - it.atMs > 600_000 } }; entries.removeIf { it.value.isEmpty() } }
    private var lastOver = 0L
    private var overSince = -1L
    var current: CameraAhead? = null; private set
    /** The camera after [current] within 5 km, for "下一支在 X 公里後". */
    var next: CameraAhead? = null; private set
    /** Driver's answer to "are you on the elevated road or the ground road". */
    var level: LevelChoice = LevelChoice.AUTO
        set(v) { field = v; justChosen = v != LevelChoice.AUTO }
    private var justChosen = false
    /** True while cameras on both levels (or a camera marked 高架/平面) are on the road ahead: show the level switch. */
    var levelAsk = false; private set
    private var lastLevelAsk = -10_000_000L
    /** True only after the car has stayed over the limit for 3 seconds, so one jumpy GPS fix never counts as speeding. */
    var overNow = false; private set

    fun reset() { first.clear(); second.clear(); track.clear(); seenAhead.clear(); current = null; next = null; lastOver = 0; overSince = -1; overNow = false; levelAsk = false; level = LevelChoice.AUTO; lastLevelAsk = -10_000_000L }

    private var lastFixMs = 0L
    // street cameras found straight ahead on the last look: id -> straight-line metres then
    private val seenAhead = HashMap<Int, Double>()
    /** When set, a line about every camera within 800 m ahead is written here on each look (for checking on a test drive). */
    var debug: ((String) -> Unit)? = null
    fun maxFirst() = settings.firstM.values.maxOrNull() ?: 1000

    /** Cameras ahead on the road the car is on, nearest first, within [range] metres. */
    // the car's last positions, to see how much it is turning (roads without TDX shapes: city streets)
    private val track = ArrayDeque<DoubleArray>()

    /** Degrees of turn per metre over the last ~200 m driven (+ = right), 0 when unknown or too jumpy. */
    fun turnRate(): Double {
        if (track.size < 3) return 0.0
        var dist = 0.0
        for (i in 1 until track.size) dist += Geo.dist(track[i - 1][0], track[i - 1][1], track[i][0], track[i][1])
        if (dist < 80) return 0.0
        fun turn(i: Int, j: Int): Double {
            var d = track[j][2] - track[i][2]
            while (d > 180) d -= 360; while (d < -180) d += 360
            var m = 0.0
            for (x in i + 1..j) m += Geo.dist(track[x - 1][0], track[x - 1][1], track[x][0], track[x][1])
            return if (m < 1) 0.0 else d / m
        }
        val k = turn(0, track.size - 1)
        if (Math.abs(k) > 0.15) return 0.0     // sharper than that is a corner, not a bend
        // a bend turns the same way all along; a street that only wiggles (or a lane change) is not a bend
        val n = track.size - 1
        if (n < 3) return 0.0
        val ks = listOf(turn(0, n / 3), turn(n / 3, 2 * n / 3), turn(2 * n / 3, n))
        val big = ks.maxOf { Math.abs(it) }
        if (ks.any { it * k <= 0 || Math.abs(it - k) > 0.3 * big + 0.002 }) return 0.0
        return k
    }

    /** The way the car has run over the last ~200 m (start of the track to here), when that is close to its heading. */
    private fun chordBearing(lat: Double, lon: Double, heading: Double): Double? {
        val f = track.firstOrNull() ?: return null
        if (Geo.dist(f[0], f[1], lat, lon) < 100) return null
        val b = Geo.bearing(f[0], f[1], lat, lon)
        return if (Geo.angleDiff(b, heading) <= 25) b else null
    }

    private fun remember(lat: Double, lon: Double, heading: Double) {
        val l = track.lastOrNull()
        if (l != null && Geo.dist(l[0], l[1], lat, lon) < 10) return
        track.addLast(doubleArrayOf(lat, lon, heading))
        var dist = 0.0
        for (i in track.size - 1 downTo 1) dist += Geo.dist(track[i - 1][0], track[i - 1][1], track[i][0], track[i][1])
        while (track.size > 2 && dist > 220) {
            dist -= Geo.dist(track[0][0], track[0][1], track[1][0], track[1][1]); track.removeFirst()
        }
    }

    /** Where the car is heading if it keeps turning as it is now: a line of points every 25 m. */
    private fun arc(lat: Double, lon: Double, heading: Double, range: Double, k: Double): Path {
        val n = (range / 25).toInt() + 1
        val la = DoubleArray(n + 1); val lo = DoubleArray(n + 1); val cum = DoubleArray(n + 1)
        la[0] = lat; lo[0] = lon; var h = heading
        for (i in 1..n) {
            val (a, b) = Geo.move(la[i - 1], lo[i - 1], h + k * 12.5, 25.0); la[i] = a; lo[i] = b
            cum[i] = cum[i - 1] + 25; h += k * 25
        }
        return Path(la, lo, cum, emptyList(), List(n + 1) { "" })
    }

    fun aheadAll(lat: Double, lon: Double, heading: Double, range: Double, checkDir: Boolean = true): List<CameraAhead> {
        val out = ArrayList<CameraAhead>()
        val path = try { road?.invoke(lat, lon, heading, range) } catch (e: Exception) { null }
        val k = turnRate()
        val bend = if (k != 0.0) arc(lat, lon, heading, range, k) else null
        val chord = chordBearing(lat, lon, heading)
        // the shaped road counts as "the road the car is on" only when the car is right on it: a street running
        // 20–40 m beside a 省道 is not that 省道, and its own cameras must still be found straight ahead
        val pathOff = if (path != null && path.lat.isNotEmpty()) Geo.dist(lat, lon, path.lat[0], path.lon[0]) else Double.MAX_VALUE
        val onPath = path != null && pathOff <= ON_PATH_M
        val seenNow = HashMap<Int, Double>()
        val keptOnly = HashSet<Int>()     // ahead only because seen before (in an S-bend): ranks after cameras plainly ahead
        for (c in index.near(lat, lon, range)) {
            // along the road the car is on (bends included)
            val h = path?.locate(c.lat, c.lon)
            if (h != null && h.off <= 40.0 && h.along >= -15 && h.along <= range) {
                if (checkDir && settings.sameDirectionOnly && c.heading != null && Geo.angleDiff(c.heading, h.bearing) > 60) continue
                out.add(CameraAhead(c, maxOf(0.0, h.along))); continue
            }
            // straight ahead: only where the road ahead isn't known (roads without shapes, or past a fork), so a
            // camera on another road the car isn't on is never announced
            val (along0, _) = Geo.alongCross(lat, lon, heading, c.lat, c.lon)
            // the way the street runs: over the last ~200 m when the car has driven that far on it (a street that
            // wiggles or a lane change swings this moment's heading, which would point at cameras beside the street)
            val baseDir = chord ?: heading
            var (along, cross) = Geo.alongCross(lat, lon, baseDir, c.lat, c.lon)
            var roadDir = baseDir
            // on a street that bends gently, follow the bend the car is in now
            val bh = bend?.locate(c.lat, c.lon)
            if (bh != null && bh.off < cross) { along = bh.along; cross = bh.off; roadDir = bh.bearing }
            if (along < -15 || along > range) continue
            if (onPath && along0 <= path!!.length) continue
            // lateral tolerance grows a little with distance
            val tol = 35.0 + along * 0.06
            // a camera already seen straight ahead stays ahead while the car keeps closing in on it: an S-bend on a
            // street swings it off the straight line for a while (up to about twice the usual width)
            val straight = Geo.dist(lat, lon, c.lat, c.lon)
            val kept = seenAhead[c.id]?.let { last -> straight < last + 5 && cross <= tol * 2 } == true
            if (cross > tol && !kept) continue
            if (checkDir && settings.sameDirectionOnly && c.heading != null && Geo.angleDiff(c.heading, roadDir) > 60) continue
            out.add(CameraAhead(c, maxOf(0.0, along)))
            seenNow[c.id] = straight
            if (cross > tol) keptOnly.add(c.id)
        }
        // remember the street cameras seen ahead this time (with how far they were), forget the others
        if (checkDir) { seenAhead.keys.retainAll(seenNow.keys); seenAhead.putAll(seenNow) }
        debug?.let { d ->
            for (c in index.near(lat, lon, 800.0)) {
                val (a1, x1) = Geo.alongCross(lat, lon, chord ?: heading, c.lat, c.lon)
                if (a1 in 0.0..800.0 && x1 < 150) d("cam ${c.id} along=${a1.toInt()} cross=${x1.toInt()} chord=${chord?.toInt()} k=${"%.3f".format(k)} path=${path?.length?.toInt()} pathOff=${if (path == null) -1 else pathOff.toInt()} found=${out.any { it.cam.id == c.id }}")
            }
        }
        out.sortWith(compareBy<CameraAhead> { if (it.cam.id in keptOnly) 1 else 0 }.thenBy { it.distM })
        return out
    }

    /** Find the nearest camera ahead on the road the car is on (on the level the driver chose). */
    fun ahead(lat: Double, lon: Double, heading: Double, speedKmh: Double): CameraAhead? =
        aheadAll(lat, lon, heading, maxFirst() + 300.0).firstOrNull { Level.allowed(it.cam, level) }

    /** Is there a doubt about which level the car is on (cameras on both levels, or one marked 高架/平面)? */
    fun levelDoubt(lat: Double, lon: Double, heading: Double): Boolean {
        val near = aheadAll(lat, lon, heading, maxFirst() + 300.0, checkDir = false)
        if (near.any { it.cam.layer != Layer.ANY }) return true
        val lv = near.map { Level.of(it.cam) }
        return lv.contains(1) && lv.contains(-1)
    }

    /** Returns the alerts to speak for this fix (usually none). */
    fun update(lat: Double, lon: Double, heading: Double, speedKmh: Double, nowMs: Long): List<Alert> {
        val out = ArrayList<Alert>()
        remember(lat, lon, heading)
        // The next GPS fix comes about one fix-interval later, so speak when the car will pass the set distance
        // before then: the alert then comes at (or just before) the set distance, never well past it.
        val gapS = if (lastFixMs > 0) ((nowMs - lastFixMs) / 1000.0).coerceIn(0.5, 3.0) else 1.0
        lastFixMs = nowMs
        val lead = speedKmh / 3.6 * gapS
        val a = ahead(lat, lon, heading, speedKmh)
        current = a
        next = aheadAll(lat, lon, heading, 5000.0).firstOrNull { Level.allowed(it.cam, level) && it.cam.id != a?.cam?.id && it.distM > (a?.distM ?: -1.0) + 50 }
        val doubt = levelDoubt(lat, lon, heading)
        if (doubt || justChosen) { lastLevelAsk = nowMs; justChosen = false }
        // the switch stays up a little while after the doubt ends; the choice goes back to AUTO 3 minutes later
        levelAsk = doubt || nowMs - lastLevelAsk < 30_000
        if (!doubt && level != LevelChoice.AUTO && nowMs - lastLevelAsk > 180_000) level = LevelChoice.AUTO
        // not told which level: say the cameras of both levels together, and judge speeding by the higher limit
        val others = if (doubt && level == LevelChoice.AUTO && a != null)
            aheadAll(lat, lon, heading, maxFirst() + 300.0).filter { it.cam.id != a.cam.id && Math.abs(it.distM - a.distM) < 300 && Level.of(it.cam) != Level.of(a.cam) }.map { it.cam }
        else emptyList()
        val lim = if (a == null) 0 else (others.map { it.limit } + a.cam.limit).maxOrNull() ?: 0
        val over = lim > 0 && speedKmh > lim + settings.overKmh
        if (!over) overSince = -1 else if (overSince < 0) overSince = nowMs
        overNow = over && nowMs - overSince >= 3000
        if (a == null || speedKmh < settings.minSpeedKmh) return out
        first.forget(nowMs); second.forget(nowMs)
        val said = Said(nowMs, heading)
        val id = a.cam.id
        val stack = listOf(a.cam) + others
        val f = stack.maxOf { settings.firstM[it.road] ?: 500 }
        val s = stack.maxOf { settings.secondM[it.road] ?: 0 }
        // said at the set distance: when the alert comes just before it (within the distance to the next fix), say the set
        // distance ("1 公里", not "1.1 公里"); the screen keeps showing the real distance
        fun atSet(set: Int) = if (a.distM > set && a.distM - lead <= set) a.copy(distM = set.toDouble()) else a
        if (a.distM - lead <= f && !first.has(id, heading) && a.distM - lead > s) { first.put(id, said); others.forEach { first.put(it.id, said) }; out.add(Alert.CameraFirst(atSet(f), others)) }
        else if (s > 0 && a.distM - lead <= s && !second.has(id, heading)) { second.put(id, said); first.put(id, said); others.forEach { first.put(it.id, said); second.put(it.id, said) }; out.add(Alert.CameraSecond(atSet(s), others)) }
        if (overNow && a.distM <= f && nowMs - lastOver > 8000) {
            lastOver = nowMs; out.add(Alert.Overspeed(lim, speedKmh.toInt()))
        }
        return out
    }
}
