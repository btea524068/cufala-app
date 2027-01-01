package tw.aliang.kaiche.core

import org.junit.Assert.*
import org.junit.Test

/**
 * Real-driving cases for "前方路況" following the road the car is on (not a straight line):
 * a freeway that bends, the other carriageway, a road alongside, a road crossing below, a ramp at a junction,
 * a car on a small lane, and a slow section round a bend.
 */
class RoadNetTest {
    // walk from a start point, turning by `turns` (degrees per 100 m step)
    private fun line(lat: Double, lon: Double, bearing: Double, steps: Int, turn: Double = 0.0, stepM: Double = 100.0): DoubleArray {
        val out = ArrayList<Double>(); var la = lat; var lo = lon; var b = bearing
        out.add(la); out.add(lo)
        repeat(steps) { val (a, c) = Geo.move(la, lo, b, stepM); la = a; lo = c; out.add(la); out.add(lo); b += turn }
        return out.toDoubleArray()
    }
    private fun sec(id: String, p: DoubleArray): Section {
        var a = 99.0; var b = -99.0; var c = 999.0; var d = -999.0
        for (i in 0 until p.size / 2) { a = minOf(a, p[2 * i]); b = maxOf(b, p[2 * i]); c = minOf(c, p[2 * i + 1]); d = maxOf(d, p[2 * i + 1]) }
        return Section(id, p, a, b, c, d)
    }
    private fun rev(p: DoubleArray): DoubleArray { val n = p.size / 2; return DoubleArray(p.size) { i -> val k = n - 1 - i / 2; p[2 * k + i % 2] } }
    private fun ev(id: String, lat: Double, lon: Double, dir: Double? = null, kind: EventKind = EventKind.ACCIDENT) =
        RoadEvent(id, kind, "事故", "測試 $id", lat, lon, dir, "國道3號", "")
    private fun last(p: DoubleArray) = p[p.size - 2] to p[p.size - 1]
    private fun at(p: DoubleArray, i: Int) = p[2 * i] to p[2 * i + 1]
    private val all = EventKind.values().toSet()

    // 國3-like: southbound section 1 straight 3 km, section 2 bends 90° to the west over 3 km
    private val s1 = line(24.90, 121.30, 180.0, 30)
    private val s2 = line(last(s1).first, last(s1).second, 180.0, 30, turn = 3.0)
    // northbound carriageway: 25 m east of it, drawn northward
    private val n1 = rev(line(24.90, 121.30 + 25 / 101000.0, 180.0, 30))
    // a road alongside, 400 m east, straight south (e.g. 台1 next to 國1)
    private val side = line(24.90, 121.30 + 400 / 101000.0, 180.0, 70)

    private fun brain(events: List<RoadEvent>, extra: Map<String, Section> = emptyMap()): RoadBrain {
        val b = RoadBrain()
        b.sections = mapOf("F:S1" to sec("F:S1", s1), "F:S2" to sec("F:S2", s2), "F:N1" to sec("F:N1", n1), "H:SIDE" to sec("H:SIDE", side)) + extra
        b.events = events
        return b
    }

    /** Where the place text leaves out the street name: on a shaped road (with or without a heading), not on a street 200 m away. */
    @Test fun onMainRoadWithAndWithoutHeading() {
        val b = brain(emptyList())
        val (la, lo) = at(s1, 10)
        assertTrue(b.onMainRoad(la, lo, 180.0))
        assertTrue(b.onMainRoad(la, lo, null))
        val offLo = lo - 200 / 101000.0
        assertFalse(b.onMainRoad(la, offLo, null))
        assertFalse(b.onMainRoad(la, offLo, 180.0))
    }

    @Test fun eventRoundTheBendIsAhead_atItsRoadDistance() {
        // 2.5 km into the bend: 5.5 km along the road, much less in a straight line and far off the car's heading
        val (la, lo) = at(s2, 25)
        val b = brain(listOf(ev("BEND", la, lo, 180.0)))
        val r = b.eventsAhead(24.90, 121.30, 180.0, 10.0, all)
        assertEquals(listOf("BEND"), r.map { it.ev.id })
        assertTrue("distance along the road ${r[0].distM}", Math.abs(r[0].distM - 5500) < 60)
        // the old straight look would have missed it
        val (along, cross) = Geo.alongCross(24.90, 121.30, 180.0, la, lo)
        assertTrue("it is ${cross.toInt()} m off a straight line ($along)", cross > 1000)
    }

    @Test fun otherCarriagewayIsNotAhead() {
        val (la, lo) = at(n1, 10)   // on the northbound side, 2 km south of the car
        val b = brain(listOf(ev("NORTH", la, lo, 0.0), ev("NODIR", la + 0.0, lo + 400 / 101000.0)))
        assertTrue(b.eventsAhead(24.90, 121.30, 180.0, 10.0, all).none { it.ev.id == "NORTH" })
    }

    @Test fun roadAlongsideIsNotAhead() {
        val (la, lo) = at(side, 20)   // 2 km ahead in a straight line, 400 m to the side, same direction
        val b = brain(listOf(ev("SIDE", la, lo, 180.0)))
        assertTrue(b.eventsAhead(24.90, 121.30, 180.0, 10.0, all).isEmpty())
    }

    @Test fun crossingRoadStraightAheadAfterTheBendIsNotAhead() {
        // straight south of the bend start, 2 km on, a road crossing east-west: the freeway turns away, so not ahead
        val (la, lo) = Geo.move(last(s1).first, last(s1).second, 180.0, 2000.0)
        val cross = line(la, lo - 1500 / 101000.0, 90.0, 30)
        val b = brain(listOf(ev("X", la, lo, 90.0)), mapOf("H:X" to sec("H:X", cross)))
        assertTrue(b.eventsAhead(24.90, 121.30, 180.0, 10.0, all).isEmpty())
    }

    @Test fun eventBehindIsNotAhead() {
        val (la, lo) = at(s1, 5)
        val b = brain(listOf(ev("BEHIND", la, lo, 180.0)))
        val (cl, co) = at(s1, 15)
        assertTrue(b.eventsAhead(cl, co, 180.0, 10.0, all).isEmpty())
    }

    @Test fun rampAtJunctionTakesTheMainRoad() {
        // at the end of S1 a ramp leaves 70° to the east; an event on the ramp is not on the main road
        val ramp = line(last(s1).first, last(s1).second, 110.0, 20)
        val (rl, ro) = at(ramp, 10)
        val (ml, mo) = at(s2, 10)
        val b = brain(listOf(ev("RAMP", rl, ro), ev("MAIN", ml, mo, 180.0)), mapOf("F:RAMP" to sec("F:RAMP", ramp)))
        assertEquals(listOf("MAIN"), b.eventsAhead(24.90, 121.30, 180.0, 10.0, all).map { it.ev.id })
    }

    @Test fun smallLaneHasNothingAhead() {
        // a lane 1 km west of the freeway, heading south: an event on the freeway is not "ahead" on the lane
        val (la, lo) = at(s1, 20)
        val b = brain(listOf(ev("F", la, lo, 180.0)))
        assertNull(b.pathAhead(24.90, 121.30 - 1000 / 101000.0, 180.0, 1000.0))
        assertTrue(b.eventsAhead(24.90, 121.30 - 1000 / 101000.0, 180.0, 10.0, all).isEmpty())
    }

    @Test fun gpsAFewMetresOffAndHeadingNoisyStillOnTheRoad() {
        val (la, lo) = at(s2, 10)
        val b = brain(listOf(ev("E", la, lo, 180.0)))
        val car = Geo.move(24.90, 121.30, 90.0, 15.0)   // 15 m east of the line, heading 18° off
        assertEquals(1, b.eventsAhead(car.first, car.second, 198.0, 10.0, all).size)
    }

    @Test fun shapeDrawnAgainstTrafficStillFollowed() {
        val b = RoadBrain()
        b.sections = mapOf("F:A" to sec("F:A", rev(s1)), "F:B" to sec("F:B", rev(s2)))
        val (la, lo) = at(s2, 20)
        b.events = listOf(ev("E", la, lo, null))
        val r = b.eventsAhead(24.90, 121.30, 180.0, 10.0, all)
        assertEquals(1, r.size); assertTrue("${r[0].distM}", Math.abs(r[0].distM - 5000) < 60)
    }

    @Test fun slowSectionRoundTheBend() {
        val b = brain(emptyList())
        b.live = mapOf("F:S2" to (25 to 3), "F:N1" to (10 to 4), "H:SIDE" to (5 to 5))
        val j = b.jamAhead(24.90, 121.30, 180.0, 10.0, 40)!!
        assertEquals(25, j.speed)                      // the other carriageway (10) and the road alongside (5) don't count
        assertTrue("${j.fromM}", Math.abs(j.fromM - 3000) < 60)
    }

    @Test fun noShapesYetFallsBackToStraightLook() {
        val b = RoadBrain()
        val (la, lo) = at(s1, 20)
        b.events = listOf(ev("E", la, lo, 180.0))
        assertEquals(1, b.eventsAhead(24.90, 121.30, 180.0, 10.0, all).size)
    }

    @Test fun cameraRoundTheBendFoundAtRoadDistance() {
        val net = RoadNet(listOf(sec("S1", s1), sec("S2", s2)))
        val (la, lo) = at(s2, 3)   // 3.3 km along the road
        val idx = CameraIndex(listOf(Camera(1, la, lo, 100, 189.0, "國道3號", "", RoadType.FREEWAY)))
        val al = CameraAlerter(idx, AlertSettings())
        al.road = { a, b, h, l -> net.follow(a, b, h, l) }
        val (cl, co) = at(s1, 24)  // 900 m before it along the road
        val r = al.aheadAll(cl, co, 180.0, 1300.0)
        assertEquals(1, r.size); assertTrue("${r[0].distM}", Math.abs(r[0].distM - 900) < 40)
    }

    /** An interchange where the road splits in two (Y): what lies past the split is not "ahead" until the car is on one way. */
    /** Weather ahead follows both ways at a split: fog 6 km down the branch is reported 1 km before the split, and so is rain on the main way. */
    @Test fun weatherAheadOnBothWaysAtASplit() {
        val main = line(24.80, 121.30, 180.0, 20)
        val (fl, fo) = last(main)
        val keep = line(fl, fo, 180.0, 80)
        val branch = line(fl, fo, 230.0, 80)
        val b = RoadBrain()
        b.sections = mapOf("F:M" to sec("F:M", main), "F:K" to sec("F:K", keep), "F:B" to sec("F:B", branch))
        val (cl, co) = at(main, 10)
        val paths = b.pathsAhead(cl, co, 180.0, 20000.0)
        assertEquals("two ways past the split", 2, paths.size)
        val (gl, go) = at(branch, 60)
        val (rl, ro) = at(keep, 70)
        val wb = WeatherBrain()
        wb.obsStations = listOf(Station("霧", gl, go, "X", "", weather = "有霧", visKm = 0.2))
        wb.rainStations = listOf(Station("雨", rl, ro, "X", "", rain1h = 25.0))
        val v = wb.view(cl, co, 180.0, 20.0, null, paths = paths)
        assertNotNull("fog on the branch", v.fogAhead); assertEquals(7000.0, v.fogAhead!!.distM, 300.0)
        assertNotNull("rain on the main way", v.rainAhead); assertEquals(8000.0, v.rainAhead!!.distM, 300.0)
    }

    @Test fun forkAhead_neitherWayIsAssumed() {
        // main road south 2 km, then it splits: the main way keeps south, a branch bears 30° to the south-west
        val main = line(24.80, 121.30, 180.0, 20)
        val (fl, fo) = last(main)
        val keep = line(fl, fo, 180.0, 30)
        val branch = line(fl, fo, 210.0, 30)
        val b = RoadBrain()
        b.sections = mapOf("F:M" to sec("F:M", main), "F:K" to sec("F:K", keep), "F:B" to sec("F:B", branch))
        val (kl, ko) = at(keep, 8)      // 800 m past the split on the main way
        val (bl, bo) = at(branch, 8)    // 800 m past the split on the branch
        b.events = listOf(ev("KEEP", kl, ko, 180.0), ev("BRANCH", bl, bo, 210.0), ev("BEFORE", at(main, 15).first, at(main, 15).second, 180.0))
        // 1 km before the split: only what is before the split
        val (cl, co) = at(main, 10)
        assertEquals(listOf("BEFORE"), b.eventsAhead(cl, co, 180.0, 10.0, all).map { it.ev.id })
        val path = b.pathAhead(cl, co, 180.0, 5000.0)!!
        assertTrue("the road ahead stops at the split (${path.forkAt})", path.forkAt != null && Math.abs(path.forkAt!! - 1000) < 60)
        // weather looks on past the split (it covers a few km either side anyway)
        val wpath = b.pathAhead(cl, co, 180.0, 5000.0, throughForks = true)!!
        assertNull(wpath.forkAt); assertTrue("${wpath.length}", wpath.length > 3900)
        // on the branch, 200 m after the split: the branch event, not the main-way one
        val (ol, oo) = at(branch, 2)
        assertEquals(listOf("BRANCH"), b.eventsAhead(ol, oo, 210.0, 10.0, all).map { it.ev.id })
        // cameras the same: one on each way past the split is not said before the split
        val cams = listOf(Camera(1, kl, ko, 100, 180.0, "主線", "", RoadType.FREEWAY), Camera(2, bl, bo, 90, 210.0, "匝道", "", RoadType.FREEWAY))
        val al = CameraAlerter(CameraIndex(cams)); al.road = { a, o, h, len -> b.pathAhead(a, o, h, len) }
        val (al1, ao1) = at(main, 18)   // 200 m before the split: both cameras are about 1 km ahead in a straight-ish line
        assertTrue(al.aheadAll(al1, ao1, 180.0, 1300.0).none { it.cam.id == 2 })
        assertEquals(listOf(2), al.aheadAll(ol, oo, 210.0, 1300.0).map { it.cam.id })
    }

    /** A road's two carriageways drawn as separate sections next to each other are not a fork. */
    @Test fun parallelSectionsAreNotAFork() {
        val b = brain(emptyList())
        val p = b.pathAhead(24.90, 121.30, 180.0, 5000.0)!!
        assertNull(p.forkAt)
        assertTrue(p.length > 4900)
    }
}
