package tw.aliang.kaiche.core

import org.junit.Assert.*
import org.junit.Test

class RoadWeatherTest {
    private fun res(n: String) = javaClass.getResource("/$n")!!.readText()

    @Test fun tdxEvents() {
        val ev = TdxParse.events(res("tdx_v1_Traffic_RoadEvent_LiveEvent_Freeway.json")) + TdxParse.events(res("tdx_v1_Traffic_RoadEvent_LiveEvent_Highway.json"))
        ev.forEach { println("event ${it.kind} ${it.road} dir=${it.dir} ${it.lat},${it.lon} ${it.desc.take(30)}") }
        assertEquals(6, ev.size)
        val first = ev.first()
        assertEquals(EventKind.WORK, first.kind)
        assertEquals(90.0, first.dir!!, 0.1) // 東向
        // car 2 km west of it heading east -> ahead about 2 km
        val (la, lo) = Geo.move(first.lat, first.lon, 270.0, 2000.0)
        val rb = RoadBrain(); rb.events = ev
        val a = rb.eventsAhead(la, lo, 90.0, 10.0, EventKind.values().toSet())
        assertTrue(a.isNotEmpty()); assertEquals(2000.0, a.first().distM, 30.0)
        // heading west: not ahead (other direction)
        assertTrue(rb.eventsAhead(la, lo, 270.0, 10.0, EventKind.values().toSet()).none { it.ev.id == first.id })
    }

    @Test fun jam() {
        val sh = TdxParse.shapes(res("tdx_v2_Road_Traffic_SectionShape_Freeway.json"), "F:")
        val live = TdxParse.live(res("tdx_v2_Road_Traffic_Live_Freeway.json"), "F:")
        assertEquals(3, sh.size); assertEquals(3, live.size)
        val rb = RoadBrain(); rb.sections = sh
        rb.live = mapOf("F:0003" to (30 to 4))
        // the car on section 0001 (the one before), driving along it: the slow 0003 comes next on the same road
        val s = sh["F:0001"]!!
        val i = 23
        val b = Geo.bearing(s.pts[2 * i], s.pts[2 * i + 1], s.pts[2 * i + 2], s.pts[2 * i + 3])
        val la = s.pts[2 * i]; val lo = s.pts[2 * i + 1]
        val j = rb.jamAhead(la, lo, b, 10.0, 40)
        println("jam: $j")
        assertNotNull(j); assertEquals(30, j!!.speed)
        assertTrue("starts about where 0003 begins: ${j.fromM}", j.fromM in 200.0..600.0)
        assertNull(rb.jamAhead(la, lo, (b + 180) % 360, 10.0, 40))
    }

    @Test fun weather() {
        val rain = """{"success":"true","records":{"Station":[
          {"StationName":"A","StationId":"1","GeoInfo":{"Coordinates":[{"CoordinateName":"TWD67","StationLatitude":"24.50","StationLongitude":"120.50"},{"CoordinateName":"WGS84","StationLatitude":"24.60","StationLongitude":"120.60"}],"CountyName":"彰化縣","TownName":"彰化市"},"RainfallElement":{"Now":{"Precipitation":"3.0"},"Past10Min":{"Precipitation":"2.0"},"Past1hr":{"Precipitation":"18.0"}}},
          {"StationName":"B","StationId":"2","GeoInfo":{"Coordinates":[{"CoordinateName":"WGS84","StationLatitude":"24.40","StationLongitude":"120.60"}],"CountyName":"彰化縣","TownName":"員林市"},"RainfallElement":{"Past10Min":{"Precipitation":"-998.0"},"Past1hr":{"Precipitation":"0.0"}}}]}}"""
        val st = CwaParse.stations(rain)
        assertEquals(2, st.size); assertEquals(24.60, st[0].lat, 1e-6); assertEquals(18.0, st[0].rain1h!!, 1e-6); assertNull(st[1].rain10m)
        val wb = WeatherBrain(); wb.rainStations = st
        wb.warnings = CwaParse.warnings("""{"records":{"location":[{"locationName":"彰化縣","hazardConditions":{"hazards":[{"info":{"phenomena":"大雨","significance":"特報"}}]}},{"locationName":"臺北市","hazardConditions":{"hazards":[]}}]}}""")
        assertEquals(listOf("大雨特報"), wb.warnings["彰化縣"])
        // car 15 km south of A heading north
        val (la, lo) = Geo.move(24.60, 120.60, 180.0, 15000.0)
        val v = wb.view(la, lo, 0.0, 20.0, null)
        println("weather view: $v")
        assertEquals("大雨", v.rainAhead!!.what); assertEquals(15000.0, v.rainAhead!!.distM, 100.0)
        assertTrue(v.warnings.any { it.contains("彰化縣") })

        val fc = CwaParse.forecasts("""{"records":{"Locations":[{"Location":[{"LocationName":"彰化縣","Latitude":"24.0","Longitude":"120.5","WeatherElement":[
          {"ElementName":"溫度","Time":[{"DataTime":"2026-12-17T08:00:00+08:00","ElementValue":[{"Temperature":"22"}]}]},
          {"ElementName":"天氣現象","Time":[{"StartTime":"2026-12-17T06:00:00+08:00","EndTime":"2026-12-17T09:00:00+08:00","ElementValue":[{"Weather":"晴","WeatherCode":"01"}]}]},
          {"ElementName":"3小時降雨機率","Time":[{"StartTime":"2026-12-17T06:00:00+08:00","EndTime":"2026-12-17T09:00:00+08:00","ElementValue":[{"ProbabilityOfPrecipitation":"10"}]}]}]}]}]}}""",
            java.time.OffsetDateTime.parse("2026-12-17T07:00:00+08:00").toInstant().toEpochMilli())
        assertEquals(Forecast("彰化縣", 22, "晴", 10), fc["彰化縣"])
    }
}
