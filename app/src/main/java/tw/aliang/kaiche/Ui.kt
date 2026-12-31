package tw.aliang.kaiche

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*

/** Tiny helpers to build the screens in code (dark theme from the approved design). */
object C {
    val bg = Color.parseColor("#0E1116")
    val card = Color.parseColor("#171C24")
    val card2 = Color.parseColor("#232A35")
    val text = Color.WHITE
    val sub = Color.parseColor("#9AA4B2")
    val green = Color.parseColor("#5BD67E")
    val orange = Color.parseColor("#FFB020")
    val red = Color.parseColor("#E5484D")
    val blue = Color.parseColor("#4EA1FF")
    val yellow = Color.parseColor("#FFC861")
}

/**
 * Android 15 and later draw every app under the status bar and the button bar. This pads [root] by exactly
 * the space those bars (and a notch, and the keyboard) take, on every Android version, so nothing is hidden.
 */
fun fitBars(act: android.app.Activity, root: View) {
    val w = act.window
    if (android.os.Build.VERSION.SDK_INT >= 30) w.setDecorFitsSystemWindows(false)
    @Suppress("DEPRECATION") run { w.statusBarColor = C.bg; w.navigationBarColor = C.bg }
    if (android.os.Build.VERSION.SDK_INT >= 30) {
        w.insetsController?.setSystemBarsAppearance(0, android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
    }
    val base = intArrayOf(root.paddingLeft, root.paddingTop, root.paddingRight, root.paddingBottom)
    root.setOnApplyWindowInsetsListener { v, ins ->
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            val b = ins.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout() or android.view.WindowInsets.Type.ime())
            v.setPadding(base[0] + b.left, base[1] + b.top, base[2] + b.right, base[3] + b.bottom)
        } else {
            @Suppress("DEPRECATION")
            v.setPadding(base[0] + ins.systemWindowInsetLeft, base[1] + ins.systemWindowInsetTop, base[2] + ins.systemWindowInsetRight, base[3] + ins.systemWindowInsetBottom)
        }
        ins
    }
    if (root is ViewGroup) root.clipToPadding = true
    root.requestApplyInsets()
}

class Ui(val ctx: Context) {
    val d = ctx.resources.displayMetrics.density
    fun dp(v: Float) = (v * d).toInt()
    fun dp(v: Int) = (v * d).toInt()

    fun round(color: Int, r: Float = 16f, stroke: Int = 0, strokeColor: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = r * d; if (stroke > 0) setStroke(stroke, strokeColor)
    }

    fun v(pad: Int = 0, block: LinearLayout.() -> Unit = {}) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(pad), dp(pad), dp(pad), dp(pad)); block()
    }
    fun h(block: LinearLayout.() -> Unit = {}) = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; block()
    }
    fun card(block: LinearLayout.() -> Unit) = v(14) {
        background = round(C.card)
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }
        block()
    }
    fun t(s: String, size: Float = 15f, color: Int = C.text, bold: Boolean = false) = TextView(ctx).apply {
        text = s; textSize = size; setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD
    }
    fun btn(s: String, bgc: Int = C.card2, fg: Int = C.text, f: () -> Unit) = TextView(ctx).apply {
        text = s; textSize = 16f; setTextColor(fg); typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER; setPadding(dp(14), dp(12), dp(14), dp(12))
        background = round(bgc, 12f)
        isClickable = true; setOnClickListener { f() }
    }
    fun lp(w: Int = -1, h: Int = -2, weight: Float = 0f, top: Int = 0, end: Int = 0) =
        LinearLayout.LayoutParams(w, h, weight).apply { topMargin = dp(top); marginEnd = dp(end) }
    fun <T : View> T.at(p: ViewGroup.LayoutParams): T { layoutParams = p; return this }

    fun sw(label: String, on: Boolean, note: String? = null, f: (Boolean) -> Unit) = v {
        layoutParams = lp(top = 8)
        val s = Switch(ctx).apply {
            text = label; textSize = 16f; setTextColor(C.text); isChecked = on
            setOnCheckedChangeListener { _, b -> f(b) }
        }
        addView(s)
        if (note != null) addView(t(note, 13f, C.sub))
    }

    fun num(value: Int, f: (Int) -> Unit) = EditText(ctx).apply {
        setText(value.toString()); inputType = InputType.TYPE_CLASS_NUMBER; textSize = 17f
        setTextColor(C.text); gravity = Gravity.CENTER
        background = round(C.card2, 10f); setPadding(dp(8), dp(8), dp(8), dp(8))
        addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(e: android.text.Editable?) { e?.toString()?.toIntOrNull()?.let(f) }
            override fun beforeTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
            override fun onTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
        })
    }

    fun edit(value: String, hint: String, secret: Boolean = false, f: (String) -> Unit) = EditText(ctx).apply {
        setText(value); this.hint = hint; textSize = 15f; setTextColor(C.text); setHintTextColor(C.sub)
        inputType = InputType.TYPE_CLASS_TEXT or (if (secret) InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD else 0)
        isSingleLine = true
        background = round(C.card2, 10f); setPadding(dp(10), dp(10), dp(10), dp(10))
        layoutParams = lp(top = 6)
        addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(e: android.text.Editable?) { f(e?.toString() ?: "") }
            override fun beforeTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
            override fun onTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
        })
    }

    fun seek(label: String, value: Int, max: Int, suffix: String, f: (Int) -> Unit) = v {
        layoutParams = lp(top = 10)
        val tv = t("$label  $value$suffix", 15f)
        addView(tv)
        addView(SeekBar(ctx).apply {
            this.max = max; progress = value
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) { tv.text = "$label  $p$suffix"; f(p) }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        })
    }

    /** A row of choices; returns the row. */
    fun choice(options: List<String>, sel: Int, f: (Int) -> Unit): LinearLayout = h {
        layoutParams = lp(top = 6)
        val views = ArrayList<TextView>()
        fun paint(i: Int) = views.forEachIndexed { j, tv -> tv.background = round(if (i == j) C.green else C.card2, 10f); tv.setTextColor(if (i == j) Color.BLACK else C.text); tv.isSelected = i == j }
        options.forEachIndexed { i, o ->
            val b = t(o, 15f, C.text, true).apply {
                gravity = Gravity.CENTER; setPadding(dp(6), dp(10), dp(6), dp(10))
                layoutParams = lp(0, -2, 1f, end = 6)
                setOnClickListener { paint(i); f(i) }
            }
            views.add(b); addView(b)
        }
        paint(sel)
    }
}


/** A short message at the bottom of the screen; also written to the log, so the automatic test can see it. */
fun toast(ctx: android.content.Context, msg: String) {
    android.util.Log.i("KaicheUI", "toast $msg")
    android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_LONG).show()
}
