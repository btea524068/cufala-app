package tw.aliang.kaiche.core

import org.junit.Assert.*
import org.junit.Test

/**
 * A city street that starts 30 m beside a 省道 TDX has a shape for, and the 省道 then bends away: the street's
 * own camera is still announced at its set distance (the 省道 is not the road the car is on).
 */
class SideStreetTest {
    private fun line(lat: Double, lon: Double, bearing: Double, steps: Int, turn: Double = 0.0, turnFrom: Int = 0): DoubleArray {
        val out = ArrayList<Double>(); var a = lat; var b = lon; var h = bearing
        for (i in 0..steps) { out.add(a); out.add(b); val (x, y) = Geo.move(a, b, h, 100.0); a = x; b = y; if (i >= turnFrom) h += turn }
        return out.toDoubleArray()
    }
    private fun sec(id: String, p: DoubleArray): Section {
        var a = 90.0; var b = -90.0; var c = 180.0; var d = -180.0
        for (i in 0 until p.size / 2) { a = minOf(a, p[2 * i]); b = maxOf(b, p[2 * i]); c = minOf(c, p[2 * i + 1]); d = maxOf(d, p[2 * i + 1]) }
        return Section(id, p, a, b, c, d)
    }

    @Test fun streetCameraBesideABendingHighway() {
        // the 省道: 30 m north of the street, running beside it for 1 km, then bending away to the north
        val (hLat, hLon) = Geo.move(24.05, 120.46, 0.0, 30.0)
        val hw = line(hLat, hLon, 90.0, 30, turn = -12.0, turnFrom = 10)
        val rb = RoadBrain(); rb.sections = mapOf("H:1" to sec("H:1", hw))
        // the street: straight east; its camera 1300 m along
        val (cl, co) = Geo.move(24.05, 120.46, 90.0, 1300.0)
        val cam = Camera(1, cl, co, 50, 90.0, "測試 街道測速", "", RoadType.GENERAL)
        val al = CameraAlerter(CameraIndex(listOf(cam)))
        al.road = { la, lo, h, len -> rb.pathAhead(la, lo, h, len) }
        var t = 0L; var at: Double? = null
        for (i in 0 until 130) {
            val (la, lo) = Geo.move(24.05, 120.46, 90.0, i * 10.0)
            for (a in al.update(la, lo, 90.0, 45.0, t)) if (a is Alert.CameraFirst && at == null) at = 1300.0 - i * 10.0
            t += 800
        }
        assertNotNull("street camera not announced", at)
        assertTrue("street camera first at $at m (set 500)", at!! in 480.0..540.0)
    }
}
