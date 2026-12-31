package tw.aliang.testplayer

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.util.Log
import android.view.View

/**
 * A stand-in for 導航王's driving screen, laid out like 阿量's screenshot (1080x2340):
 * turn panel at the top, blue route up the middle, speed bubble bottom right, street name and arrival bar at the bottom.
 * It writes where each part is, so the test can check the floating window covers none of them.
 */
class FakeNavActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.setDecorFitsSystemWindows(false)
        setContentView(NavView(this))
    }
}

class NavView(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var logged = false

    fun rects(): Map<String, RectF> {
        val w = width.toFloat(); val h = height.toFloat()
        return mapOf(
            "turn" to RectF(0.02f * w, 0.04f * h, 0.98f * w, 0.20f * h),
            "route" to RectF(0.44f * w, 0f, 0.62f * w, 0.80f * h),
            "speed" to RectF(0.81f * w, 0.65f * h, 0.98f * w, 0.80f * h),
            "street" to RectF(0.10f * w, 0.805f * h, 0.90f * w, 0.86f * h),
            "eta" to RectF(0.02f * w, 0.865f * h, 0.98f * w, 0.945f * h),
        )
    }

    private var lastLog = 0L
    override fun onDraw(c: Canvas) {
        c.drawColor(Color.parseColor("#A9AAA8"))
        val r = rects()
        p.color = Color.parseColor("#3D6FF0"); c.drawRect(r["route"]!!, p)
        p.color = Color.parseColor("#E6202020")
        for (k in listOf("turn", "street", "eta")) c.drawRoundRect(r[k]!!, 30f, 30f, p)
        p.color = Color.BLACK; c.drawRoundRect(r["speed"]!!, 80f, 80f, p)
        p.color = Color.WHITE; p.textSize = 70f
        c.drawText("↱ 1.1 公里  中正東路", r["turn"]!!.left + 40, r["turn"]!!.top + 120, p)
        c.drawText("50 / 34", r["speed"]!!.left + 20, r["speed"]!!.centerY(), p)
        c.drawText("和平西路", r["street"]!!.centerX() - 140, r["street"]!!.centerY() + 25, p)
        // written every few seconds (the test log is cleared between steps)
        val now = android.os.SystemClock.elapsedRealtime()
        if (!logged || now - lastLog > 3000) {
            logged = true; lastLog = now; postInvalidateDelayed(3000)
            val loc = IntArray(2); getLocationOnScreen(loc)
            for ((k, v) in r) Log.i("FAKENAV", "rect $k ${(v.left + loc[0]).toInt()},${(v.top + loc[1]).toInt()},${(v.right + loc[0]).toInt()},${(v.bottom + loc[1]).toInt()}")
        }
    }
}
