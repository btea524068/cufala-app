package tw.aliang.kaiche.core

import org.junit.Assert.*
import org.junit.Test

class StickyAheadTest {
    private fun ev(id: String, lat: Double, lon: Double) = RoadEvent(id, EventKind.ACCIDENT, "t", "國道一號 南向 49K", lat, lon, 180.0, "國道1號", "")
    private val E = ev("a", 24.900, 121.20)          // 1 km south of the start
    private fun lat(mNorth: Double) = 24.909 + mNorth / 111320.0

    @Test fun staysThroughBendsAndStopsThenGoesAfterPassing() {
        val s = StickyAhead()
        val ids = setOf("a")
        // seen once straight ahead
        var r = s.events(lat(0.0), 121.20, 180.0, listOf(EventAhead(E, 1000.0)), ids)
        assertEquals(1, r.size)
        // a bend points the car away: the straight check finds nothing, it must stay
        r = s.events(lat(-100.0), 121.2005, 120.0, emptyList(), ids)
        assertEquals("kept through a bend", 1, r.size)
        // stopped at a light, not checked
        r = s.events(lat(-100.0), 121.2005, null, null, ids)
        assertEquals("kept while stopped", 1, r.size)
        // still coming closer
        r = s.events(lat(-600.0), 121.20, 180.0, emptyList(), ids)
        assertEquals(1, r.size); assertTrue(r[0].distM < 500)
        // gone past it by 300 m
        r = s.events(lat(-1300.0), 121.20, 180.0, emptyList(), ids)
        assertEquals("dropped after passing", 0, r.size)
    }

    @Test fun goesWhenTurningOffTheRoad() {
        val s = StickyAhead()
        s.events(lat(0.0), 121.20, 180.0, listOf(EventAhead(E, 1000.0)), setOf("a"))
        // took an exit heading east and kept driving away
        var r = emptyList<EventAhead>()
        for (k in 1..15) r = s.events(lat(-200.0), 121.20 + k * 0.001, 90.0, emptyList(), setOf("a"))
        assertEquals("dropped after leaving the road", 0, r.size)
    }

    @Test fun goesWhenTdxClearsIt() {
        val s = StickyAhead()
        s.events(lat(0.0), 121.20, 180.0, listOf(EventAhead(E, 1000.0)), setOf("a"))
        assertEquals(0, s.events(lat(-50.0), 121.20, 180.0, emptyList(), emptySet()).size)
    }

    @Test fun jamCountsDownAndGoesAfterTheEnd() {
        val s = StickyAhead()
        assertNotNull(s.jam(lat(0.0), 121.20, JamAhead(2000.0, 3000.0, 20, false), true))
        val j = s.jam(lat(-500.0), 121.20, null, true)
        assertNotNull("kept through a bend", j); assertEquals(1500.0, j!!.fromM, 5.0)
        for (m in listOf(-1200.0, -1900.0, -2600.0)) assertNotNull(s.jam(lat(m), 121.20, null, true))
        assertNull("dropped after the end", s.jam(lat(-3200.0), 121.20, null, true))
    }

    @Test fun staysOnAParallelRoadUntilPassed() {
        // like the emulator drive: seen 1 km ahead, turn east 300 m, go south on a parallel road, stop, go past
        val s = StickyAhead(); val ids = setOf("a")
        s.events(lat(0.0), 121.20, 180.0, listOf(EventAhead(E, 1000.0)), ids)
        var r = emptyList<EventAhead>()
        for (k in 1..10) { r = s.events(lat(-300.0), 121.20 + k * 0.0003, 90.0, emptyList(), ids); assertEquals("turning east $k", 1, r.size) }
        for (m in listOf(-400.0, -500.0, -600.0, -700.0)) { r = s.events(lat(m), 121.203, 180.0, emptyList(), ids); assertEquals("parallel road $m", 1, r.size) }
        r = s.events(lat(-700.0), 121.203, null, null, ids); assertEquals("stopped", 1, r.size)
        for (m in listOf(-900.0, -1100.0, -1300.0, -1500.0)) r = s.events(lat(m), 121.203, 180.0, emptyList(), ids)
        assertEquals("gone after driving past it", 0, r.size)
    }
}
