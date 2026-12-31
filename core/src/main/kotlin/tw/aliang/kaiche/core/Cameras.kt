package tw.aliang.kaiche.core

enum class RoadType { FREEWAY, EXPRESSWAY, GENERAL }

/** Which level of a two-level road a camera watches. ANY = ordinary road (or not stated). */
enum class Layer(val word: String) { UPPER("高架上"), LOWER("平面"), ANY("") }

data class Camera(
    val id: Int,
    val lat: Double,
    val lon: Double,
    val limit: Int,          // km/h, 0 = unknown
    val heading: Double?,    // direction of traffic it watches, null = both / unknown
    val address: String,
    val city: String,
    val road: RoadType,
    val layer: Layer = Layer.ANY
)

object CameraCsv {
    /** Split one CSV line, handling quotes. */
    fun split(line: String): List<String> {
        val out = ArrayList<String>(); val sb = StringBuilder(); var q = false; var i = 0
        while (i < line.length) {
            val c = line[i]
            if (q) {
                if (c == '"') { if (i + 1 < line.length && line[i + 1] == '"') { sb.append('"'); i++ } else q = false }
                else sb.append(c)
            } else when (c) {
                '"' -> q = true
                ',' -> { out.add(sb.toString().trim()); sb.setLength(0) }
                else -> sb.append(c)
            }
            i++
        }
        out.add(sb.toString().trim())
        return out
    }

    fun roadType(address: String, city: String = "", dept: String = ""): RoadType {
        val a = address.replace(" ", "")
        if (city.startsWith("國道") || dept.contains("國道公路警察")) return RoadType.FREEWAY
        if (Regex("^(國道|國[0-9一二三四五六七八十]+號)|高速公路|中山高|北二高").containsMatchIn(a)) return RoadType.FREEWAY
        if (Regex("快速道路|快速公路|台6[1-8]|臺6[1-8]|台7[2-8]|臺7[2-8]|台8[2-8]|臺8[2-8]|高架|環快|快速").containsMatchIn(a)) return RoadType.EXPRESSWAY
        return RoadType.GENERAL
    }

    /** Read the level from the address: 高架下/橋下/平面 = ground road, 高架/橋上/上方 = upper level. */
    fun layerOf(address: String): Layer {
        val a = address.replace(" ", "")
        // under a footbridge / railway bridge, or where a ramp comes down: only one road level there
        if (Regex("天橋|高鐵|鐵路|下橋處|下坡處").containsMatchIn(a)) return Layer.ANY
        if (Regex("高架[道橋]?下|橋下|平面|下方|地面").containsMatchIn(a)) return Layer.LOWER
        if (Regex("高架|橋上|上方|上層").containsMatchIn(a)) return Layer.UPPER
        return Layer.ANY
    }

    private fun idx(h: List<String>, vararg names: String): Int {
        for (n in names) { val i = h.indexOfFirst { it.equals(n, true) }; if (i >= 0) return i }
        for (n in names) { val i = h.indexOfFirst { it.contains(n, true) }; if (i >= 0) return i }
        return -1
    }

    /** Parse the 警政署 測速執法設置點 CSV. Rows without a valid Taiwan coordinate are skipped. */
    fun parse(text: String): List<Camera> {
        val lines = text.removePrefix("﻿").lines().filter { it.isNotBlank() }
        if (lines.isEmpty()) return emptyList()
        val h = split(lines[0]).map { it.removePrefix("﻿") }
        val iLat = idx(h, "Latitude", "緯度"); val iLon = idx(h, "Longitude", "經度")
        val iDir = idx(h, "direct", "方向"); val iLim = idx(h, "limit", "限速")
        val iAddr = idx(h, "Address", "地址", "設置地址"); val iCity = idx(h, "CityName", "縣市")
        val iReg = idx(h, "RegionName", "鄉鎮"); val iDept = idx(h, "DeptNm", "警局")
        if (iLat < 0 || iLon < 0) return emptyList()
        val out = ArrayList<Camera>()
        for ((n, line) in lines.drop(1).withIndex()) {
            val f = split(line)
            fun g(i: Int) = if (i in f.indices) f[i] else ""
            var lat = g(iLat).toDoubleOrNull() ?: continue
            var lon = g(iLon).toDoubleOrNull() ?: continue
            if (lat > 100 && lon < 100) { val t = lat; lat = lon; lon = t } // swapped columns
            if (lat !in 21.5..26.5 || lon !in 118.0..122.5) continue
            val lim = Regex("[0-9]+").find(g(iLim))?.value?.toIntOrNull() ?: 0
            val addr = g(iAddr)
            out.add(Camera(n, lat, lon, if (lim in 10..130) lim else 0, Dir.parse(g(iDir)), addr,
                g(iCity) + g(iReg), roadType(addr, g(iCity), g(iDept)), layerOf(addr)))
        }
        return out
    }
}

/** Grid index for fast "what is near me" lookups. */
class CameraIndex(val cameras: List<Camera>) {
    private val cell = 0.02 // about 2 km
    private val grid = HashMap<Long, MutableList<Camera>>()
    private fun key(a: Int, b: Int) = a.toLong() * 100000L + b
    init {
        for (c in cameras) grid.getOrPut(key((c.lat / cell).toInt(), (c.lon / cell).toInt())) { ArrayList() }.add(c)
    }
    fun near(lat: Double, lon: Double, radiusM: Double): List<Camera> {
        val r = (radiusM / 2000.0).toInt() + 1
        val a = (lat / cell).toInt(); val b = (lon / cell).toInt()
        val out = ArrayList<Camera>()
        for (i in a - r..a + r) for (j in b - r..b + r) grid[key(i, j)]?.let { out.addAll(it) }
        return out.filter { Geo.dist(lat, lon, it.lat, it.lon) <= radiusM }
    }
}
