package tw.aliang.kaiche

import android.util.Log
import tw.aliang.kaiche.core.*
import java.util.Locale

/** One line in the road card: kind word, main line, second line (lane, how long the queue is, until when). */
data class EventLine(val kind: String, val line: String, val detail: String)

/**
 * Works out road events, congestion and weather for a position and fills [DriveState].
 * The driving service runs it with [speak] set; the main screen runs it without speaking, so the
 * screen shows data before the drive starts too.
 */
class Brain(private val repo: DataRepo, private val prefs: Prefs, private val speak: ((String, String) -> Unit)?) {
    private val said = Announcer()
    private val sticky = StickyAhead()
    private var lastWxLine = ""

    private fun fmtKm(m: Double) = if (m >= 1000) String.format(Locale.TAIWAN, "%.1f km", m / 1000) else "${(m / 10).toInt() * 10} m"
    private fun ago(t: Long): String { val m = (System.currentTimeMillis() - t) / 60000; return if (m < 1) "剛剛" else "$m 分鐘前" }

    /** [hasLoc] false means no location permission or no fix yet; [heading] null means not moving yet. */
    fun run(lat: Double?, lon: Double?, heading: Double?, speedKmh: Int, locNote: String) {
        try {
            val now = System.currentTimeMillis()
            val ahead = prefs.aheadKm.toDouble()
            val lines = ArrayList<EventLine>()
            val moving = lat != null && lon != null && heading != null
            if (lat != null && lon != null) {
                // what is straight ahead now (only while moving); the card then keeps each item until it is
                // passed or the car leaves that road, so bends and red lights don't make it blink out
                val check = moving && speedKmh >= 5
                val fresh = if (check) repo.road.eventsAhead(lat, lon, heading!!, ahead, prefs.kinds()) else null
                val listed = repo.road.events.filter { it.kind in prefs.kinds() }.map { it.id }.toSet()
                for (e in sticky.events(lat, lon, if (check) heading else null, fresh, listed, repo.road.hasShapes).take(4)) {
                    val d = e.distM
                    lines.add(EventLine(e.ev.kind.word, "前方 ${fmtKm(d)}・" + where(e.ev), detail(e.ev)))
                    if (speak != null && check && said.once("ev:" + e.ev.id, now)) {
                        val t = "前方${Speak.dist(d)}${e.ev.kind.word}" + when (e.ev.kind) {
                            EventKind.ACCIDENT -> "，請小心"; EventKind.CLOSURE -> "，注意改道"; EventKind.OBSTACLE -> "，請注意"; else -> ""
                        }
                        speak.invoke(t, "road")
                    }
                }
                if (prefs.ev(EventKind.JAM)) {
                    val j = sticky.jam(lat, lon, if (check) repo.road.jamAhead(lat, lon, heading!!, ahead, prefs.jamKmh) else null, check, repo.road.hasShapes)
                    if (j != null) {
                        if (j.closed) lines.add(0, EventLine("封閉", "前方 ${fmtKm(j.fromM)} 道路封閉", "請注意改道"))
                        else {
                            val len = maxOf(j.toM - j.fromM, 300.0)
                            // compared with driving that stretch at a normal 90 km/h
                            val slower = if (j.speed > 0) Math.round(len / 1000 * (60.0 / j.speed - 60.0 / 90.0)).toInt() else 0
                            lines.add(0, EventLine("車多", "前方 ${fmtKm(j.fromM)}–${fmtKm(j.toM)}・平均 ${j.speed} km/h",
                                if (slower >= 1) "比順暢時慢約 $slower 分鐘" else "車速變慢"))
                        }
                        if (speak != null && check && said.once("jam", now, 15 * 60_000L)) {
                            val t = if (j.closed) "前方${Speak.dist(j.fromM)}道路封閉" else "前方${Speak.dist(j.fromM)}開始塞車，車速約${j.speed}公里"
                            speak.invoke(t, "road")
                        }
                    } else if (check && speedKmh > 50) said.forget("jam")
                }
            }
            DriveState.events = lines
            DriveState.roadEmpty = when {
                prefs.tdxPair() == null -> "要在設定 → 資料金鑰填 TDX 金鑰才有路況"
                lat == null -> "要有位置才知道前方路況"
                (!moving || speedKmh < 5) && lines.isEmpty() -> "開動後顯示前方路況"
                !repo.roadOk && repo.roadUpdated == 0L -> "路況資料還沒拿到"
                lines.isEmpty() && lon != null && heading != null && repo.road.hasShapes && repo.road.pathAhead(lat!!, lon, heading, 300.0) == null ->
                    "你在一般道路上，交通部只有國道、省道、快速道路的即時路況"
                else -> "前方沒有狀況"
            }
            DriveState.roadNote = when {
                prefs.tdxPair() == null -> ""
                repo.roadUpdated == 0L || !repo.roadOk -> repo.roadStatus
                else -> "${ago(repo.roadUpdated)}更新"
            }

            // weather: always 現在這裡 / 前方 / 家 / 目的地 (when one is chosen), then warnings
            val cells = ArrayList<Pair<String, String>>()
            val aheadW = maxOf(ahead, 20.0)
            val hasWx = repo.weatherUpdated > 0
            // every way the road can go ahead (both ways at a split): the weather there matters whichever way you take
            val wpaths = if (lat != null && lon != null && heading != null) repo.road.pathsAhead(lat, lon, heading, aheadW * 1000) else emptyList()
            val v = if (lat != null && lon != null && hasWx) repo.weather.view(lat, lon, heading, aheadW, prefs.dest()?.substringBefore("|"), paths = wpaths) else null
            cells.add("現在這裡" to when {
                lat == null -> locNote
                !hasWx -> repo.weatherStatus
                else -> v?.hereText ?: "附近沒有測站資料"
            })
            val ra = v?.rainAhead; val fa = v?.fogAhead
            val wxLine = "weather ahead paths=${wpaths.map { it.length.toInt() }} rain=${ra?.let { "${it.what}@${it.distM.toInt()}" }} fog=${fa?.distM?.toInt()}"
            if (wxLine != lastWxLine) { lastWxLine = wxLine; android.util.Log.i(DataRepo.TAG, wxLine) }
            cells.add(when {
                ra != null && prefs.wRain -> "前方 ${(ra.distM / 1000).toInt()} 公里" to ra.what
                fa != null && prefs.wFog -> "前方 ${(fa.distM / 1000).toInt()} 公里" to "起霧，能見度低"
                lat == null -> "前方 ${aheadW.toInt()} 公里" to locNote
                heading == null -> "前方 ${aheadW.toInt()} 公里" to "開動後就知道往哪開"
                !hasWx -> "前方 ${aheadW.toInt()} 公里" to repo.weatherStatus
                else -> "前方 ${aheadW.toInt()} 公里" to ((v?.aheadSky?.let { "$it，" } ?: "") + "沒下雨")
            })
            if (speak != null && v != null && speedKmh >= 5) {
                if (ra != null && prefs.wRain && ra.what != "小雨" && said.once("rain:${ra.what}", now, 20 * 60_000L))
                    speak.invoke("前方${Speak.dist(ra.distM)}開始${if (ra.what == "大雨") "下大雨" else "下雨"}，注意車距", "weather")
                if (fa != null && prefs.wFog && said.once("fog", now, 20 * 60_000L))
                    speak.invoke("前方${Speak.dist(fa.distM)}起霧，能見度低", "weather")
            }
            if (speak != null && v != null) for (w in v.warnings) {
                val heavy = Regex("大雨|豪雨").containsMatchIn(w); val fog = w.contains("霧"); val wc = Regex("風|低溫").containsMatchIn(w)
                val on = (heavy && prefs.wHeavy) || (fog && prefs.wFog) || (wc && prefs.wWindCold)
                if (on && said.once("warn:$w", now, 6 * 3600_000L)) speak.invoke(w.replace(" ", ""), "weather")
            }
            fun fc(place: String?, label: String) {
                if (place == null) return
                val name = "$label・${place.substringAfter("|")}"
                val f = repo.forecasts[WeatherBrain.norm(place.substringBefore("|"))]
                if (f == null) { cells.add(name to if (hasWx) "還沒有預報" else repo.weatherStatus); return }
                cells.add(name to listOfNotNull(f.temp?.let { "$it°" }, f.weather, f.pop?.let { "降雨 $it%" }).joinToString(" "))
            }
            fc(prefs.home, "家"); fc(prefs.dest(), "目的地")
            val warns = v?.warnings ?: repo.weather.warnings.let { m ->
                repo.counties().flatMap { c -> (m[c] ?: emptyList()).map { "$c $it" } }
            }
            if (warns.isNotEmpty()) cells.add("特報" to warns.joinToString("、"))
            DriveState.weatherCells = cells
            // when the newest try failed, say so (with the time of the data still shown) instead of looking current
            DriveState.weatherNote = if (!hasWx) "" else if (repo.weatherStatus != "正常") repo.weatherStatus else "${ago(repo.weatherUpdated)}更新"
            DriveState.changed()
        } catch (e: Exception) { Log.e(DataRepo.TAG, "brain", e) }
    }

    /** Main line: road and kilometre / lane, kept short. */
    private fun where(e: RoadEvent): String {
        val d = (e.desc.ifEmpty { e.title }).replace(Regex("\\s+"), " ")
        return d.take(26) + if (d.length > 26) "…" else ""
    }

    /** Second line: what it affects (lanes closed, queue length) or until when. */
    private fun detail(e: RoadEvent): String {
        val all = (e.impact + " " + e.desc + " " + e.title).replace(Regex("\\s+"), " ")
        Regex("回堵[約]?[0-9.]+ ?(公里|km|KM|公尺)").find(all)?.let { return it.value.replace("回堵", "回堵約 ").replace("約約", "約") }
        Regex("(封閉|佔用|占用|管制)[^，。,;；]{0,14}車道").find(all)?.let { return it.value }
        Regex("至[^，。,;；]{0,16}(時|日|止)").find(all)?.let { return "到" + it.value.removePrefix("至") }
        return e.impact.take(24)
    }
}
