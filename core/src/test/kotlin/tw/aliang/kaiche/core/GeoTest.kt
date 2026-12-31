package tw.aliang.kaiche.core

import org.junit.Assert.*
import org.junit.Test

class GeoTest {
    @Test fun distAndMove() {
        val (la, lo) = Geo.move(25.0, 121.2, 90.0, 1000.0)
        assertEquals(1000.0, Geo.dist(25.0, 121.2, la, lo), 2.0)
        assertEquals(90.0, Geo.bearing(25.0, 121.2, la, lo), 0.5)
    }
    @Test fun dirParse() {
        assertEquals(0.0, Dir.parse("北上")!!, 0.1)
        assertEquals(180.0, Dir.parse("南下")!!, 0.1)
        assertNull(Dir.parse("雙向"))
        assertNull(Dir.parse(""))
    }
    @Test fun speak() {
        assertEquals("1公里", Speak.dist(1000.0))
        assertEquals("800公尺", Speak.dist(790.0))
    }
}
