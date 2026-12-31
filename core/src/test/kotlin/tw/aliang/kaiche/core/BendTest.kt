package tw.aliang.kaiche.core

import org.junit.Assert.*
import org.junit.Test

/** A city street with no TDX shape that bends gently: the camera is announced at its set distance, not late. */
class BendTest {
    private fun street(turnPer100: Double): List<Triple<Double, Double, Double>> {
        val out = ArrayList<Triple<Double, Double, Double>>()
        var la = 24.05; var lo = 120.46; var h = 80.0
        repeat(150) { out.add(Triple(la, lo, h)); val (a, b) = Geo.move(la, lo, h, 10.0); la = a; lo = b; h += turnPer100 / 10 }
        return out
    }

    private fun firstAt(turnPer100: Double): Double? {
        val pts = street(turnPer100)
        val (cl, co, ch) = pts[120]          // the camera 1200 m along the street
        val cam = Camera(1, cl, co, 50, ch, "測試 市區測速", "", RoadType.GENERAL)
        val al = CameraAlerter(CameraIndex(listOf(cam)))
        var t = 0L
        for (i in 0 until 120) {
            val (la, lo, h) = pts[i]
            for (a in al.update(la, lo, h, 45.0, t)) if (a is Alert.CameraFirst) return (120 - i) * 10.0
            t += 800
        }
        return null
    }

    @Test fun gentleBendOnTime() {
        for (turn in listOf(0.0, 3.0, 5.0, -5.0)) {
            val m = firstAt(turn)
            assertNotNull("turning $turn° per 100 m: not announced", m)
            assertTrue("turning $turn° per 100 m: first at $m m (set 500)", Math.abs(m!! - 500) <= 40)
        }
    }
}
