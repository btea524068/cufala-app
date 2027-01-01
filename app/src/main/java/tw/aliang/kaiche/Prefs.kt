package tw.aliang.kaiche

import android.content.Context
import android.content.SharedPreferences
import tw.aliang.kaiche.core.AlertSettings
import tw.aliang.kaiche.core.EventKind
import tw.aliang.kaiche.core.RoadType
import tw.aliang.kaiche.core.Keys

class Prefs(ctx: Context) {
    val sp: SharedPreferences = ctx.getSharedPreferences("kaiche", Context.MODE_PRIVATE)

    fun int(k: String, d: Int) = sp.getInt(k, d)
    fun bool(k: String, d: Boolean) = sp.getBoolean(k, d)
    fun str(k: String, d: String = "") = sp.getString(k, d) ?: d
    fun put(k: String, v: Any?) {
        val e = sp.edit()
        when (v) { is Int -> e.putInt(k, v); is Boolean -> e.putBoolean(k, v); is Long -> e.putLong(k, v); null -> e.remove(k); else -> e.putString(k, v.toString()) }
        e.commit()      // written at once, so a setting survives the app being swiped away right after
        if (v is Boolean) android.util.Log.i("Kaiche", "setting $k=$v")
    }

    fun first(t: RoadType) = int("first_$t", when (t) { RoadType.FREEWAY -> 1000; RoadType.EXPRESSWAY -> 800; RoadType.GENERAL -> 500 })
    fun second(t: RoadType) = int("second_$t", when (t) { RoadType.FREEWAY -> 300; RoadType.EXPRESSWAY -> 300; RoadType.GENERAL -> 150 })
    val overKmh get() = int("over", 5)
    val sameDir get() = bool("sameDir", true)
    val slowMute get() = bool("slowMute", true)
    val voice get() = bool("voice", true)
    val beep get() = bool("beep", true)
    val vibrate get() = bool("vibrate", true)
    val floatOn get() = bool("float", true)
    val voiceVol get() = int("voiceVol", 80)
    val duck get() = bool("duck", true)
    val floatSize get() = int("floatSize", 1)
    val floatAlpha get() = int("floatAlpha", 10)

    val aheadKm get() = int("aheadKm", 10)
    val roadFreeway get() = bool("road_freeway", true)
    val roadHighway get() = bool("road_highway", true)
    val roadExpress get() = bool("road_express", true)
    val jamKmh get() = int("jamKmh", 40)
    val refreshMin get() = int("refreshMin", 5).coerceIn(2, 60)
    fun ev(k: EventKind) = bool("ev_$k", true)
    fun kinds(): Set<EventKind> = EventKind.values().filter { it != EventKind.OTHER && ev(it) }.toSet()
    val wRain get() = bool("w_rain", true)
    val wFog get() = bool("w_fog", true)
    val wHeavy get() = bool("w_heavy", true)
    val wWindCold get() = bool("w_windcold", true)

    var home: String
        get() = str("home", "桃園市|大園區")
        set(v) = put("home", v)
    /** Places as "縣市|地名" separated by ";". */
    var dests: List<String>
        get() = str("dests", "彰化縣|彰化市;雲林縣|土庫鎮;雲林縣|斗六工業區;臺南市|臺南市").split(";").filter { it.contains("|") }
        set(v) = put("dests", v.joinToString(";"))
    var destSel: Int
        get() = int("destSel", -1)
        set(v) = put("destSel", v)
    fun dest(): String? = dests.getOrNull(destSel)

    /** Swiping the app away from the recent apps list ends the drive and closes the floating window. */
    val swipeStops get() = bool("swipeStops", true)
    /** Music app to open when 播放 is pressed and nothing is playing ("" = the last one Android remembers). */
    var musicApp: String
        get() = str("musicApp", "")
        set(v) = put("musicApp", v)

    val autoBt get() = bool("autoBt", true)
    val btStop get() = bool("btStop", true)
    var btDevices: Set<String>
        get() = sp.getStringSet("btDevices", emptySet()) ?: emptySet()
        set(v) { sp.edit().putStringSet("btDevices", v).apply() }

    // keys: "own" uses what the user typed; "builtin" uses the shared key baked into the build
    fun tdxPair(): Pair<String, String>? {
        val own = str("tdxMode", if (BuildConfig.TDX_ID.isEmpty()) "own" else "builtin") == "own"
        val id = if (own) clean(str("tdxId")) else BuildConfig.TDX_ID
        val sec = if (own) clean(str("tdxSecret")) else BuildConfig.TDX_SECRET
        return if (id.isNotEmpty() && sec.isNotEmpty()) id to sec else null
    }
    fun cwaKey(): String? {
        val own = str("cwaMode", if (BuildConfig.CWA_KEY.isEmpty()) "own" else "builtin") == "own"
        val k = if (own) clean(str("cwaKey")) else BuildConfig.CWA_KEY
        return k.ifEmpty { null }
    }

    /** Pasted keys often carry spaces, line breaks or invisible characters; none belong in a key. */
    fun clean(k: String) = Keys.clean(k)

    fun alertSettings() = AlertSettings(
        firstM = RoadType.values().associateWith { first(it) },
        secondM = RoadType.values().associateWith { second(it) },
        overKmh = overKmh, sameDirectionOnly = sameDir,
        minSpeedKmh = if (slowMute) 20 else 0, aheadKm = aheadKm, jamKmh = jamKmh
    )
}
