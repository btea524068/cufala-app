package tw.aliang.kaiche.core

import org.junit.Assert.*
import org.junit.Test

/**
 * A city street with no TDX shape that runs straight overall but wiggles (the car's heading swings up to ±15°
 * at each small curve or lane shift): the camera is still announced at its set distance, and a camera on a
 * parallel street 150 m to the side is never announced.
 */
class WiggleTest {
    private fun street(swing: Double): List<Triple<Double, Double, Double>> {
        val out = ArrayList<Triple<Double, Double, Double>>()
        var la = 24.06; var lo = 120.52
        for (i in 0 until 160) {
            val h = 30.0 + swing * Math.sin(i * Math.PI / 6)      // a swing every 120 m
            out.add(Triple(la, lo, h)); val (a, b) = Geo.move(la, lo, h, 10.0); la = a; lo = b
        }
        return out
    }

    private fun run(swing: Double, sideM: Double): Double? {
        val pts = street(swing)
        val (cl, co, _) = pts[130]
        val (sl, so) = Geo.move(cl, co, 120.0, sideM)          // to the side of the street (0 = on it)
        val cam = Camera(1, sl, so, 50, 30.0, "測試 市區測速", "", RoadType.GENERAL)
        val al = CameraAlerter(CameraIndex(listOf(cam)))
        var t = 0L
        for (i in 0 until 130) {
            val (la, lo, h) = pts[i]
            for (a in al.update(la, lo, h, 45.0, t)) if (a is Alert.CameraFirst) return (130 - i) * 10.0
            t += 800
        }
        return null
    }

    @Test fun wigglyStreetOnTime() {
        for (swing in listOf(5.0, 10.0, 15.0)) {
            val m = run(swing, 0.0)
            assertNotNull("swinging ±$swing°: not announced", m)
            assertTrue("swinging ±$swing°: first at $m m (set 500)", m!! in 480.0..540.0)
        }
    }

    @Test fun parallelStreetSilent() {
        for (swing in listOf(0.0, 10.0, 15.0)) assertNull("swinging ±$swing°: camera 150 m to the side was announced", run(swing, 150.0))
    }
}
