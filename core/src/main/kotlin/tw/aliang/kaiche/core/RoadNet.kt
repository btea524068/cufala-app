package tw.aliang.kaiche.core

/**
 * The road the car is on and where it goes next, built from the TDX section shapes (國道, 省道, 快速道路).
 *
 * "Ahead" means ahead along this road: from the point the car is on, follow the road in the driving
 * direction through its bends and onto the next section, the way it carries straight on at a junction.
 * An event 2 km away in a straight line but on another road (a road alongside, a road crossing below,
 * the other carriageway) is not on it, and an event round a bend is.
 *
 * When the car is not on one of these roads (一般道路, 小巷) there is no path: nothing is "ahead".
 */
class RoadNet(sections: Collection<Section>) {
    private class Seg(val s: Section, val i: Int)   // from point i to i+1 (indices into pairs)

    private val secs = sections.toList()
    private val grid = HashMap<Long, MutableList<Seg>>()

    private fun cell(lat: Double, lon: Double): Long = (Math.floor(lat / CELL).toLong() shl 32) xor (Math.floor(lon / CELL).toLong() and 0xffffffffL)

    init {
        for (s in secs) {
            val p = s.pts; val n = p.size / 2
            for (i in 0 until n - 1) {
                val a = cell(p[2 * i], p[2 * i + 1]); val b = cell(p[2 * i + 2], p[2 * i + 3])
                grid.getOrPut(a) { ArrayList() }.add(Seg(s, i))
                if (b != a) grid.getOrPut(b) { ArrayList() }.add(Seg(s, i))
            }
        }
    }

    val isEmpty get() = secs.isEmpty()

    /** Metres from a point to the nearest road TDX has a shape for (up to about a grid cell away; MAX_VALUE if none near). */
    fun nearM(lat: Double, lon: Double): Double {
        var best = Double.MAX_VALUE
        for (c in around(lat, lon)) for (g in grid[c] ?: continue) {
            val p = g.s.pts; val i = g.i
            val d = toSeg(lat, lon, p[2 * i], p[2 * i + 1], p[2 * i + 2], p[2 * i + 3]).first
            if (d < best) best = d
        }
        return best
    }

    private fun around(lat: Double, lon: Double): Sequence<Long> = sequence {
        val la = Math.floor(lat / CELL).toLong(); val lo = Math.floor(lon / CELL).toLong()
        for (dy in -1..1) for (dx in -1..1) yield(((la + dy) shl 32) xor ((lo + dx) and 0xffffffffL))
    }

    /** Distance from a point to segment a-b in metres, and how far along it (0..1) the nearest point is. */
    private fun toSeg(lat: Double, lon: Double, aLat: Double, aLon: Double, bLat: Double, bLon: Double): Pair<Double, Double> {
        val k = Math.cos(Math.toRadians(lat)) * 111320.0; val m = 110540.0
        val ax = (aLon - lon) * k; val ay = (aLat - lat) * m
        val bx = (bLon - lon) * k; val by = (bLat - lat) * m
        val dx = bx - ax; val dy = by - ay
        val l2 = dx * dx + dy * dy
        val t = if (l2 < 1e-6) 0.0 else (-(ax * dx + ay * dy) / l2).coerceIn(0.0, 1.0)
        val px = ax + t * dx; val py = ay + t * dy
        return Math.sqrt(px * px + py * py) to t
    }

    /**
     * The road the car is on: the nearest piece of road within [maxM] metres that runs the way the car
     * is heading (within [maxAngle] degrees). Null on roads TDX has no shapes for.
     */
    /** [throughForks]: at a split carry on along the straighter way instead of stopping (for weather, which is regional). */
    fun follow(lat: Double, lon: Double, heading: Double, lengthM: Double, maxM: Double = 40.0, maxAngle: Double = 40.0, throughForks: Boolean = false): Path? {
        var best: Seg? = null; var bestRev = false; var bestScore = Double.MAX_VALUE; var bestT = 0.0
        for (c in around(lat, lon)) for (g in grid[c] ?: continue) {
            val p = g.s.pts; val i = g.i
            val (d, t) = toSeg(lat, lon, p[2 * i], p[2 * i + 1], p[2 * i + 2], p[2 * i + 3])
            if (d > maxM) continue
            val b = Geo.bearing(p[2 * i], p[2 * i + 1], p[2 * i + 2], p[2 * i + 3])
            for (rev in booleanArrayOf(false, true)) {
                val ang = Geo.angleDiff(if (rev) b + 180 else b, heading)
                if (ang > maxAngle) continue
                // prefer a shape drawn the way traffic goes, then the nearest, then the best lined up
                val score = d + ang * 0.5 + if (rev) 15 else 0
                if (score < bestScore) { bestScore = score; best = g; bestRev = rev; bestT = t }
            }
        }
        val g = best ?: return null
        return trace(lat, lon, g, bestRev, bestT, lengthM, throughForks)
    }

    /**
     * Every way the road ahead can go, up to [lengthM]: at each split both ways are followed (at most [maxPaths] in all).
     * For weather, which matters on whichever way the car takes.
     */
    fun followAll(lat: Double, lon: Double, heading: Double, lengthM: Double, maxPaths: Int = 6): List<Path> {
        val first = follow(lat, lon, heading, lengthM) ?: return emptyList()
        val done = ArrayList<Path>(); val todo = ArrayDeque<Path>(); todo.add(first)
        while (todo.isNotEmpty() && done.size + todo.size <= maxPaths + 1) {
            val p = todo.removeFirst()
            val at = p.forkAt
            if (at == null || p.length >= lengthM || p.lat.size < 2) { done.add(p); continue }
            val n = p.lat.size
            val eLat = p.lat[n - 1]; val eLon = p.lon[n - 1]
            val inB = Geo.bearing(p.lat[n - 2], p.lon[n - 2], eLat, eLon)
            val ways = branches(eLat, eLon, inB, p.sections.map { it.first }.toSet())
            if (ways.isEmpty()) { done.add(Path(p.lat, p.lon, p.cum, p.sections, p.secOf, null)); continue }
            for ((g, t) in ways) {
                if (done.size + todo.size >= maxPaths) break
                val rest = trace(eLat, eLon, g, false, t, lengthM - p.length)
                if (rest.length > 1) todo.add(join(p, rest))
            }
        }
        done.addAll(todo)
        return done.take(maxPaths)
    }

    /** Where each way at a split starts: the nearest piece of each other section there that runs on the same way. */
    private fun branches(eLat: Double, eLon: Double, inB: Double, skip: Set<String>): List<Pair<Seg, Double>> {
        val best = HashMap<String, Pair<Seg, Double>>(); val bestD = HashMap<String, Double>()
        for (c in around(eLat, eLon)) for (g in grid[c] ?: continue) {
            if (g.s.id in skip) continue
            val q = g.s.pts; val j = g.i
            val (d, t) = toSeg(eLat, eLon, q[2 * j], q[2 * j + 1], q[2 * j + 2], q[2 * j + 3])
            if (d > JOIN_M) continue
            val b = Geo.bearing(q[2 * j], q[2 * j + 1], q[2 * j + 2], q[2 * j + 3])
            if (Geo.angleDiff(b, inB) > MAX_TURN) continue
            if (d < (bestD[g.s.id] ?: Double.MAX_VALUE)) { bestD[g.s.id] = d; best[g.s.id] = g to t }
        }
        return best.values.toList()
    }

    private fun join(a: Path, b: Path): Path {
        val la = a.lat.toMutableList(); val lo = a.lon.toMutableList(); val cum = a.cum.toMutableList(); val sec = a.secOf.toMutableList()
        for (i in b.lat.indices) {
            val d = Geo.dist(la.last(), lo.last(), b.lat[i], b.lon[i]); if (d < 0.5) continue
            cum.add(cum.last() + d); la.add(b.lat[i]); lo.add(b.lon[i]); sec.add(b.secOf.getOrElse(i) { "" })
        }
        return Path(la.toDoubleArray(), lo.toDoubleArray(), cum.toDoubleArray(), a.sections + b.sections, sec, b.forkAt?.let { a.length + it })
    }

    private fun trace(lat: Double, lon: Double, start: Seg, rev0: Boolean, t0: Double, lengthM: Double, throughForks: Boolean = false): Path {
        val la = ArrayList<Double>(); val lo = ArrayList<Double>(); val cum = ArrayList<Double>()
        val used = ArrayList<Pair<String, Boolean>>()
        val sec = ArrayList<String>()
        var s = start.s; var rev = rev0
        fun add(a: Double, b: Double) {
            if (la.isNotEmpty()) {
                val d = Geo.dist(la.last(), lo.last(), a, b); if (d < 0.5) return
                cum.add(cum.last() + d)
            } else cum.add(0.0)
            la.add(a); lo.add(b); sec.add(s.id)
        }
        val p0 = s.pts; val i = start.i
        // the point on the road level with the car
        add(p0[2 * i] + (p0[2 * i + 2] - p0[2 * i]) * t0, p0[2 * i + 1] + (p0[2 * i + 3] - p0[2 * i + 1]) * t0)
        var k = if (rev) i else i + 1          // next point to walk to
        val visited = HashSet<String>()
        var forkAt: Double? = null
        while (true) {
            visited.add(s.id); used.add(s.id to !rev)
            val p = s.pts; val n = p.size / 2
            while (k in 0 until n && cum.last() < lengthM) {
                add(p[2 * k], p[2 * k + 1]); k += if (rev) -1 else 1
            }
            if (cum.last() >= lengthM || la.size < 2) break
            // end of this section: carry on along the road that continues it most nearly straight. TDX sections
            // overlap a little (the next one starts some way before this one ends), so look for any piece of
            // another section near the end point, not only its first point.
            val eLat = la.last(); val eLon = lo.last()
            val inB = Geo.bearing(la[la.size - 2], lo[lo.size - 2], eLat, eLon)
            var nxt: Seg? = null; var nRev = false; var nScore = Double.MAX_VALUE
            val cands = ArrayList<Pair<Seg, Boolean>>()
            for (c in around(eLat, eLon)) for (g in grid[c] ?: continue) {
                if (g.s.id in visited) continue
                val q = g.s.pts; val j = g.i
                val (d, _) = toSeg(eLat, eLon, q[2 * j], q[2 * j + 1], q[2 * j + 2], q[2 * j + 3])
                if (d > JOIN_M) continue
                val b = Geo.bearing(q[2 * j], q[2 * j + 1], q[2 * j + 2], q[2 * j + 3])
                for (r in booleanArrayOf(false, true)) {
                    val ang = Geo.angleDiff(if (r) b + 180 else b, inB)
                    if (ang > MAX_TURN) continue
                    if (!r) cands.add(g to r)
                    val score = ang + d * 0.3 + if (r) 10 else 0   // drawn against traffic: only if nothing better
                    if (score < nScore) { nScore = score; nxt = g; nRev = r }
                }
            }
            val ng = nxt ?: break
            // a fork (an interchange where the road splits): the two ways part within a few hundred metres.
            // Which one the car takes isn't known yet, so the road ahead ends here; past the split it is found
            // again once the car is on one of them.
            if (!throughForks && cands.any { (g, _) -> g.s.id != ng.s.id && apart(ng, nRev, g, false) > FORK_APART_M }) { forkAt = cum.last(); break }
            s = ng.s; rev = nRev
            sec[sec.size - 1] = s.id
            // walk on from the far end of that piece, skipping points already behind the car's path
            k = if (rev) ng.i else ng.i + 1
            while (k in 0 until s.pts.size / 2) {
                val (al, _) = Geo.alongCross(la[la.size - 2], lo[lo.size - 2], inB, s.pts[2 * k], s.pts[2 * k + 1])
                if (al > Geo.dist(la[la.size - 2], lo[lo.size - 2], eLat, eLon) + 0.5) break
                k += if (rev) -1 else 1
            }
        }
        return Path(la.toDoubleArray(), lo.toDoubleArray(), cum.toDoubleArray(), used, sec, forkAt)
    }

    /** How far apart two continuations are about [FORK_LOOK_M] metres on (each along its own section). */
    private fun apart(a: Seg, ra: Boolean, b: Seg, rb: Boolean): Double {
        val pa = ahead(a, ra, FORK_LOOK_M); val pb = ahead(b, rb, FORK_LOOK_M)
        return Geo.dist(pa.first, pa.second, pb.first, pb.second)
    }

    private fun ahead(g: Seg, rev: Boolean, m: Double): Pair<Double, Double> {
        val p = g.s.pts; val n = p.size / 2
        var k = if (rev) g.i + 1 else g.i
        var la = p[2 * k]; var lo = p[2 * k + 1]; var left = m
        while (true) {
            val nk = if (rev) k - 1 else k + 1
            if (nk !in 0 until n) return la to lo
            val d = Geo.dist(la, lo, p[2 * nk], p[2 * nk + 1])
            if (d >= left) { val t = left / d; return (la + (p[2 * nk] - la) * t) to (lo + (p[2 * nk + 1] - lo) * t) }
            left -= d; la = p[2 * nk]; lo = p[2 * nk + 1]; k = nk
        }
    }

    companion object {
        const val CELL = 0.004          // about 400 m
        const val JOIN_M = 35.0         // section ends this close count as joined
        const val MAX_TURN = 55.0       // a continuation bending more than this is a ramp or another road
        const val FORK_LOOK_M = 250.0   // a fork: two continuations this far on are ...
        const val FORK_APART_M = 60.0   // ... more than this apart (a road's own two carriageways stay closer)
    }
}

/** A stretch of road ahead of the car: points with the metres driven to reach each one. */
/** [sections]: each section driven through, true = along its drawing direction; [secOf]: the section each point lies on. */
/** The road ahead of the car. [forkAt]: metres along where it splits and which way the car goes is not known yet (null = no split). */
class Path(val lat: DoubleArray, val lon: DoubleArray, val cum: DoubleArray, val sections: List<Pair<String, Boolean>>, val secOf: List<String>,
           val forkAt: Double? = null) {
    val length get() = if (cum.isEmpty()) 0.0 else cum.last()

    /** Where a point lies against this road: metres along it and metres off to the side, and the road's direction there. */
    data class Hit(val along: Double, val off: Double, val bearing: Double)

    fun locate(pLat: Double, pLon: Double): Hit? {
        if (lat.size < 2) return null
        var best: Hit? = null
        val k = Math.cos(Math.toRadians(pLat)) * 111320.0; val m = 110540.0
        for (i in 0 until lat.size - 1) {
            val ax = (lon[i] - pLon) * k; val ay = (lat[i] - pLat) * m
            val bx = (lon[i + 1] - pLon) * k; val by = (lat[i + 1] - pLat) * m
            val dx = bx - ax; val dy = by - ay
            val l2 = dx * dx + dy * dy
            val t = if (l2 < 1e-6) 0.0 else (-(ax * dx + ay * dy) / l2).coerceIn(0.0, 1.0)
            val px = ax + t * dx; val py = ay + t * dy
            val d = Math.sqrt(px * px + py * py)
            if (best == null || d < best.off) best = Hit(cum[i] + t * (cum[i + 1] - cum[i]), d, Geo.bearing(lat[i], lon[i], lat[i + 1], lon[i + 1]))
        }
        return best
    }
}
