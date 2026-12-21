package com.drumtrainer

import android.annotation.SuppressLint
import android.app.UiModeManager
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

object Ui {
    val BG = Color.parseColor("#16072E")
    val BG2 = Color.parseColor("#3A1480")
    val PANEL = Color.parseColor("#2A1259")
    val TEXT = Color.WHITE
    val DIM = Color.parseColor("#CDBFF5")
    val INK = Color.parseColor("#1A0840")
    val ORANGE = Color.parseColor("#FFB020")
    val GREEN = Color.parseColor("#5DFFA8")
    val RED = Color.parseColor("#FF6B8B")
    val PINK = Color.parseColor("#FF3D9A")
    val CYAN = Color.parseColor("#25E8FF")
    val YELLOW = Color.parseColor("#FFE03D")
    val LIME = Color.parseColor("#8CFF4D")
    val PURPLE = Color.parseColor("#9B6BFF")
    val CONFETTI = intArrayOf(PINK, CYAN, YELLOW, LIME, PURPLE, ORANGE)

    fun gradeColor(g: String): Int = when (g) {
        "S" -> YELLOW; "A" -> LIME; "B" -> CYAN; "C" -> PURPLE; "D" -> ORANGE; else -> PINK
    }
}

/** A button colour scheme: face gradient, the darker 3D edge under it, and the text colour. */
class Look(val top: Int, val bottom: Int, val edge: Int, val text: Int, val glass: Boolean = false)

object Looks {
    val PRIMARY = Look(Color.parseColor("#FFE94D"), Color.parseColor("#FFA11F"), Color.parseColor("#C26A00"), Ui.INK)
    val GLASS = Look(Color.argb(70, 255, 255, 255), Color.argb(34, 255, 255, 255), Color.argb(90, 0, 0, 0), Color.WHITE, true)
    val EASY = Look(Color.parseColor("#9BFF5E"), Color.parseColor("#2FD87A"), Color.parseColor("#13804A"), Ui.INK)
    val KIDS = Look(Color.parseColor("#6FF3FF"), Color.parseColor("#2D9CFF"), Color.parseColor("#1566B8"), Ui.INK)
    val HARD = Look(Color.parseColor("#FF6F8E"), Color.parseColor("#FF2D6B"), Color.parseColor("#A3123F"), Color.WHITE)
}

/** 1.0 on a phone, up to 2.4 on big tablets and TVs: every dp() and text size below scales with it. */
fun Context.uiScale(): Float {
    val dm = resources.displayMetrics
    return (minOf(dm.widthPixels, dm.heightPixels) / dm.density / 360f).coerceIn(1f, 2.4f)
}
fun Context.dp(v: Int) = (v * resources.displayMetrics.density * uiScale()).toInt()
fun Context.isTv() = (getSystemService(Context.UI_MODE_SERVICE) as UiModeManager).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
/** Extra margin so nothing sits in a TV's overscan area. */
fun Context.safe() = if (isTv()) dp(24) else 0

fun Context.chunkyBg(look: Look, focused: Boolean, radiusDp: Int = 16): Drawable {
    val r = dp(radiusDp).toFloat()
    val edge = GradientDrawable().apply { cornerRadius = r; setColor(look.edge) }
    val face = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(look.top, look.bottom)).apply {
        cornerRadius = r
        if (focused) setStroke(dp(3), Color.WHITE)
        else if (look.glass) setStroke(dp(2), Color.argb(120, 255, 255, 255))
    }
    return LayerDrawable(arrayOf<Drawable>(edge, face)).apply { setLayerInset(1, 0, 0, 0, dp(5)) }
}

/** Soft dark-purple panel with a bright outline. */
fun Context.glassBg(radiusDp: Int = 22, stroke: Int = Ui.CYAN) = GradientDrawable().apply {
    cornerRadius = dp(radiusDp).toFloat()
    setColor(Color.argb(232, 24, 8, 60))
    setStroke(dp(2), stroke)
}

fun Context.label(s: String, sp: Float = 16f, color: Int = Ui.TEXT, bold: Boolean = false) = TextView(this).apply {
    text = s; setTextSize(TypedValue.COMPLEX_UNIT_SP, sp * uiScale()); setTextColor(color)
    typeface = Typeface.create(if (bold) "sans-serif-black" else "sans-serif-medium", Typeface.NORMAL)
    if (bold) setShadowLayer(dp(3).toFloat(), 0f, dp(2).toFloat(), Color.argb(150, 0, 0, 0))
}

/** Squishes a view while it is pressed and springs back, like a game button. */
@SuppressLint("ClickableViewAccessibility")
fun View.bounce() {
    setOnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(70).setInterpolator(null).start()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                v.animate().scaleX(1f).scaleY(1f).setDuration(240).setInterpolator(OvershootInterpolator(3f)).start()
        }
        false
    }
}

/** Pops a view in with an overshoot: used for judgements, combos and the results card. */
fun View.pop(from: Float = 1.5f) {
    animate().cancel()
    scaleX = from; scaleY = from; alpha = 0.2f
    animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(240).setInterpolator(OvershootInterpolator(2.2f)).start()
}

fun Button.applyLook(look: Look) {
    tag = look
    stateListAnimator = null
    setTextColor(look.text)
    background = context.chunkyBg(look, isFocused)
}

fun Context.button(s: String, filled: Boolean = false, onClick: () -> Unit) = Button(this).apply {
    text = s; isAllCaps = false; setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f * uiScale())
    typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
    applyLook(if (filled) Looks.PRIMARY else Looks.GLASS)
    setPadding(dp(20), dp(8), dp(20), dp(13))
    minHeight = dp(54); minimumHeight = dp(54)
    isFocusable = true
    setOnFocusChangeListener { v, f -> (v.tag as? Look)?.let { v.background = v.context.chunkyBg(it, f) } }
    bounce()
    setOnClickListener { onClick() }
}

fun Button.setSelectedLook(on: Boolean, ctx: Context) {
    applyLook(if (on) Looks.PRIMARY else Looks.GLASS)
}

fun Context.chip(s: String, bg: Int, fg: Int = Ui.INK) = TextView(this).apply {
    text = s; setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f * uiScale()); setTextColor(fg)
    typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
    setPadding(dp(11), dp(3), dp(11), dp(3))
    background = GradientDrawable().apply { cornerRadius = dp(20).toFloat(); setColor(bg) }
}

/** Kit connection badge: green when a kit is plugged in, pink when not. */
fun TextView.showKit(connected: Boolean, status: String) {
    text = if (connected) "\u25CF  $status" else "\u25CF  Plug in your kit"
    setTextColor(if (connected) Ui.INK else Color.WHITE)
    (background as? GradientDrawable)?.setColor(if (connected) Ui.LIME else Ui.PINK)
}

/** Game-logo style title: every letter a different bright colour, tilted. */
fun Context.logo(s: String, sp: Float): TextView {
    val cols = intArrayOf(Ui.PINK, Ui.YELLOW, Ui.CYAN, Ui.LIME)
    val span = SpannableString(s)
    var k = 0
    for (i in s.indices) {
        if (s[i] != ' ') { span.setSpan(ForegroundColorSpan(cols[k % cols.size]), i, i + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); k++ }
    }
    return TextView(this).apply {
        text = span
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp * uiScale())
        typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
        letterSpacing = 0.05f
        setShadowLayer(dp(4).toFloat(), 0f, dp(3).toFloat(), Color.argb(210, 0, 0, 0))
        rotation = -2f
    }
}

fun themedSwitch(ctx: Context, text: String, checked: Boolean, onChange: (Boolean) -> Unit): android.widget.Switch =
    android.widget.Switch(ctx).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f * ctx.uiScale())
        setTextColor(Ui.TEXT)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        isChecked = checked
        val st = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        thumbTintList = ColorStateList(st, intArrayOf(Ui.YELLOW, Color.WHITE))
        trackTintList = ColorStateList(st, intArrayOf(Ui.PINK, Color.argb(120, 255, 255, 255)))
        setOnCheckedChangeListener { _, c -> onChange(c) }
    }

fun lp(w: Int, h: Int, weight: Float = 0f) = LinearLayout.LayoutParams(w, h, weight)
const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

interface Screen {
    val root: View
    fun onBack()
    fun onPause() {}
    fun onResume() {}
    fun destroy() {}
}
