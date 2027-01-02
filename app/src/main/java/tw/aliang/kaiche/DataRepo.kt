package tw.aliang.kaiche

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import org.json.JSONObject
import tw.aliang.kaiche.core.*
import java.io.File
import java.text.SimpleDateFormat
import java.util.*


/**
 * Downloads and caches all outside data. Every method here runs off the main thread.
 * One shared copy for the whole app (screen and driving service), so the TDX sign-in and the
 * "don't ask too often" timers are shared too.
 */
class DataRepo private constructor(private val ctx: Context) {
    private val prefs = Prefs(ctx)
    val road = RoadBrain()
    val weather = WeatherBrain()
    @Volatile var cameras: CameraIndex = CameraIndex(emptyList())
    @Volatile var forecasts: Map<String, Forecast> = emptyMap()
    @Volatile var roadStatus = "還沒更新"
    @Volatile var weatherStatus = "還沒更新"
    @Volatile var roadUpdated = 0L
    @Volatile var weatherUpdated = 0L

    @Volatile var roadOk = false             // the last road refresh worked
    // ---------- speed cameras ----------
    private val camFile get() = File(ctx.filesDir, "cameras.csv")

    fun loadCameras(): Int {
        val text = if (camFile.exists()) camFile.readText() else ctx.assets.open("cameras.csv").use { it.readBytes().toString(Charsets.UTF_8) }
        val list = CameraCsv.parse(text)
        cameras = CameraIndex(list)
        prefs.put("camCount", list.size)
        if (prefs.str("camDate").isEmpty()) prefs.put("camDate", "內建 2026/12/17")
        return list.size
    }

    /** Download the latest 警政署 CSV; keeps the old file if the new one looks wrong. */
    fun updateCameras(): String {
        return try {
            var url = "https://opdadm.moi.gov.tw/api/v1/no-auth/resource/api/dataset/EA5E6FCD-B82D-43B7-A5CF-E9893253187E/resource/833E7733-CBC9-4D08-8ACD-140349CA96E0/download"
            val testBase = TestHooks.base("cambase")
            if (testBase != null) url = testBase + "cameras.csv"
            else try {
                val meta = JSONObject(Net.get("https://data.gov.tw/api/v2/rest/dataset/7320"))
                val dist = (meta.optJSONObject("result") ?: meta).optJSONArray("distribution")
                if (dist != null) for (i in 0 until dist.length()) {
                    val d = dist.getJSONObject(i)
                    val u = d.optString("resourceDownloadUrl")
                    if ((d.optString("resourceFormat") + u).lowercase().contains("csv") && u.startsWith("https://")) { url = u; break }
                }
            } catch (e: Exception) { Log.w(TAG, "dataset meta: $e") }
            val text = Net.get(url, timeoutMs = 30000)
            val n = CameraCsv.parse(text).size
            Log.i(TAG, "cameras downloaded from $url: $n")
            if (n < 1000) return "下載到的資料不完整（$n 支），先用舊的"
            camFile.writeText(text)
            loadCameras()
            prefs.put("camDate", SimpleDateFormat("yyyy/MM/dd", Locale.TAIWAN).format(Date()))
            prefs.put("camChecked", System.currentTimeMillis())
            "更新好了，全台共 $n 支"
        } catch (e: Exception) { "更新失敗：${why(e)}" }
    }

    fun weeklyCameraUpdate() {
        if (!prefs.bool("weeklyWifi", true)) return
        val last = prefs.sp.getLong("camChecked", 0L)
        if (System.currentTimeMillis() - last < 7 * 86400_000L) return
        if (!onWifi()) return
        updateCameras()
    }

    private fun onWifi(): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    // ---------- TDX road data ----------
    // All the TDX rules (one call at a time, sign-in kept, pause after "too many requests") live in TdxClient.
    private val tdxClient = TdxClient(object : TokenStore {
        override var token: String get() = prefs.str("tdxTok"); set(v) = prefs.put("tdxTok", v)
        override var tokenFor: String get() = prefs.str("tdxTokFor"); set(v) = prefs.put("tdxTokFor", v)
        override var tokenExp: Long get() = prefs.sp.getLong("tdxTokExp", 0L); set(v) = prefs.put("tdxTokExp", v)
    }, authUrl = TestHooks.base("tdxbase")?.let { it + "auth/realms/TDXConnect/protocol/openid-connect/token" } ?: TdxClient.AUTH,
        apiBase = TestHooks.base("tdxbase")?.let { it + "api/basic/" } ?: TdxClient.API)

    val tdxBlockedUntil get() = tdxClient.blockedUntil

    private fun tdx(path: String): String {
        val pair = prefs.tdxPair() ?: throw IllegalStateException("notdx")
        return tdxClient.get(pair.first, pair.second, path)
    }

    private fun cached(name: String, maxAgeMs: Long, fetch: () -> String): String {
        val f = File(ctx.cacheDir, name)
        if (f.exists() && System.currentTimeMillis() - f.lastModified() < maxAgeMs) return f.readText()
        return try { val t = fetch(); f.writeText(t); t } catch (e: Exception) { if (f.exists()) f.readText() else throw e }
    }

    /** Road shapes change rarely: read the saved file again only when it was downloaded anew (it is several MB, and reading it takes a lot of memory). */
    private val shapeMemo = HashMap<String, Pair<Long, Map<String, Section>>>()
    private fun shapeSet(name: String, prefix: String, path: String): Map<String, Section> {
        val f = File(ctx.cacheDir, name)
        val fresh = f.exists() && System.currentTimeMillis() - f.lastModified() < 7 * 86400_000L
        shapeMemo[name]?.let { (t, m) -> if (fresh && t == f.lastModified()) return m }
        val m = TdxParse.shapes(cached(name, 7 * 86400_000L) { tdx(path) }, prefix)
        shapeMemo[name] = f.lastModified() to m
        return m
    }

    private fun isExpress(road: String) = Regex("(台|臺)(6[1-8]|7[2-8]|8[2-8])").containsMatchIn(road) || road.contains("快速")

    private var lastRoadTry = 0L

    /** [force] skips the "not again within a minute" check (used right after a new key is saved). */
    fun refreshRoad(force: Boolean = false) {
        if (prefs.tdxPair() == null) {
            road.events = emptyList(); road.live = emptyMap(); roadOk = false
            roadStatus = "要在設定 → 資料金鑰填 TDX 金鑰才有路況"; return
        }
        val now = System.currentTimeMillis()
        if (!force && now - lastRoadTry < 60_000) return
        lastRoadTry = now
        val wantF = prefs.roadFreeway; val wantH = prefs.roadHighway || prefs.roadExpress
        try {
            val ev = ArrayList<RoadEvent>()
            if (wantF) ev += TdxParse.events(tdx("v1/Traffic/RoadEvent/LiveEvent/Freeway"))
            if (wantH) ev += TdxParse.events(tdx("v1/Traffic/RoadEvent/LiveEvent/Highway")).filter {
                if (it.road.startsWith("國道")) wantF else if (isExpress(it.road)) prefs.roadExpress else prefs.roadHighway
            }
            road.events = ev
            // road shapes: needed to follow the road ahead for events, cameras and congestion (kept a week)
            val shapes = HashMap<String, Section>()
            if (wantF) shapes += shapeSet("shape_f.json", "F:", "v2/Road/Traffic/SectionShape/Freeway")
            if (wantH) shapes += shapeSet("shape_h.json", "H:", "v2/Road/Traffic/SectionShape/Highway")
            if (shapes.keys != road.sections.keys) road.sections = shapes
            if (prefs.ev(EventKind.JAM)) {
                val live = HashMap<String, Pair<Int, Int>>()
                if (wantF) live += TdxParse.live(tdx("v2/Road/Traffic/Live/Freeway"), "F:")
                if (wantH) live += TdxParse.live(tdx("v2/Road/Traffic/Live/Highway"), "H:")
                road.live = live
            } else { road.live = emptyMap() }
            roadUpdated = System.currentTimeMillis(); roadOk = true
            roadStatus = "正常"
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt(); Log.i(TAG, "road: stopped while updating")   // 陪駕 ended mid-update: not a problem to show
        } catch (e: Exception) {
            if (e is java.io.InterruptedIOException && e !is java.net.SocketTimeoutException) { Log.i(TAG, "road: stopped while updating"); return }
            roadOk = false
            val keep = if (roadUpdated > 0) "，先顯示 ${hhmm(roadUpdated)} 的資料" else ""
            roadStatus = why(e) + keep
            Log.w(TAG, "road: $e")
        }
    }

    // ---------- CWA weather ----------
    private fun cwa(id: String, extra: String): String {
        val key = prefs.cwaKey() ?: throw IllegalStateException("nokey")
        val base = TestHooks.base("cwabase") ?: "https://opendata.cwa.gov.tw/"
        return Net.get(base + "api/v1/rest/datastore/$id?Authorization=${Net.enc(key)}&format=JSON$extra", timeoutMs = 30000)
    }

    fun counties(): List<String> {
        val l = ArrayList<String>()
        prefs.home.substringBefore("|").takeIf { it.isNotBlank() }?.let { l.add(it) }
        prefs.dest()?.substringBefore("|")?.takeIf { it.isNotBlank() }?.let { if (it !in l) l.add(it) }
        return l.map { WeatherBrain.norm(it) }
    }

    private var lastWeatherTry = 0L

    fun refreshWeather(force: Boolean = false) {
        if (prefs.cwaKey() == null) { weatherStatus = "要在設定 → 資料金鑰填氣象署授權碼"; return }
        if (!force && System.currentTimeMillis() - lastWeatherTry < 60_000) return
        lastWeatherTry = System.currentTimeMillis()
        try {
            val geo = "&GeoInfo=" + Net.enc("Coordinates,CountyName")
            weather.rainStations = CwaParse.stations(cwa("O-A0002-001", "&RainfallElement=" + Net.enc("Past10Min,Past1hr") + geo))
            weather.obsStations = CwaParse.stations(cwa("O-A0001-001", "&WeatherElement=" + Net.enc("Weather,AirTemperature") + geo)) +
                (try { CwaParse.stations(cwa("O-A0003-001", "&WeatherElement=" + Net.enc("Weather,VisibilityDescription,AirTemperature") + geo)) } catch (e: Exception) { emptyList() })
            weather.warnings = try { CwaParse.warnings(cwa("W-C0033-001", "")) } catch (e: Exception) { emptyMap() }
            val cs = counties()
            if (cs.isNotEmpty()) forecasts = try {
                CwaParse.forecasts(cwa("F-D0047-089", "&LocationName=" + Net.enc(cs.joinToString(",")) + "&ElementName=" + Net.enc("溫度,天氣現象,3小時降雨機率")), System.currentTimeMillis())
            } catch (e: Exception) { forecasts }
            weatherUpdated = System.currentTimeMillis()
            weatherStatus = "正常"
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt(); Log.i(TAG, "weather: stopped while updating")
        } catch (e: Exception) {
            if (e is java.io.InterruptedIOException && e !is java.net.SocketTimeoutException) { Log.i(TAG, "weather: stopped while updating"); return }
            weatherStatus = "連不上：${why(e)}" + if (weatherUpdated > 0) "，先顯示 ${hhmm(weatherUpdated)} 的資料" else ""
            Log.w(TAG, "weather: $e")
        }
    }

    // ---------- connection tests for the settings page ----------
    /** Checks the TDX key with one small call; on success the road data is loaded right away. */
    fun testTdx(): KeyTest {
        if (prefs.tdxPair() == null) return KeyTest(false, "Client Id 和 Client Secret 兩格都要填")
        return try {
            TdxParse.events(tdx("v1/Traffic/RoadEvent/LiveEvent/Freeway?%24top=1"))
            Thread { refreshRoad(force = true) }.start()
            KeyTest(true, "✓ 連得上，金鑰正確。路況正在更新")
        } catch (e: Exception) { KeyTest(false, "✗ " + why(e)) }
    }

    fun testCwa(): KeyTest = try {
        if (prefs.cwaKey() == null) KeyTest(false, "授權碼還沒填")
        else {
            val t = cwa("W-C0033-001", "&limit=1")
            if (t.contains("\"success\":\"true\"") || t.contains("records")) {
                Thread { refreshWeather(force = true) }.start()
                KeyTest(true, "✓ 連得上，授權碼正確。天氣正在更新")
            } else KeyTest(false, "✗ 回應不正確，請確認授權碼整串都有貼上")
        }
    } catch (e: Exception) { KeyTest(false, "✗ " + why(e)) }.also { Log.i(TAG, "cwatest ${it.ok} ${it.msg}") }

    /** Refresh whatever is stale; called when the screen opens, so it shows data before driving too. */
    fun refreshIfOld() {
        if (System.currentTimeMillis() - weatherUpdated > 10 * 60_000L) refreshWeather()
        if (System.currentTimeMillis() - roadUpdated > prefs.refreshMin * 60_000L) refreshRoad()
    }

    companion object {
        const val TAG = "Kaiche"
        @Volatile private var inst: DataRepo? = null
        fun get(ctx: Context): DataRepo = inst ?: synchronized(this) { inst ?: DataRepo(ctx.applicationContext).also { inst = it } }

        fun hhmm(t: Long): String = SimpleDateFormat("HH:mm", Locale.TAIWAN).format(Date(t))

        fun why(e: Exception): String = when {
            e is RateLimited -> "TDX 說查詢太頻繁，${hhmm(e.until)} 會自動再試"
            e is BadKey -> "Client Id 或 Client Secret 不對，請到 TDX 會員中心整串重新複製貼上"
            e is HttpError && (e.code == 401 || e.code == 403) -> "金鑰不對或沒權限（${e.code}）"
            e is HttpError && e.code == 429 -> "查詢太頻繁，等一下會再試"
            e is HttpError -> "伺服器回應 ${e.code}"
            e is IllegalStateException && e.message == "nokey" -> "沒填授權碼"
            e is IllegalStateException && e.message == "notdx" -> "沒填 TDX 金鑰"
            e is java.net.UnknownHostException || e is java.net.SocketTimeoutException || e is java.net.ConnectException -> "沒有網路或連線逾時"
            e is java.io.IOException -> "連線中斷"
            e is org.json.JSONException -> "資料格式看不懂（伺服器可能在維護）"
            else -> "連線出了問題"
        }
    }
}

data class KeyTest(val ok: Boolean, val msg: String)
