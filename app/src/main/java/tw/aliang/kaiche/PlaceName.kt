package tw.aliang.kaiche

import android.content.Context
import android.location.Geocoder
import android.os.Build
import tw.aliang.kaiche.core.Zh
import java.util.Locale

/** The place line under the speed: county, town, and the road name when not on a 國道 / 省道 / 快速道路. Always in traditional Chinese. */
object PlaceName {
    private val hant by lazy {
        if (Build.VERSION.SDK_INT >= 29) try { android.icu.text.Transliterator.getInstance("Hans-Hant") } catch (e: Exception) { null } else null
    }

    fun traditional(s: String): String {
        val t = try { hant?.transliterate(s) ?: s } catch (e: Exception) { s }
        return Zh.toTraditional(t)
    }

    /** Empty when the phone could not look the place up. */
    fun lookup(ctx: Context, lat: Double, lon: Double, onMainRoad: Boolean): String = try {
        @Suppress("DEPRECATION")
        val a = Geocoder(ctx, Locale.TAIWAN).getFromLocation(lat, lon, 1)?.firstOrNull()
        // on a 國道 / 省道 / 快速道路 the nearest address is often a lane beside it, which would mislead: county and town only
        if (a == null) "" else traditional(listOfNotNull(a.adminArea, a.subAdminArea ?: a.locality, a.thoroughfare.takeIf { !onMainRoad })
            .map { traditional(it) }.distinct().joinToString(""))
    } catch (e: Exception) { "" }
}
