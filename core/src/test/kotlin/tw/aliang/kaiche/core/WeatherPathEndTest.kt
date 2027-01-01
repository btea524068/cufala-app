package tw.aliang.kaiche.core

import org.junit.Assert.*
import org.junit.Test

/** The road data the app has ends 4 km ahead, but the road goes on: fog 9 km ahead is still reported; fog off to the side is not. */
class WeatherPathEndTest {
    private fun path(): Path {
        val la = ArrayList<Double>(); val lo = ArrayList<Double>(); val cum = ArrayList<Double>()
        var a = 24.0; var b = 120.6
        for (i in 0..40) { la.add(a); lo.add(b); cum.add(i * 100.0); val (x, y) = Geo.move(a, b, 20.0, 100.0); a = x; b = y }
        return Path(la.toDoubleArray(), lo.toDoubleArray(), cum.toDoubleArray(), emptyList(), List(41) { "" })
    }

    @Test fun fogPastTheEndOfRoadData() {
        val (fl, fo) = Geo.move(24.0, 120.6, 20.0, 9000.0)
        val wb = WeatherBrain(); wb.obsStations = listOf(Station("霧站", fl, fo, "彰化縣", "", weather = "有霧", visKm = 0.2))
        val v = wb.view(24.0, 120.6, 20.0, 20.0, null, path())
        assertNotNull("fog 9 km ahead not reported", v.fogAhead)
        assertEquals(9000.0, v.fogAhead!!.distM, 300.0)
    }

    @Test fun fogFarToTheSideSilent() {
        val (ml, mo) = Geo.move(24.0, 120.6, 20.0, 9000.0)
        val (fl, fo) = Geo.move(ml, mo, 110.0, 8000.0)
        val wb = WeatherBrain(); wb.obsStations = listOf(Station("霧站", fl, fo, "彰化縣", "", weather = "有霧", visKm = 0.2))
        assertNull(wb.view(24.0, 120.6, 20.0, 20.0, null, path()).fogAhead)
    }
}
