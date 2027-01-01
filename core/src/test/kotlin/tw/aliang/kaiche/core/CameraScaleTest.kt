package tw.aliang.kaiche.core

import org.junit.Assert.*
import org.junit.Test

class CameraScaleTest {
    private val text = javaClass.getResource("/cameras.csv")!!.readText()
    private val cams = CameraCsv.parse(text)
    private val idx = CameraIndex(cams)
    private val st = AlertSettings()

    @Test fun parsesAll() {
        println("cameras parsed: ${cams.size}, with direction: ${cams.count { it.heading != null }}, freeway: ${cams.count { it.road == RoadType.FREEWAY }}, expressway: ${cams.count { it.road == RoadType.EXPRESSWAY }}, limit known: ${cams.count { it.limit > 0 }}")
        assertTrue(cams.size > 1800)
        assertTrue(cams.count { it.road == RoadType.FREEWAY } > 100)
    }

    @Test fun directionWords() {
        val samples = mapOf("北向南" to 180.0, "南往北" to 0.0, "往南" to 180.0, "南向" to 180.0, "西南向東北" to 45.0,
            "東向西" to 270.0, "介壽路往北" to 0.0, "北上" to 0.0, "南下" to 180.0)
        for ((k, v) in samples) assertEquals(k, v, Dir.parse(k)!!, 0.1)
        for (k in listOf("南北雙向", "雙向", "東西雙向", "南向70北向60", "往國道二號方向", "多向", "南北相向", "南向北(區間測速) 北向南(區間測速)"))
            assertNull(k, Dir.parse(k))
    }

    /** Drive toward every camera the way it watches, 1 fix per second, and check both alerts fire at the set distances (not after). */
    @Test fun everyCameraAnnouncedOnApproach() {
        var ok = 0; var miss = 0; val fails = ArrayList<String>()
        for (c in cams) {
            val h = c.heading ?: 0.0
            val first = st.firstM[c.road]!!; val second = st.secondM[c.road]!!
            val speed = if (c.limit > 0) c.limit + 10.0 else 60.0
            val al = CameraAlerter(idx, st)
            var d = first + 600.0
            var t = 0L
            var gotFirst: Double? = null; var gotSecond: Double? = null; var gotOver = false
            while (d > -40) {
                val (la, lo) = Geo.move(c.lat, c.lon, (h + 180) % 360, d)
                for (a in al.update(la, lo, h, speed, t)) when (a) {
                    // the same spot: a camera listed twice (two records 0–60 m apart) counts as this one
                    is Alert.CameraFirst -> if (a.c.cam.id == c.id || Geo.dist(a.c.cam.lat, a.c.cam.lon, c.lat, c.lon) < 60) gotFirst = gotFirst ?: a.c.distM
                    is Alert.CameraSecond -> if (a.c.cam.id == c.id || Geo.dist(a.c.cam.lat, a.c.cam.lon, c.lat, c.lon) < 60) gotSecond = gotSecond ?: a.c.distM
                    is Alert.Overspeed -> gotOver = true
                }
                d -= speed / 3.6; t += 1000
            }
            val step = speed / 3.6 + 2
            // spoken within the last fix before the set distance: never more than a few metres past it
            val good = gotFirst != null && gotFirst!! <= first + step && gotFirst!! > first - 3 &&
                gotSecond != null && gotSecond!! <= second + step && gotSecond!! > second - 3 && (c.limit == 0 || gotOver)
            if (good) ok++ else { miss++; if (fails.size < 25) fails.add("${c.id} ${c.city} ${c.address} first=$gotFirst second=$gotSecond over=$gotOver") }
        }
        println("approach test: ok=$ok miss=$miss of ${cams.size}")
        fails.forEach { println("  MISS $it") }
        assertTrue("too many misses: $miss", miss <= cams.size * 0.03)
    }

    /** Driving the other way past a one-way camera must not announce it. */
    @Test fun oppositeDirectionSilent() {
        var wrong = 0; var n = 0
        for (c in cams) {
            val h = c.heading ?: continue
            n++
            val back = (h + 180) % 360
            val al = CameraAlerter(idx, st)
            var d = 1600.0; var t = 0L
            while (d > -40) {
                val (la, lo) = Geo.move(c.lat, c.lon, h, d)
                if (al.update(la, lo, back, 60.0, t).any { (it is Alert.CameraFirst && it.c.cam.id == c.id) || (it is Alert.CameraSecond && it.c.cam.id == c.id) }) { wrong++; break }
                d -= 60 / 3.6; t += 1000
            }
        }
        println("opposite test: wrongly announced $wrong of $n one-way cameras")
        assertEquals(0, wrong)
    }

    @Test fun silentWhenSlow() {
        val c = cams.first()
        val al = CameraAlerter(idx, st)
        val (la, lo) = Geo.move(c.lat, c.lon, ((c.heading ?: 0.0) + 180) % 360, 200.0)
        assertTrue(al.update(la, lo, c.heading ?: 0.0, 10.0, 0).isEmpty())
    }

    /** A single jumpy fix over the limit must not count; staying over for 3 s must. Checked on every freeway camera with a limit. */
    @Test fun overspeedNeedsThreeSeconds() {
        var falseAlarm = 0; var missed = 0; var n = 0
        for (c in cams.filter { it.road == RoadType.FREEWAY && it.limit > 0 && it.heading != null }) {
            n++
            val h = c.heading!!
            fun run(speeds: List<Double>, onlyThis: Boolean): Boolean {
                val al = CameraAlerter(idx, st); var said = false
                for ((i, v) in speeds.withIndex()) {
                    val (la, lo) = Geo.move(c.lat, c.lon, (h + 180) % 360, 900.0 - i * 30.0)
                    // only this camera's limit counts; a different camera nearby with a lower limit is a real alert
                    if (al.update(la, lo, h, v, i * 1000L).any { it is Alert.Overspeed && (!onlyThis || al.current?.cam?.id == c.id) }) said = true
                }
                return said
            }
            val L = c.limit.toDouble()
            if (run(List(20) { i -> if (i % 4 == 2) L + 15 else L - 3 }, true)) falseAlarm++
            if (!run(List(20) { L + 12 }, false)) { missed++; println("  OVER MISSED ${c.id} ${c.address}") }
        }
        println("overspeed check on $n freeway cameras: false alarms $falseAlarm, missed $missed")
        assertEquals(0, falseAlarm); assertEquals(0, missed)
    }
}
