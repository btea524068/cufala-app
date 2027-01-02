package tw.aliang.kaiche.core

import org.json.JSONArray
import org.json.JSONObject
import java.time.OffsetDateTime

data class Station(
    val name: String, val lat: Double, val lon: Double, val county: String, val town: String,
    val rain1h: Double? = null, val rain10m: Double? = null,
    val weather: String? = null, val temp: Double? = null, val visKm: Double? = null
)

data class Forecast(val place: String, val temp: Int?, val weather: String?, val pop: Int?)

object CwaParse {
    /** Stations from O-A0001-001 / O-A0002-001 / O-A0003-001 (REST "records" or file "cwaopendata" form). */
    fun stations(text: String): List<Station> {
        val out = ArrayList<Station>()
        J.walk(J.parse(text)) { o ->
            val name = o.optString("StationName", o.optString("stationName", ""))
            if (name.isEmpty()) return@walk
            var lat: Double? = null; var lon: Double? = null
            val coords = J.find(o, "Coordinates")
            if (coords is JSONArray) {
                for (i in 0 until coords.length()) {
                    val c = coords.optJSONObject(i) ?: continue
                    val la = c.optString("StationLatitude").toDoubleOrNull(); val lo = c.optString("StationLongitude").toDoubleOrNull()
                    if (la != null && lo != null && (lat == null || c.optString("CoordinateName").contains("WGS84"))) { lat = la; lon = lo }
                }
            }
            if (lat == null) { lat = J.num(o, "StationLatitude") ?: J.num(o, "lat"); lon = J.num(o, "StationLongitude") ?: J.num(o, "lon") }
            if (lat == null || lon == null || lat !in 21.0..27.0 || lon !in 118.0..123.0) return@walk
            val rain = o.opt("RainfallElement")
            val we = o.opt("WeatherElement")
            val wx = (we as? JSONObject)?.optString("Weather")?.takeIf { it.isNotBlank() && !it.startsWith("-9") }
            out.add(Station(
                name, lat, lon, J.str(o, "CountyName") ?: "", J.str(o, "TownName") ?: "",
                rain1h = rain?.let { J.num(J.find(it, "Past1hr"), "Precipitation") },
                rain10m = rain?.let { J.num(J.find(it, "Past10Min"), "Precipitation") },
                weather = wx,
                temp = we?.let { (it as? JSONObject)?.optString("AirTemperature")?.toDoubleOrNull()?.takeIf { t -> t > -50 } },
                visKm = we?.let { vis(J.str(it, "VisibilityDescription")) }
            ))
        }
        return out
    }

    /** "1.4" -> 1.4, "3-6" -> 3, ">30" -> 30, "<0.1" -> 0.1; missing -> null. */
    fun vis(s: String?): Double? {
        if (s == null) return null
        val m = Regex("[0-9]+(\\.[0-9]+)?").find(s) ?: return null
        val v = m.value.toDouble()
        return if (s.trim().startsWith("-")) null else v
    }

    /** W-C0033-001: county -> list like "大雨特報". */
    fun warnings(text: String): Map<String, List<String>> {
        val out = LinkedHashMap<String, MutableList<String>>()
        J.walk(J.parse(text)) { o ->
            val name = o.optString("locationName", o.optString("LocationName", ""))
            if (name.isEmpty()) return@walk
            val hz = J.find(o, "hazards") ?: J.find(o, "hazard") ?: return@walk
            J.walk(hz) { h ->
                val ph = h.optString("phenomena", h.optString("Phenomena", ""))
                if (ph.isNotEmpty()) {
                    val sig = h.optString("significance", h.optString("Significance", "特報"))
                    val label = ph + (if (sig.isBlank()) "特報" else sig)
                    val l = out.getOrPut(name) { ArrayList() }
                    if (label !in l) l.add(label)
                }
            }
        }
        return out
    }

    private fun timeOf(o: JSONObject, key: String): Long? = try {
        val s = J.str(o, key) ?: return null
        OffsetDateTime.parse(s.replace(" ", "T").let { if (Regex("[+-][0-9]{2}:[0-9]{2}$|Z$").containsMatchIn(it)) it else "$it+08:00" }).toInstant().toEpochMilli()
    } catch (e: Exception) { null }

    /** Pick the time slot that covers now (or the next one). */
    private fun pick(times: JSONArray, now: Long): JSONObject? {
        var best: JSONObject? = null
        for (i in 0 until times.length()) {
            val t = times.optJSONObject(i) ?: continue
            val st = timeOf(t, "StartTime") ?: timeOf(t, "DataTime") ?: timeOf(t, "startTime") ?: timeOf(t, "dataTime")
            val en = timeOf(t, "EndTime") ?: timeOf(t, "endTime")
            if (st != null && en != null && now in st until en) return t
            if (st != null && en == null && st <= now) best = t
            if (best == null && st != null && st > now) return t
        }
        return best ?: times.optJSONObject(0)
    }

    private fun value(t: JSONObject, vararg keys: String): String? {
        val ev = t.opt("ElementValue") ?: t.opt("elementValue") ?: t.opt("parameter")
        val o = when (ev) { is JSONArray -> ev.optJSONObject(0); is JSONObject -> ev; else -> null } ?: return null
        for (k in keys) { val v = o.optString(k, ""); if (v.isNotEmpty()) return v }
        for (k in o.keys()) { val v = o.optString(k, ""); if (v.isNotEmpty()) return v }
        return null
    }

    /** F-D0047-0xx forecasts: place name -> forecast for now. */
    fun forecasts(text: String, now: Long): Map<String, Forecast> {
        val out = LinkedHashMap<String, Forecast>()
        J.walk(J.parse(text)) { o ->
            val name = o.optString("LocationName", o.optString("locationName", ""))
            val els = o.optJSONArray("WeatherElement") ?: o.optJSONArray("weatherElement")
            if (name.isEmpty() || els == null) return@walk
            var temp: Int? = null; var wx: String? = null; var pop: Int? = null
            for (i in 0 until els.length()) {
                val e = els.optJSONObject(i) ?: continue
                val en = e.optString("ElementName", e.optString("elementName", ""))
                val times = e.optJSONArray("Time") ?: e.optJSONArray("time") ?: continue
                val t = pick(times, now) ?: continue
                when {
                    en == "溫度" || en == "T" || en == "平均溫度" -> if (temp == null) temp = value(t, "Temperature", "value")?.toDoubleOrNull()?.toInt()
                    en == "天氣現象" || en == "Wx" -> wx = value(t, "Weather", "value")
                    en.contains("降雨機率") || en.startsWith("PoP") -> if (pop == null) pop = value(t, "ProbabilityOfPrecipitation", "value")?.toIntOrNull()
                }
            }
            out[name] = Forecast(name, temp, wx, pop)
        }
        return out
    }
}

enum class Rain(val word: String) { LIGHT("小雨"), RAIN("下雨"), HEAVY("大雨") }

data class WeatherAhead(val distM: Double, val what: String, val station: Station)

data class WeatherView(
    val hereText: String?,          // e.g. "18° 小雨"
    val county: String?,
    val rainAhead: WeatherAhead?,
    val fogAhead: WeatherAhead?,
    val warnings: List<String>,     // e.g. "彰化縣 大雨特報"
    val aheadSky: String? = null    // e.g. "19° 多雲" at the far end of the road ahead
)

/** Works out the weather around and ahead of the car from the latest CWA data. */
class WeatherBrain {
    var rainStations: List<Station> = emptyList()
    var obsStations: List<Station> = emptyList()
    var warnings: Map<String, List<String>> = emptyMap()

    private fun rainLevelOf(a: WeatherAhead): Rain = rainLevel(a.station) ?: Rain.LIGHT

    fun rainLevel(s: Station): Rain? {
        val h = s.rain1h ?: 0.0; val m = s.rain10m ?: 0.0
        return when {
            h >= 15 || m >= 5 -> Rain.HEAVY
            h >= 3 || m >= 1 -> Rain.RAIN
            h >= 0.5 || m >= 0.5 -> Rain.LIGHT
            else -> null
        }
    }

    /**
     * Stations along the way ahead: beside any road the car may take (each way at a split, when the road data is
     * known; past the end of that data, straight on from where it ends), else in a widening band straight ahead.
     */
    private fun corridor(list: List<Station>, lat: Double, lon: Double, heading: Double, aheadKm: Double, paths: List<Path>): List<Pair<Station, Double>> {
        val known = paths.filter { it.length > 2000 }
        return list.mapNotNull { s ->
            if (known.isNotEmpty()) {
                if (Geo.dist(lat, lon, s.lat, s.lon) > aheadKm * 1000 + 3000) return@mapNotNull null
                var best: Double? = null
                for (path in known) {
                    val h = path.locate(s.lat, s.lon)
                    if (h != null && h.along in 1000.0..aheadKm * 1000 && h.off <= 3000) { best = minOf(best ?: h.along, h.along); continue }
                    val n = path.lat.size
                    if (path.length < aheadKm * 1000 && n >= 2) {
                        val eLa = path.lat[n - 1]; val eLo = path.lon[n - 1]
                        var j = n - 2
                        while (j > 0 && Geo.dist(path.lat[j], path.lon[j], eLa, eLo) < 200) j--
                        val b = Geo.bearing(path.lat[j], path.lon[j], eLa, eLo)
                        val (a2, x2) = Geo.alongCross(eLa, eLo, b, s.lat, s.lon)
                        val along = path.length + a2
                        if (a2 > 0 && along <= aheadKm * 1000 && x2 <= 2500 + a2 * 0.15) best = minOf(best ?: along, along)
                    }
                }
                return@mapNotNull best?.let { s to it }
            }
            val (along, cross) = Geo.alongCross(lat, lon, heading, s.lat, s.lon)
            if (along in 1000.0..aheadKm * 1000 && cross <= 2500 + along * 0.15) s to along else null
        }.sortedBy { it.second }
    }

    fun view(lat: Double, lon: Double, heading: Double?, aheadKm: Double, destCounty: String?, path: Path? = null, paths: List<Path> = listOfNotNull(path)): WeatherView {
        val near = (obsStations + rainStations).minByOrNull { Geo.dist(lat, lon, it.lat, it.lon) }
        val county = near?.takeIf { Geo.dist(lat, lon, it.lat, it.lon) < 30000 }?.county
        fun nearest(f: (Station) -> Boolean) = obsStations.filter(f).minByOrNull { Geo.dist(lat, lon, it.lat, it.lon) }
            ?.takeIf { Geo.dist(lat, lon, it.lat, it.lon) < 15000 }
        val tempSt = nearest { it.temp != null }
        val wxSt = nearest { it.weather != null }
        // rain here: what the nearest rain gauge (within 3 km) measures; a gauge further on belongs to the road ahead
        val hereGauge = rainStations.filter { Geo.dist(lat, lon, it.lat, it.lon) < 3000 }.minByOrNull { Geo.dist(lat, lon, it.lat, it.lon) }
        val rainHere = hereGauge?.let { rainLevel(it) }
        val hereParts = ArrayList<String>()
        tempSt?.temp?.let { hereParts.add("${Math.round(it)}°") }
        when {
            rainHere != null -> hereParts.add(rainHere.word)
            wxSt?.weather != null -> hereParts.add(wxSt.weather)
        }
        var rainAhead: WeatherAhead? = null; var fogAhead: WeatherAhead? = null; var aheadSky: String? = null
        val counties = LinkedHashSet<String>()
        county?.let { counties.add(it) }
        if (heading != null) {
            for ((s, along) in corridor(rainStations, lat, lon, heading, aheadKm, paths)) {
                counties.add(s.county)
                if (s === hereGauge) continue
                val lv = rainLevel(s) ?: continue
                if (rainHere != null && lv <= rainHere) continue
                // the heaviest rain on the road ahead (where it starts): light rain nearer must not hide heavy rain further on
                if (rainAhead == null || lv > rainLevelOf(rainAhead!!)) rainAhead = WeatherAhead(along, lv.word, s)
            }
            for ((s, along) in corridor(obsStations, lat, lon, heading, aheadKm, paths)) {
                counties.add(s.county)
                val fog = (s.weather?.contains("霧") == true) || (s.visKm != null && s.visKm < 1.0)
                if (fog && fogAhead == null) fogAhead = WeatherAhead(along, "起霧", s)
                if (s.weather != null || s.temp != null)
                    aheadSky = listOfNotNull(s.temp?.let { "${Math.round(it)}°" }, s.weather).joinToString(" ")
            }
        }
        destCounty?.let { counties.add(it) }
        val w = ArrayList<String>()
        for (c in counties) for (x in warnings[norm(c)] ?: warnings[c] ?: emptyList()) w.add("$c $x")
        return WeatherView(if (hereParts.isEmpty()) null else hereParts.joinToString(" "), county, rainAhead, fogAhead, w, aheadSky)
    }

    companion object {
        fun norm(c: String) = c.replace("台", "臺")
    }
}
