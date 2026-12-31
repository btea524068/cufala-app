package tw.aliang.kaiche.core

import org.json.JSONArray
import org.json.JSONObject

enum class EventKind(val word: String) {
    ACCIDENT("事故"), OBSTACLE("障礙物"), CLOSURE("封閉"), WORK("施工"), JAM("車多"), OTHER("狀況")
}

data class RoadEvent(
    val id: String, val kind: EventKind, val title: String, val desc: String,
    val lat: Double, val lon: Double, val dir: Double?, val road: String, val impact: String
)

data class EventAhead(val ev: RoadEvent, val distM: Double)

data class JamAhead(val fromM: Double, val toM: Double, val speed: Int, val closed: Boolean)

data class Section(val id: String, val pts: DoubleArray, val minLat: Double, val maxLat: Double, val minLon: Double, val maxLon: Double)

object TdxParse {
    fun kindOf(text: String): EventKind = when {
        Regex("事故|車禍|追撞|翻覆|擦撞|火燒車|起火").containsMatchIn(text) -> EventKind.ACCIDENT
        Regex("障礙|故障|散落|掉落|落石|拋錨|異物|動物|坍方|土石").containsMatchIn(text) -> EventKind.OBSTACLE
        Regex("封閉|封路|改道|中斷|阻斷|禁止通行").containsMatchIn(text) -> EventKind.CLOSURE
        Regex("施工|工程|維護|養護|刨鋪|作業").containsMatchIn(text) -> EventKind.WORK
        Regex("壅塞|回堵|車多|塞車").containsMatchIn(text) -> EventKind.JAM
        else -> EventKind.OTHER
    }

    private val point = Regex("POINT\\s*\\(\\s*(-?[0-9.]+)\\s+(-?[0-9.]+)\\s*\\)")

    /** TDX RoadEvent LiveEvent (Freeway / Highway). */
    fun events(text: String): List<RoadEvent> {
        val out = ArrayList<RoadEvent>()
        J.walk(J.parse(text)) { o ->
            val id = o.optString("EventID", "")
            if (id.isEmpty()) return@walk
            val m = point.find(o.optString("Positions", "")) ?: return@walk
            val lon = m.groupValues[1].toDouble(); val lat = m.groupValues[2].toDouble()
            if (lat !in 21.0..27.0 || lon !in 118.0..123.0) return@walk
            val title = o.optString("EventTitle", "")
            val desc = o.optString("Description", "")
            val loc = o.opt("Location")
            val dirText = J.str(loc, "Direction") ?: ""
            val impact = (o.opt("Impact") as? JSONObject)?.optString("Description", "") ?: ""
            val kind = kindOf(title).let { if (it == EventKind.OTHER) kindOf(desc) else it }
            out.add(RoadEvent(id, kind, title, desc, lat, lon, Dir.parse(dirText), J.str(loc, "Road") ?: "", impact))
        }
        return out
    }

    private val ls = Regex("LINESTRING\\s*\\(([^)]*)\\)")

    /** TDX Road/Traffic/SectionShape -> sections with their geometry (lat,lon pairs). */
    fun shapes(text: String, prefix: String): Map<String, Section> {
        val out = HashMap<String, Section>()
        J.walk(J.parse(text)) { o ->
            val id = o.optString("SectionID", ""); val g = o.optString("Geometry", "")
            if (id.isEmpty() || g.isEmpty()) return@walk
            val parts = ls.findAll(g).flatMap { it.groupValues[1].split(",") }.toList()
            val pts = DoubleArray(parts.size * 2); var n = 0
            var a = 99.0; var b = -99.0; var c = 999.0; var d = -999.0
            for (p in parts) {
                val xy = p.trim().split(Regex("\\s+")); if (xy.size < 2) continue
                val lon = xy[0].toDoubleOrNull() ?: continue; val lat = xy[1].toDoubleOrNull() ?: continue
                pts[n++] = lat; pts[n++] = lon
                a = minOf(a, lat); b = maxOf(b, lat); c = minOf(c, lon); d = maxOf(d, lon)
            }
            if (n >= 4) out[prefix + id] = Section(prefix + id, pts.copyOf(n), a, b, c, d)
        }
        return out
    }

    /** TDX Road/Traffic/Live -> section id -> (speed km/h, congestion level). */
    fun live(text: String, prefix: String): Map<String, Pair<Int, Int>> {
        val out = HashMap<String, Pair<Int, Int>>()
        J.walk(J.parse(text)) { o ->
            val id = o.optString("SectionID", "")
            if (id.isEmpty() || !o.has("TravelSpeed")) return@walk
            out[prefix + id] = o.optInt("TravelSpeed", -1) to (o.optString("CongestionLevel", "0").toIntOrNull() ?: 0)
        }
        return out
    }
}

/** Works out events and congestion ahead of the car. */
class RoadBrain {
    var events: List<RoadEvent> = emptyList()
    var sections: Map<String, Section> = emptyMap()
    var live: Map<String, Pair<Int, Int>> = emptyMap()

    fun eventsAhead(lat: Double, lon: Double, heading: Double, aheadKm: Double, kinds: Set<EventKind>): List<EventAhead> =
        events.mapNotNull { e ->
            if (e.kind !in kinds) return@mapNotNull null
            val (along, cross) = Geo.alongCross(lat, lon, heading, e.lat, e.lon)
            if (along < -50 || along > aheadKm * 1000) return@mapNotNull null
            if (cross > 150 + along * 0.05) return@mapNotNull null
            if (e.dir != null && Geo.angleDiff(e.dir, heading) > 100) return@mapNotNull null
            EventAhead(e, maxOf(0.0, along))
        }.sortedBy { it.distM }

    /** Slow or closed sections on the road ahead, going the same way as the car. */
    fun jamAhead(lat: Double, lon: Double, heading: Double, aheadKm: Double, jamKmh: Int): JamAhead? {
        val r = aheadKm * 1000
        val dLat = r / 111000.0; val dLon = r / (111000.0 * Math.cos(Math.toRadians(lat)))
        var from = Double.MAX_VALUE; var to = -1.0; var sum = 0; var cnt = 0; var closed = false
        var touched = false
        for ((id, sp) in live) {
            val speed = sp.first; val level = sp.second
            val isClosed = level == -1 || speed == -1 && level < 0
            if (!isClosed && (speed <= 0 || speed >= jamKmh)) continue
            val s = sections[id] ?: continue
            if (s.maxLat < lat - dLat || s.minLat > lat + dLat || s.maxLon < lon - dLon || s.minLon > lon + dLon) continue
            var hit = false
            val p = s.pts
            var i = 0
            while (i + 3 < p.size) {
                val segB = Geo.bearing(p[i], p[i + 1], p[i + 2], p[i + 3])
                if (Geo.angleDiff(segB, heading) <= 45) {
                    for (k in intArrayOf(i, i + 2)) {
                        val (along, cross) = Geo.alongCross(lat, lon, heading, p[k], p[k + 1])
                        if (along in 0.0..r && cross <= 60 + along * 0.08) {
                            hit = true; from = minOf(from, along); to = maxOf(to, along)
                        }
                    }
                }
                i += 2
            }
            if (hit) { touched = true; if (isClosed) closed = true else { sum += speed; cnt++ } }
        }
        if (!touched) return null
        return JamAhead(from, to, if (cnt > 0) sum / cnt else 0, closed)
    }
}

/** Remembers what was already said so each thing is spoken once. */
class Announcer {
    private val said = HashMap<String, Long>()
    /** True when [key] should be spoken now (not said within [againMs]). */
    fun once(key: String, now: Long, againMs: Long = 6 * 3600_000L): Boolean {
        val t = said[key]
        if (t != null && now - t < againMs) return false
        said[key] = now; return true
    }
    fun forget(prefix: String) { said.keys.removeIf { it.startsWith(prefix) } }
}

/**
 * Keeps what the road card shows steady: once an event or a slow section has been seen ahead, it stays
 * on the screen until the car has gone past it or has left that road, instead of blinking out every
 * time a bend points the car away from it for a moment or the car stops at a light.
 *
 * An item stays while all of these hold:
 *  - it is not behind the car (more than [passedM] behind = gone past it);
 *  - the car is not moving away from it (straight distance grown [awayM] past its closest = turned off / gone past);
 *  - it was seen ahead again within the last [unseenM] metres driven (otherwise the car is on another road);
 *  - for events: TDX still lists it.
 */
class StickyAhead(
    private val passedM: Double = 100.0,
    private val awayM: Double = 800.0,
    private val unseenM: Double = 5000.0,
) {
    private class Kept(val ev: RoadEvent, var odoSeen: Double, var distSeen: Double, var minDist: Double)
    private class KeptJam(var jam: JamAhead, var odoSeen: Double)

    private val kept = LinkedHashMap<String, Kept>()
    private var jam: KeptJam? = null
    private var odo = 0.0
    private var lastLat = Double.NaN; private var lastLon = Double.NaN

    fun reset() { kept.clear(); jam = null; odo = 0.0; lastLat = Double.NaN; lastLon = Double.NaN }

    /** Metres driven so far (straight steps between fixes; GPS jumps over 2 km are ignored). */
    private fun step(lat: Double, lon: Double) {
        if (!lastLat.isNaN()) { val d = Geo.dist(lastLat, lastLon, lat, lon); if (d < 2000) odo += d }
        lastLat = lat; lastLon = lon
    }

    /**
     * [fresh]: what the straight-ahead check found this time (null = not checked, e.g. standing still).
     * [listed]: ids TDX lists now. Returns events nearest first.
     *
     * An item stays through bends, turns onto side roads and stops; it goes only when
     *  - TDX no longer lists it,
     *  - it has been passed: got within [CLOSE_M] and is now getting further away, or the car has driven
     *    further than the distance it was last seen at (plus a margin), or
     *  - the car has clearly left that way: [awayM] further from it than the closest it ever was, or
     *    [unseenM] driven without seeing it straight ahead again.
     * The heading is not used: in a bend or at a turn it points anywhere.
     */
    @Suppress("UNUSED_PARAMETER")
    fun events(lat: Double, lon: Double, heading: Double?, fresh: List<EventAhead>?, listed: Set<String>): List<EventAhead> {
        step(lat, lon)
        if (fresh != null) for (f in fresh) {
            val k = kept[f.ev.id]
            if (k == null) kept[f.ev.id] = Kept(f.ev, odo, f.distM, f.distM)
            else { k.odoSeen = odo; k.distSeen = f.distM }
        }
        val out = ArrayList<EventAhead>()
        val it = kept.values.iterator()
        while (it.hasNext()) {
            val k = it.next()
            val straight = Geo.dist(lat, lon, k.ev.lat, k.ev.lon)
            k.minDist = minOf(k.minDist, straight)
            val driven = odo - k.odoSeen
            val passed = (k.minDist <= CLOSE_M && straight > k.minDist + passedM) || driven > k.distSeen + 3 * passedM
            val away = straight > k.minDist + awayM
            val lost = driven > unseenM
            if (k.ev.id !in listed || passed || away || lost) { it.remove(); continue }
            val shown = fresh?.firstOrNull { f -> f.ev.id == k.ev.id }?.distM ?: maxOf(straight, k.distSeen - driven)
            out.add(EventAhead(k.ev, shown))
        }
        return out.sortedBy { it.distM }
    }

    companion object { const val CLOSE_M = 150.0 }

    /** Same for the slow section ahead; its distances count down with the metres driven. */
    fun jam(lat: Double, lon: Double, fresh: JamAhead?, checked: Boolean): JamAhead? {
        // events() already counted the step when both run on the same fix; count here only if it did not
        if (lastLat.isNaN() || lastLat != lat || lastLon != lon) step(lat, lon)
        if (fresh != null) { jam = KeptJam(fresh, odo); return fresh }
        val k = jam ?: return null
        val gone = odo - k.odoSeen
        if (gone > k.jam.toM + passedM || (checked && gone > unseenM)) { jam = null; return null }
        return JamAhead(maxOf(0.0, k.jam.fromM - gone), maxOf(0.0, k.jam.toM - gone), k.jam.speed, k.jam.closed)
    }
}
