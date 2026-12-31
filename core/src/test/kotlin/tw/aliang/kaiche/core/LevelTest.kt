package tw.aliang.kaiche.core

import org.junit.Assert.*
import org.junit.Test

class LevelTest {
    private val real = CameraCsv.parse(javaClass.getResource("/cameras.csv")!!.readText())

    @Test fun wordsInAddresses() {
        fun lay(a: String) = real.first { it.address == a }.layer
        assertEquals(Layer.UPPER, lay("台61線29.5K(高架)"))
        assertEquals(Layer.UPPER, lay("國道一號五楊高架北向64.3公里"))
        assertEquals(Layer.LOWER, lay("台61線南下平面50.8K處"))
        assertEquals(Layer.LOWER, lay("市民高架道下建國南路"))
        assertEquals(Layer.ANY, lay("樂群一路(基湖路口西往東天橋下(金泰公園))"))
        assertEquals(Layer.ANY, lay("嘉峰路高鐵橋下"))
        println("cameras with a level in the address: up=${real.count { it.layer == Layer.UPPER }} down=${real.count { it.layer == Layer.LOWER }}")
    }

    private fun cam(id: Int, lat: Double, lon: Double, road: RoadType, layer: Layer, lim: Int) =
        Camera(id, lat, lon, lim, 0.0, "test$id", "", road, layer)

    /** Drive north past a spot where an elevated road and the ground road below both have a camera. */
    private fun drive(cams: List<Camera>, choice: LevelChoice): Pair<List<Alert>, Boolean> {
        val al = CameraAlerter(CameraIndex(cams))
        al.level = choice
        val out = ArrayList<Alert>(); var asked = false
        var d = 1500.0; var t = 0L
        while (d > -50) {
            val (la, lo) = Geo.move(25.0, 121.2, 180.0, d)
            out.addAll(al.update(la, lo, 0.0, 80.0, t))
            if (al.levelAsk) asked = true
            d -= 80 / 3.6; t += 1000
        }
        return out to asked
    }

    @Test fun stackedRoads() {
        val (sLat, sLon) = 25.0 to 121.2
        val up = cam(1, sLat, sLon, RoadType.EXPRESSWAY, Layer.UPPER, 90)
        val down = cam(2, Geo.move(sLat, sLon, 90.0, 12.0).first, Geo.move(sLat, sLon, 90.0, 12.0).second, RoadType.GENERAL, Layer.ANY, 50)
        val cams = listOf(up, down)
        fun ids(a: List<Alert>) = a.filterIsInstance<Alert.CameraFirst>().flatMap { listOf(it.c.cam.id) + it.others.map { o -> o.id } }.toSet() +
            a.filterIsInstance<Alert.CameraSecond>().flatMap { listOf(it.c.cam.id) + it.others.map { o -> o.id } }
        val (auto, asked) = drive(cams, LevelChoice.AUTO)
        assertTrue("switch must show", asked)
        auto.forEach { println("AUTO: ${it.speech}") }
        val sp = auto.filterIsInstance<Alert.CameraFirst>().single().speech
        assertTrue(sp, sp.contains("高架上限速90") && sp.contains("平面道路限速50"))
        assertEquals(setOf(1, 2), ids(auto))
        assertTrue("80 km/h is under the elevated road's 90: no overspeed while the level is not chosen", auto.none { it is Alert.Overspeed })
        val (upper, _) = drive(cams, LevelChoice.UPPER)
        assertEquals(setOf(1), ids(upper))
        assertTrue("no overspeed for the ground road's 50 when on the elevated road", upper.none { it is Alert.Overspeed })
        val (lower, _) = drive(cams, LevelChoice.LOWER)
        assertEquals(setOf(2), ids(lower))
        upper.forEach { println("UPPER: ${it.speech}") }; lower.forEach { println("LOWER: ${it.speech}") }
        assertTrue("80 on the ground road's 50 is speeding", lower.any { it is Alert.Overspeed })
    }

    /** An ordinary road with no elevated road above: no switch, no level words. */
    @Test fun plainRoadNoSwitch() {
        val (al, asked) = drive(listOf(cam(1, 25.0, 121.2, RoadType.GENERAL, Layer.ANY, 50)), LevelChoice.AUTO)
        assertFalse(asked)
        assertTrue(al.filterIsInstance<Alert.CameraFirst>().all { !it.speech.contains("平面") && !it.speech.contains("高架") })
    }

    /** Across all real cameras: how many spots would show the switch when driving toward them. */
    @Test fun realSwitchCount() {
        val idx = CameraIndex(real); var n = 0
        for (c in real) {
            val h = c.heading ?: 0.0
            val al = CameraAlerter(idx)
            val (la, lo) = Geo.move(c.lat, c.lon, (h + 180) % 360, 400.0)
            al.update(la, lo, h, 60.0, 0)
            if (al.levelAsk) n++
        }
        println("real cameras where the level switch shows on approach: $n of ${real.size}")
        assertTrue(n < real.size / 4)
    }

    @Test fun nextCamera() {
        val cams = listOf(cam(1, 25.0, 121.2, RoadType.GENERAL, Layer.ANY, 50),
            cam(2, Geo.move(25.0, 121.2, 0.0, 2000.0).first, 121.2, RoadType.GENERAL, Layer.ANY, 50))
        val al = CameraAlerter(CameraIndex(cams))
        val (la, lo) = Geo.move(25.0, 121.2, 180.0, 300.0)
        al.update(la, lo, 0.0, 50.0, 0)
        assertEquals(1, al.current!!.cam.id); assertEquals(2, al.next!!.cam.id)
        assertEquals(2300.0, al.next!!.distM, 30.0)
    }
}
