package tw.aliang.kaiche.core

import org.junit.Assert.*
import org.junit.Test

/** The alert comes just before the set distance and says the set distance: "1公里" and "300公尺", at any speed and fix rate. */
class SaidDistanceTest {
    @Test fun saysTheSetDistances() {
        for (kmh in listOf(60.0, 90.0, 110.0, 130.0)) for (gapMs in listOf(1000L, 1500L, 2000L)) {
            val cam = Camera(1, 24.0, 120.6, 110, 0.0, "國道測試", "", RoadType.FREEWAY)
            val al = CameraAlerter(CameraIndex(listOf(cam)))
            val said = ArrayList<String>()
            var d = 2000.0; var t = 0L
            while (d > 0) {
                val (la, lo) = Geo.move(24.0, 120.6, 180.0, d)
                for (a in al.update(la, lo, 0.0, kmh, t)) if (a is Alert.CameraFirst || a is Alert.CameraSecond) said.add(a.speech)
                d -= kmh / 3.6 * gapMs / 1000.0; t += gapMs
            }
            assertTrue("$kmh km/h every $gapMs ms: $said", said.size == 2 && said[0].startsWith("前方1公里") && said[1].startsWith("測速照相300公尺"))
        }
    }
}
