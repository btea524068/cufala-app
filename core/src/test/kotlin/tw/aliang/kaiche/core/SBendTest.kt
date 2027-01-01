package tw.aliang.kaiche.core

import org.junit.Assert.*
import org.junit.Test

/**
 * A city street with an S-bend before its camera (like 鹿港 鹿東路): straight, then bearing off 18° one way, then 18° the
 * other way back onto the line. The camera is seen far off and must still be said at its set distance; a camera on a
 * street 150 m to the side is never said.
 */
class SBendTest {
    private fun street(): List<Triple<Double, Double, Double>> {
        val out = ArrayList<Triple<Double, Double, Double>>()
        var la = 24.055; var lo = 120.45
        for (i in 0 until 160) {
            val m = i * 10.0
            val h = when { m < 600 -> 90.0; m < 900 -> 72.0; m < 1200 -> 108.0; else -> 90.0 }
            out.add(Triple(la, lo, h)); val (a, b) = Geo.move(la, lo, h, 10.0); la = a; lo = b
        }
        return out
    }

    private fun firstAt(sideM: Double): Double? {
        val pts = street()
        val (cl, co, _) = pts[140]
        val (sl, so) = Geo.move(cl, co, 180.0, sideM)
        val al = CameraAlerter(CameraIndex(listOf(Camera(1, sl, so, 50, 90.0, "測試 市區測速", "", RoadType.GENERAL))))
        var t = 0L
        for (i in 0 until 140) {
            val (la, lo, h) = pts[i]
            for (a in al.update(la, lo, h, 45.0, t)) if (a is Alert.CameraFirst) return (140 - i) * 10.0
            t += 800
        }
        return null
    }

    @Test fun sBendOnTime() {
        val m = firstAt(0.0)
        assertNotNull("not announced", m)
        assertTrue("first at $m m (set 500)", m!! in 480.0..540.0)
    }

    @Test fun sideStreetSilent() = assertNull(firstAt(150.0))
}
