package tw.aliang.kaiche.core

import org.junit.Assert.*
import org.junit.Test

class RestTest {
    private fun res(n: String) = javaClass.getResource("/$n")!!.readText()
    @Test fun realRest() {
        val rain = CwaParse.stations(res("rest_rain.json"))
        val obs = CwaParse.stations(res("rest_obs.json"))
        val obs3 = CwaParse.stations(res("rest_obs3.json"))
        println("rain stations ${rain.size}, raining ${rain.count { (it.rain1h ?: 0.0) > 0 }}; sample ${rain.first()}")
        println("obs ${obs.size} sample ${obs.first()}; obs3 ${obs3.size} vis ${obs3.count { it.visKm != null }} sample ${obs3.first()}")
        val w = CwaParse.warnings(res("rest_warn.json")); println("warnings $w")
        val fc = CwaParse.forecasts(res("rest_fc.json"), System.currentTimeMillis()); println("forecast $fc")
        assertTrue(rain.size > 500); assertTrue(obs.size > 300); assertTrue(obs3.isNotEmpty())
        assertTrue(rain.all { it.county.isNotEmpty() })
        assertTrue(obs.count { it.temp != null } > 300)
        assertEquals(2, fc.size); assertNotNull(fc["桃園市"]!!.temp); assertNotNull(fc["彰化縣"]!!.weather); assertNotNull(fc["彰化縣"]!!.pop)
        val wb = WeatherBrain(); wb.rainStations = rain; wb.obsStations = obs + obs3; wb.warnings = w
        println("view at 大園 heading south: " + wb.view(25.06, 121.20, 200.0, 20.0, "彰化縣"))
    }
}
