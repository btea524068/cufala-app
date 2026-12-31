package tw.aliang.kaiche

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Point
import android.graphics.Typeface
import android.view.Gravity
import android.view.MotionEvent
import android.widget.FrameLayout
import android.widget.TextView
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.util.GeoPoint
import org.osmdroid.util.MapTileIndex
import org.osmdroid.views.MapView
import org.osmdroid.views.Projection
import org.osmdroid.views.overlay.Overlay
import java.io.File

/** 內政部國土測繪中心「臺灣通用電子地圖」 (Chinese labels, free open data). */
object NlscEmap : OnlineTileSourceBase("NLSC_EMAP", 6, 19, 256, "", arrayOf("https://wmts.nlsc.gov.tw/wmts/EMAP/default/GoogleMapsCompatible/"),
    "© 內政部國土測繪中心") {
    override fun getTileURLString(index: Long): String =
        baseUrl + MapTileIndex.getZoom(index) + "/" + MapTileIndex.getY(index) + "/" + MapTileIndex.getX(index)
}

/** A map that follows the car. It ignores finger drags so the page still scrolls; zoom with ＋ and －. */
@SuppressLint("ViewConstructor")
class GlanceMap(ctx: Context) : MapView(ctx) {
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent?): Boolean = false
    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean = false
}

/** Draws the car (arrow), speed cameras (red circle with the limit) and road events ahead (coloured dots). */
class DriveLayer : Overlay() {
    private var lastLog = ""
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pt = Point()
    override fun draw(c: Canvas, mapView: MapView, shadow: Boolean) { if (!shadow) draw(c, mapView.projection) }

    override fun draw(c: Canvas, pj: Projection) {
        val dens = 3f
        var drawn = 0
        for (cam in DriveState.cams) {
            drawn++
            pj.toPixels(GeoPoint(cam.lat, cam.lon), pt)
            p.style = Paint.Style.FILL; p.color = Color.WHITE
            c.drawCircle(pt.x.toFloat(), pt.y.toFloat(), 11 * dens, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = 3 * dens; p.color = Color.parseColor("#E5484D")
            c.drawCircle(pt.x.toFloat(), pt.y.toFloat(), 11 * dens, p)
            p.style = Paint.Style.FILL; p.color = Color.BLACK; p.textSize = 9 * dens; p.typeface = Typeface.DEFAULT_BOLD; p.textAlign = Paint.Align.CENTER
            c.drawText(if (cam.limit > 0) "${cam.limit}" else "測", pt.x.toFloat(), pt.y + 3.2f * dens, p)
        }
        val lat = DriveState.lat ?: return; val lon = DriveState.lon ?: return
        pj.toPixels(GeoPoint(lat, lon), pt)
        val t = "map cams=$drawn zoom=${pj.zoomLevel.toInt()} car=${if (DriveState.heading == null) "dot" else "arrow"}"
        if (t != lastLog) { lastLog = t; android.util.Log.i("KaicheUI", t) }
        val x = pt.x.toFloat(); val y = pt.y.toFloat()
        p.style = Paint.Style.FILL
        p.color = Color.parseColor("#554EA1FF"); c.drawCircle(x, y, 20 * dens, p)
        val h = DriveState.heading
        if (h == null) {
            p.color = Color.WHITE; c.drawCircle(x, y, 9 * dens, p)
            p.color = Color.parseColor("#4EA1FF"); c.drawCircle(x, y, 7 * dens, p)
        } else {
            c.save(); c.rotate(h.toFloat() - pj.orientation, x, y)
            val path = Path().apply { moveTo(x, y - 13 * dens); lineTo(x + 9 * dens, y + 10 * dens); lineTo(x, y + 5 * dens); lineTo(x - 9 * dens, y + 10 * dens); close() }
            p.color = Color.parseColor("#4EA1FF"); c.drawPath(path, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = 2 * dens; p.color = Color.WHITE; c.drawPath(path, p)
            c.restore()
        }
    }
}

object MapSetup {
    fun init(ctx: Context) {
        val cf = Configuration.getInstance()
        cf.userAgentValue = "KaicheApp/1.1 (" + ctx.packageName + ")"
        cf.osmdroidBasePath = File(ctx.cacheDir, "map")
        cf.osmdroidTileCache = File(ctx.cacheDir, "map/tiles")
        cf.tileFileSystemCacheMaxBytes = 80L * 1024 * 1024
    }

    /** The map card's content: map + zoom buttons + credit line. */
    fun build(ctx: Context, ui: Ui): Pair<FrameLayout, GlanceMap> {
        init(ctx)
        val map = GlanceMap(ctx).apply {
            setTileSource(NlscEmap)
            setMultiTouchControls(false)
            zoomController.setVisibility(org.osmdroid.views.CustomZoomButtonsController.Visibility.NEVER)
            controller.setZoom(15.0)
            controller.setCenter(GeoPoint(25.0577, 121.2017))   // 大園, until there is a position
            overlays.add(DriveLayer())
            isTilesScaledToDpi = true
        }
        val box = FrameLayout(ctx).apply {
            layoutParams = android.widget.LinearLayout.LayoutParams(-1, ui.dp(230)).apply { topMargin = ui.dp(8) }
            clipToOutline = true
            background = ui.round(C.card2, 12f)
            outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        }
        box.addView(map, FrameLayout.LayoutParams(-1, -1))
        fun zb(t: String, f: () -> Unit) = TextView(ctx).apply {
            text = t; textSize = 22f; setTextColor(Color.BLACK); typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            background = ui.round(Color.WHITE, 10f)
            setOnClickListener { f() }
        }
        box.addView(zb("＋") { map.controller.zoomIn() }.apply { contentDescription = "放大地圖" },
            FrameLayout.LayoutParams(ui.dp(44), ui.dp(44), Gravity.END or Gravity.TOP).apply { setMargins(0, ui.dp(8), ui.dp(8), 0) })
        box.addView(zb("－") { map.controller.zoomOut() }.apply { contentDescription = "縮小地圖" },
            FrameLayout.LayoutParams(ui.dp(44), ui.dp(44), Gravity.END or Gravity.TOP).apply { setMargins(0, ui.dp(58), ui.dp(8), 0) })
        box.addView(TextView(ctx).apply {
            text = "地圖：內政部國土測繪中心"; textSize = 10f; setTextColor(Color.parseColor("#333333"))
            setBackgroundColor(Color.parseColor("#B3FFFFFF")); setPadding(ui.dp(4), ui.dp(1), ui.dp(4), ui.dp(1))
        }, FrameLayout.LayoutParams(-2, -2, Gravity.START or Gravity.BOTTOM))
        return box to map
    }
}
