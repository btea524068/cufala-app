package tw.aliang.kaiche.core

import org.junit.Assert.*
import org.junit.Test

/**
 * A heavy-rain gauge 4 km away in a straight line but further along a curving road is rain AHEAD, not rain here:
 * 「現在這裡」 stays dry and 「前方」 shows the heavy rain (it used to count every gauge within 5 km as here).
 */
class RainAheadNotHereTest {
    @Test fun gaugeAheadOnCurveIsNotHere() {
        // a road going north 3 km, then bending north-east for 5 km
        val lat = ArrayList<Double>(); val lon = ArrayList<Double>()
        var p = 24.0 to 120.6
        lat.add(p.first); lon.add(p.second)
        for (i in 1..30) { p = Geo.move(p.first, p.second, 0.0, 100.0); lat.add(p.first); lon.add(p.second) }
        for (i in 1..50) { p = Geo.move(p.first, p.second, 60.0, 100.0); lat.add(p.first); lon.add(p.second) }
        val cum = DoubleArray(lat.size); for (i in 1 until lat.size) cum[i] = cum[i - 1] + Geo.dist(lat[i - 1], lon[i - 1], lat[i], lon[i])
        val path = Path(lat.toDoubleArray(), lon.toDoubleArray(), cum, emptyList(), List(lat.size) { "" }, null)
        // heavy rain gauge on the road 4.5 km along (about 4 km away in a straight line); a dry gauge right beside the car
        val gAt = Geo.move(lat[30], lon[30], 60.0, 1500.0)   // 3 km north, then 1.5 km along the bend
        val heavy = Station("雨", gAt.first, gAt.second, "南投縣", "", rain1h = 22.0, rain10m = 6.0)
        val dry = Station("旁", 24.0005, 120.6005, "南投縣", "", rain1h = 0.0, rain10m = 0.0)
        val wb = WeatherBrain(); wb.rainStations = listOf(heavy, dry)
        println("straight-line distance to the gauge: ${Geo.dist(24.0, 120.6, gAt.first, gAt.second).toInt()} m")
        val v = wb.view(24.0, 120.6, 0.0, 10.0, null, paths = listOf(path))
        println("view: $v")
        assertEquals("大雨", v.rainAhead?.what)
        assertEquals(4500.0, v.rainAhead!!.distM, 150.0)
        assertFalse("here must not say heavy rain: ${v.hereText}", v.hereText?.contains("大雨") == true)
    }

    /** Light rain 3 km on and heavy rain 6 km on: 「前方」 reports the heavy rain (and where it starts), not just the nearest drizzle. */
    @Test fun heavierRainFurtherOnIsShown() {
        val lat = ArrayList<Double>(); val lon = ArrayList<Double>()
        var p = 24.0 to 120.6
        lat.add(p.first); lon.add(p.second)
        for (i in 1..100) { p = Geo.move(p.first, p.second, 0.0, 100.0); lat.add(p.first); lon.add(p.second) }
        val cum = DoubleArray(lat.size); for (i in 1 until lat.size) cum[i] = cum[i - 1] + Geo.dist(lat[i - 1], lon[i - 1], lat[i], lon[i])
        val path = Path(lat.toDoubleArray(), lon.toDoubleArray(), cum, emptyList(), List(lat.size) { "" }, null)
        val light = Station("小", lat[30], lon[30], "南投縣", "", rain1h = 1.0, rain10m = 0.5)
        val heavy = Station("大", lat[60], lon[60], "南投縣", "", rain1h = 22.0, rain10m = 6.0)
        val wb = WeatherBrain(); wb.rainStations = listOf(light, heavy)
        val v = wb.view(24.0, 120.6, 0.0, 10.0, null, paths = listOf(path))
        println("view: $v")
        assertEquals("大雨", v.rainAhead?.what)
        assertEquals(6000.0, v.rainAhead!!.distM, 150.0)
    }
}
