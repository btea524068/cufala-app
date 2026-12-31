package tw.aliang.kaiche.core

import kotlin.math.*

object Geo {
    const val R = 6371000.0

    /** Distance in metres. */
    fun dist(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = Math.toRadians(lat1); val p2 = Math.toRadians(lat2)
        val dp = p2 - p1; val dl = Math.toRadians(lon2 - lon1)
        val a = sin(dp / 2).pow(2) + cos(p1) * cos(p2) * sin(dl / 2).pow(2)
        return 2 * R * asin(min(1.0, sqrt(a)))
    }

    /** Initial bearing 0..360 from point 1 to point 2. */
    fun bearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = Math.toRadians(lat1); val p2 = Math.toRadians(lat2)
        val dl = Math.toRadians(lon2 - lon1)
        val y = sin(dl) * cos(p2)
        val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
        return (Math.toDegrees(atan2(y, x)) + 360) % 360
    }

    /** Smallest difference between two headings, 0..180. */
    fun angleDiff(a: Double, b: Double): Double {
        val d = abs(a - b) % 360
        return if (d > 180) 360 - d else d
    }

    /** Point at distance m and bearing deg from start. */
    fun move(lat: Double, lon: Double, bearingDeg: Double, m: Double): Pair<Double, Double> {
        val d = m / R; val b = Math.toRadians(bearingDeg)
        val p1 = Math.toRadians(lat); val l1 = Math.toRadians(lon)
        val p2 = asin(sin(p1) * cos(d) + cos(p1) * sin(d) * cos(b))
        val l2 = l1 + atan2(sin(b) * sin(d) * cos(p1), cos(d) - sin(p1) * sin(p2))
        return Math.toDegrees(p2) to Math.toDegrees(l2)
    }

    /**
     * Where a point sits relative to the car: metres ahead along heading (negative = behind)
     * and metres off to the side.
     */
    fun alongCross(carLat: Double, carLon: Double, heading: Double, lat: Double, lon: Double): Pair<Double, Double> {
        val d = dist(carLat, carLon, lat, lon)
        if (d < 0.5) return 0.0 to 0.0
        val b = bearing(carLat, carLon, lat, lon)
        val t = Math.toRadians(b - heading)
        return d * cos(t) to abs(d * sin(t))
    }
}

/** Heading words used in Taiwanese road data, mapped to compass degrees. */
object Dir {
    private const val W = "(東北|東南|西南|西北|東|西|南|北)"
    private val words = mapOf(
        "東北" to 45.0, "東南" to 135.0, "西南" to 225.0, "西北" to 315.0,
        "北" to 0.0, "東" to 90.0, "南" to 180.0, "西" to 270.0
    )

    /**
     * Parse the travel direction a camera or event applies to. Returns null when it applies
     * both ways or the text gives no compass direction.
     * "北向南" / "北往南" / "往南" / "南向" / "南下" all mean heading south.
     */
    fun parse(text: String?): Double? {
        if (text == null) return null
        val t = text.replace(" ", "").replace("　", "")
        if (t.isEmpty()) return null
        if (Regex("雙向|相向|多向|雙線").containsMatchIn(t)) return null
        val found = LinkedHashSet<Double>()
        // "A向B" / "A往B" -> heading toward B
        for (m in Regex(W + "(向|往|至|到)" + W).findAll(t)) words[m.groupValues[3]]?.let { found.add(it) }
        if (found.isEmpty()) {
            if (t.contains("北上")) found.add(0.0)
            if (t.contains("南下")) found.add(180.0)
            for (m in Regex("往" + W).findAll(t)) words[m.groupValues[1]]?.let { found.add(it) }
        }
        if (found.isEmpty()) {
            for (m in Regex(W + "(向|行|側|線)").findAll(t)) words[m.groupValues[1]]?.let { found.add(it) }
        }
        if (found.isEmpty()) Regex("^" + W + "$").find(t)?.let { words[it.groupValues[1]]?.let { d -> found.add(d) } }
        // Two different directions named (e.g. "南向70北向60") -> treat as both ways.
        return if (found.size == 1) found.first() else null
    }
}
