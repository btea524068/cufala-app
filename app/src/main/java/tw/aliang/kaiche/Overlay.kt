package tw.aliang.kaiche

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** Floating window on top of 導航王. Tap: bubble <-> card. Long press: open the app. Drag: move. */
class Overlay(private val ctx: Context) {
    private val wm = ctx.getSystemService(WindowManager::class.java)
    private val prefs = Prefs(ctx)
    private val d = ctx.resources.displayMetrics.density
    private var root: FrameLayout? = null
    private var lp: WindowManager.LayoutParams? = null
    private var expanded = prefs.bool("floatExpanded", true)
    private var flash = false

    private fun dp(v: Float) = (v * d * scale()).toInt()
    private fun scale() = when (prefs.floatSize) { 0 -> 0.8f; 2 -> 1.25f; else -> 1f }

    // views
    private lateinit var bubble: TextView
    private lateinit var card: LinearLayout
    private lateinit var speedTv: TextView
    private lateinit var unitTv: TextView
    private lateinit var camRow: LinearLayout
    private lateinit var limitTv: TextView
    private lateinit var camTv: TextView
    private lateinit var lineTv: TextView
    private lateinit var musicRow: LinearLayout
    private lateinit var musicPlay: TextView
    private lateinit var songTv: TextView
    private lateinit var levelRow: LinearLayout
    private lateinit var levelUp: TextView
    private lateinit var levelDown: TextView
    private lateinit var closeBtn: TextView
    private val texts = ArrayList<TextView>()
    private var lastPos = ""
    private var lastLog = 0L

    /** Writes where the window and its buttons are to the phone's log (the automatic test uses it to press them and check the size). */
    private fun logPos() {
        val r = root ?: return
        if (!::closeBtn.isInitialized) return
        val sb = StringBuilder()
        val w = IntArray(2); r.getLocationOnScreen(w)
        sb.append("box=${w[0]},${w[1]},${w[0] + r.width},${w[1] + r.height} ")
        for ((n, v) in listOf("close" to closeBtn, "up" to levelUp, "down" to levelDown, "play" to musicPlay)) if (v.isShown && v.width > 0) {
            val a = IntArray(2); v.getLocationOnScreen(a); sb.append("$n=${a[0] + v.width / 2},${a[1] + v.height / 2} ")
        }
        val wrapped = texts.count { it.isShown && it.layout != null && (it.lineCount > 1 || (it.layout.getEllipsisCount(0) > 0 && it !== lineTv && it !== songTv)) }
        if (::songTv.isInitialized && songTv.isShown) sb.append("song=${songTv.text.toString().replace(' ', '_')} ")
        if (::musicPlay.isInitialized && musicPlay.isShown) sb.append("playing=${if (musicPlay.text.toString() == "⏸") 1 else 0} ")
        if (lineTv.isShown) sb.append("news=1 ")
        sb.append("bubble=${if (bubble.isShown) 1 else 0} ")
        if (camRow.isShown) sb.append("cam=${camTv.text.toString().replace(' ', '_')} limit=${limitTv.text} ")
        if (DriveState.overspeed) sb.append("over=1 ")
        sb.append("border=$borderName ")
        sb.append("music=${if (musicRow.isShown) 1 else 0} alpha=${lp?.alpha?.let { Math.round(it * 100) } ?: 100} size=${prefs.floatSize} ")
        sb.append("wrapped=$wrapped")
        val t = sb.toString().trim()
        val nowMs = SystemClock.elapsedRealtime()
        if (t != lastPos || nowMs - lastLog > 2000) { lastPos = t; lastLog = nowMs; android.util.Log.i("KaicheUI", "overlay $t") }
    }

    fun show() {
        if (root != null) return
        val r = FrameLayout(ctx)
        build(r)
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT)
        p.gravity = Gravity.TOP or Gravity.START
        // first time: left edge, a little below the middle, where 導航王 shows only map (its turn panel is at the top,
        // its speed and the street name at the bottom, the route runs up the middle)
        val dm = ctx.resources.displayMetrics
        p.x = prefs.int("floatX2", (6 * d).toInt()).coerceIn(0, maxOf(0, dm.widthPixels - (60 * d).toInt()))
        p.y = prefs.int("floatY2", (dm.heightPixels * 0.50).toInt()).coerceIn(0, maxOf(0, dm.heightPixels - (120 * d).toInt()))
        p.alpha = 1f - prefs.floatAlpha / 100f
        try { wm.addView(r, p); root = r; lp = p } catch (e: Exception) { }
        r.viewTreeObserver.addOnGlobalLayoutListener { logPos() }
        refresh()
    }

    private var borderName = "none"
    fun hide() { root?.let { try { wm.removeView(it) } catch (e: Exception) { } }; root = null; lastPos = ""; android.util.Log.i("KaicheUI", "overlay hidden") }

    fun rebuild() { hide(); show() }

    private fun round(color: Int, radius: Float, stroke: Int = 0, strokeColor: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = radius; if (stroke > 0) setStroke(stroke, strokeColor)
    }

    /** Every text in this window stays on one line (cut with … if it ever had to), never wraps. */
    private fun tv(size: Float, color: Int, bold: Boolean = false) = TextView(ctx).apply {
        textSize = size * scale(); setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD
        isSingleLine = true; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        includeFontPadding = false
        texts.add(this)
    }

    // Colours close to 導航王's own panels: near-black, slightly see-through, rounded.
    private val panel = Color.parseColor("#E61B1B1B")
    private val key = Color.parseColor("#33FFFFFF")
    private val grey = Color.parseColor("#B8B8B8")

    private fun build(r: FrameLayout) {
        texts.clear()
        bubble = tv(20f, Color.WHITE, true).apply {
            isSingleLine = false; maxLines = 2
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(dp(60f), dp(60f))
        }
        texts.remove(bubble)
        card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10f), dp(6f), dp(8f), dp(8f))
            layoutParams = FrameLayout.LayoutParams(dp(150f), FrameLayout.LayoutParams.WRAP_CONTENT)
        }
        // 1. current speed first, big; the small ✕ ends the drive
        val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
        speedTv = tv(34f, Color.WHITE, true)
        unitTv = tv(13f, grey).apply { text = " km/h"; setPadding(0, 0, 0, dp(5f)) }
        head.addView(speedTv); head.addView(unitTv)
        head.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        closeBtn = tv(13f, Color.parseColor("#FFB4B4"), true)
        head.addView(closeBtn.apply {
            text = "✕"; gravity = Gravity.CENTER
            background = round(Color.parseColor("#3A2222"), 999f)
            layoutParams = LinearLayout.LayoutParams(dp(28f), dp(28f)).apply { bottomMargin = dp(6f) }
            contentDescription = "結束陪駕並關閉小視窗"
            setOnClickListener { DriveService.stop(ctx) }
        })
        // 2. speed camera: limit sign + distance (only when one is ahead)
        camRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(4f), 0, 0) }
        limitTv = tv(14f, Color.BLACK, true).apply {
            gravity = Gravity.CENTER
            background = round(Color.WHITE, 999f, dp(3f), Color.parseColor("#E5484D"))
            layoutParams = LinearLayout.LayoutParams(dp(32f), dp(32f)).apply { marginEnd = dp(8f) }
        }
        camTv = tv(15f, Color.WHITE, true).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        camRow.addView(limitTv); camRow.addView(camTv)
        // 3. road event or weather ahead, one line
        lineTv = tv(12f, Color.parseColor("#FFC861")).apply { setPadding(0, dp(4f), 0, 0) }
        // 4. which level (only where roads are stacked)
        levelRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(5f), 0, 0) }
        fun lb(t: String, c: tw.aliang.kaiche.core.LevelChoice) = tv(13f, Color.WHITE, true).apply {
            text = t; gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, dp(30f), 1f).apply { marginStart = dp(2f); marginEnd = dp(2f) }
            setOnClickListener {
                val now = if (DriveState.level == c) tw.aliang.kaiche.core.LevelChoice.AUTO else c
                DriveService.instance?.setLevel(now); refresh()
            }
        }
        levelUp = lb("高架上", tw.aliang.kaiche.core.LevelChoice.UPPER); levelDown = lb("平面", tw.aliang.kaiche.core.LevelChoice.LOWER)
        levelRow.addView(levelUp); levelRow.addView(levelDown)
        // 5. music
        musicRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(0, dp(6f), 0, 0) }
        fun mb(t: String, f: () -> Unit) = tv(15f, Color.WHITE, true).apply {
            text = t; gravity = Gravity.CENTER
            background = round(key, dp(8f).toFloat())
            layoutParams = LinearLayout.LayoutParams(0, dp(32f), 1f).apply { marginStart = dp(2f); marginEnd = dp(2f) }
            setOnClickListener { f(); root?.postDelayed({ DriveState.music = Music.info(ctx); refresh() }, 800) }
        }
        musicRow.addView(mb("⏮") { Music.prev(ctx) })
        musicPlay = mb("▶") { Music.toggle(ctx, fromFloat = true) }
        musicRow.addView(musicPlay)
        musicRow.addView(mb("⏭") { Music.next(ctx) })
        // song and singer, one line (cut with … when long)
        songTv = tv(12f, Color.parseColor("#C9D1D9")).apply {
            setPadding(0, dp(6f), 0, 0); maxLines = 1; isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        card.addView(head); card.addView(camRow); card.addView(lineTv); card.addView(levelRow); card.addView(songTv); card.addView(musicRow)
        r.addView(bubble); r.addView(card)
        drag(bubble); drag(card)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun drag(v: View) {
        val slop = ViewConfiguration.get(ctx).scaledTouchSlop
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var moved = false; var downAt = 0L
        val longPress = Runnable {
            if (!moved) ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            moved = true
        }
        v.setOnTouchListener { view, e ->
            val p = lp ?: return@setOnTouchListener false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = p.x; oy = p.y; moved = false; downAt = SystemClock.uptimeMillis(); view.postDelayed(longPress, 700) }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - sx; val dy = e.rawY - sy
                    if (moved || Math.abs(dx) > slop || Math.abs(dy) > slop) {
                        if (!moved) view.removeCallbacks(longPress)
                        moved = true; p.x = ox + dx.toInt(); p.y = oy + dy.toInt()
                        root?.let { try { wm.updateViewLayout(it, p) } catch (x: Exception) { } }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    view.removeCallbacks(longPress)
                    if (!moved && SystemClock.uptimeMillis() - downAt < 700) { expanded = !expanded; prefs.put("floatExpanded", expanded); refresh() }
                    else { prefs.put("floatX2", p.x); prefs.put("floatY2", p.y) }
                }
                MotionEvent.ACTION_CANCEL -> view.removeCallbacks(longPress)
            }
            true
        }
    }

    fun refresh() {
        if (root == null) return
        // a change of 透明度 in 設定 applies at once, like the other settings
        val wantAlpha = 1f - prefs.floatAlpha / 100f
        lp?.let { p -> if (Math.abs(p.alpha - wantAlpha) > 0.005f) { p.alpha = wantAlpha; root?.let { try { wm.updateViewLayout(it, p) } catch (e: Exception) { } } } }
        val s = DriveState
        val vis = if (s.appVisible) View.GONE else View.VISIBLE
        if (root?.visibility != vis) { root?.visibility = vis; android.util.Log.i("KaicheUI", "overlay shown=${vis == View.VISIBLE}") }
        val now = SystemClock.elapsedRealtime()
        val alert = if (s.alert != null && now < s.alertUntil) s.alert else null
        val over = s.overspeed
        flash = !flash
        val border = when {
            over -> if (flash) Color.parseColor("#E5484D") else Color.parseColor("#7A1F22")
            s.camDist != null -> Color.parseColor("#FFB020")
            alert != null -> Color.parseColor("#4EA1FF")
            else -> Color.TRANSPARENT
        }
        val showCard = expanded || alert != null || s.camDist != null || over || s.levelAsk
        bubble.visibility = if (showCard) View.GONE else View.VISIBLE
        card.visibility = if (showCard) View.VISIBLE else View.GONE
        bubble.text = "${s.speed}\nkm/h"
        bubble.background = round(panel, 999f, dp(3f), if (border == Color.TRANSPARENT) panel else border)
        borderName = when { over -> if (flash) "red" else "darkred"; s.camDist != null -> "orange"; alert != null -> "blue"; else -> "none" }
        card.background = round(if (over) Color.parseColor("#F05A1416") else panel, dp(14f).toFloat(), dp(if (over || s.camDist != null) 3f else 0f), border)
        speedTv.text = "${s.speed}"
        speedTv.setTextColor(if (over) Color.parseColor("#FF8A8A") else Color.WHITE)
        val showCam = over || s.camDist != null
        camRow.visibility = if (showCam) View.VISIBLE else View.GONE
        limitTv.text = if (s.limit > 0) "${s.limit}" else "—"
        camTv.text = when {
            over -> "超速"
            // the red limit circle beside it already says it is a camera: the distance alone fits on one line
            s.camDist != null -> if (s.camDist!! >= 1000) "%.1f 公里".format(s.camDist!! / 1000.0) else "${s.camDist} 公尺"
            else -> ""
        }
        // road and weather news show here only while it is being announced; the main screen keeps the full list
        val line = if (alert != null && s.alertKind != "camera" && s.alertKind != "over") alert else null
        lineTv.text = line ?: ""
        lineTv.visibility = if (line == null) View.GONE else View.VISIBLE
        val m = s.music
        musicRow.visibility = if (prefs.bool("floatMusic", true)) View.VISIBLE else View.GONE
        musicPlay.text = if (m?.playing ?: Music.isPlaying(ctx)) "⏸" else "▶"     // the music app's own word first
        val song = m?.let { listOf(it.title, it.artist).filter { x -> x.isNotBlank() }.joinToString("・") } ?: ""
        songTv.text = if (song.isEmpty()) "" else "♪ $song"
        songTv.visibility = if (song.isEmpty() || musicRow.visibility != View.VISIBLE) View.GONE else View.VISIBLE
        levelRow.visibility = if (s.levelAsk) View.VISIBLE else View.GONE
        for ((v, c) in listOf(levelUp to tw.aliang.kaiche.core.LevelChoice.UPPER, levelDown to tw.aliang.kaiche.core.LevelChoice.LOWER)) {
            val on = s.level == c
            v.background = round(if (on) Color.parseColor("#5BD67E") else key, dp(8f).toFloat())
            v.setTextColor(if (on) Color.BLACK else Color.WHITE)
        }
        root?.post { logPos() }
    }
}
