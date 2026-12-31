package tw.aliang.kaiche.core

import org.junit.Assert.*
import org.junit.Test

/** The same camera is not said twice the same way within 10 minutes; the way back past a two-way camera is said again. */
class RepeatTest {
    private val cam = Camera(1, 24.08, 120.54, 50, null, "雙向測速 測試", "", RoadType.GENERAL, Layer.ANY)

    private fun pass(al: CameraAlerter, heading: Double, t0: Long): Pair<Int, Long> {
        var t = t0; var n = 0
        var d = 900.0
        while (d > -80) {
            val (la, lo) = Geo.move(cam.lat, cam.lon, (heading + 180) % 360, d)
            n += al.update(la, lo, heading, 45.0, t).count { it is Alert.CameraFirst || it is Alert.CameraSecond }
            d -= 45 / 3.6; t += 1000
        }
        return n to t
    }

    @Test fun sameWayOnceBackAgain() {
        val al = CameraAlerter(CameraIndex(listOf(cam)))
        val (n1, t1) = pass(al, 0.0, 0)
        assertTrue("first pass north is said", n1 >= 1)
        val (n2, t2) = pass(al, 180.0, t1 + 60_000)
        assertTrue("way back south, a minute later, is said again", n2 >= 1)
        val (n3, t3) = pass(al, 0.0, t2 + 60_000)
        assertEquals("north again within 10 minutes is not repeated", 0, n3)
        val (n4, _) = pass(al, 0.0, t3 + 11 * 60_000)
        assertTrue("north again after 10 minutes is said", n4 >= 1)
    }
}
