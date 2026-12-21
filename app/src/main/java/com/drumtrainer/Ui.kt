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
    val BG = Color.parseColor("#121316")
    val BG2 = Color.parseColor("#2B2E35")
    val PANEL = Color.parseColor("#202328")
    val PANEL2 = Color.parseColor("#2A2D33")
    val LINE = Color.parseColor("#3B3F47")
    val TEXT = Color.parseColor("#E9ECEF")
    val DIM = Color.parseColor("#8D929C")
    val ACC = Color.parseColor("#C8E52A")
    val INK = Color.parseColor("#14160A")
    val ORANGE = Color.parseColor("#FFB02E")
    val GREEN = ACC
    val RED = Color.parseColor("#FF4D5E")
    val PINK = ACC
    val CYAN = Color.parseColor("#4FD8FF")
    val YELLOW = ACC
    val LIME = ACC
    val PURPLE = Color.parseColor("#9B8BFF")
    val CONFETTI = intArrayOf(ACC, CYAN, Color.WHITE, ORANGE)

    fun gradeColor(g: String): Int = when (g) {
        "S" -> ACC; "A" -> ACC; "B" -> CYAN; "C" -> PURPLE; "D" -> ORANGE; else -> RED
    }
}

/** Flat panel with two angled corners (top-left and bottom-right), the look of the whole app. */
class CutDrawable(var fill: Int, var stroke: Int = 0, var strokeW: Float = 0f, var cut: Float = 12f) : android.graphics.drawable.Drawable() {
    private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val path = android.graphics.Path()
    override fun onBoundsChange(b: android.graphics.Rect) {
        val h = strokeW / 2f
        val l = b.left + h; val t = b.top + h; val r = b.right - h; val bt = b.bottom - h
        val c = minOf(cut, (r - l) / 3f, (bt - t) / 3f)
        path.reset()
        path.moveTo(l + c, t); path.lineTo(r, t); path.lineTo(r, bt - c); path.lineTo(r - c, bt); path.lineTo(l, bt); path.lineTo(l, t + c); path.close()
    }
    override fun draw(c: android.graphics.Canvas) {
        p.style = android.graphics.Paint.Style.FILL; p.color = fill; c.drawPath(path, p)
        if (strokeW > 0f && stroke != 0) { p.style = android.graphics.Paint.Style.STROKE; p.strokeWidth = strokeW; p.color = stroke; c.drawPath(path, p) }
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: android.graphics.ColorFilter?) {}
    @Suppress("OVERRIDE_DEPRECATION") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}

fun Context.cutBg(fill: Int, stroke: Int = 0, strokeDp: Float = 0f, cutDp: Int = 12) =
    CutDrawable(fill, stroke, strokeDp * resources.displayMetrics.density * uiScale(), dp(cutDp).toFloat())

/** A button colour scheme: face gradient, the darker 3D edge under it, and the text colour. */
class Look(val top: Int, val bottom: Int, val edge: Int, val text: Int, val glass: Boolean = false)

object Looks {
    val PRIMARY = Look(Ui.ACC, Ui.ACC, Ui.ACC, Ui.INK)
    val GLASS = Look(Ui.PANEL2, Ui.PANEL2, Ui.PANEL2, Ui.TEXT, true)
    val KIDS = Look(Ui.CYAN, Ui.CYAN, Ui.CYAN, Ui.INK)
    val EASY = Look(Ui.ACC, Ui.ACC, Ui.ACC, Ui.INK)
    val MEDIUM = Look(Ui.ORANGE, Ui.ORANGE, Ui.ORANGE, Ui.INK)
    val HARD = Look(Ui.RED, Ui.RED, Ui.RED, Color.WHITE)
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

fun Context.chunkyBg(look: Look, focused: Boolean, radiusDp: Int = 16): Drawable =
    cutBg(look.top, if (focused) Color.WHITE else if (look.glass) Ui.LINE else 0, if (focused) 2.5f else 1f, 10)

/** Dark panel with a thin outline and angled corners. */
fun Context.glassBg(radiusDp: Int = 22, stroke: Int = Ui.LINE): Drawable = cutBg(Color.argb(240, 28, 30, 35), Ui.LINE, 1f, 14)

fun Context.label(s: String, sp: Float = 16f, color: Int = Ui.TEXT, bold: Boolean = false) = TextView(this).apply {
    text = s; setTextSize(TypedValue.COMPLEX_UNIT_SP, sp * uiScale()); setTextColor(color)
    if (bold) { typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD); isAllCaps = true; letterSpacing = 0.03f }
    else typeface = Typeface.create("sans-serif", Typeface.NORMAL)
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
    text = s; setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f * uiScale())
    typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD); isAllCaps = true; letterSpacing = 0.06f
    applyLook(if (filled) Looks.PRIMARY else Looks.GLASS)
    setPadding(dp(22), dp(6), dp(22), dp(6))
    minHeight = dp(50); minimumHeight = dp(50)
    isFocusable = true
    setOnFocusChangeListener { v, f -> (v.tag as? Look)?.let { v.background = v.context.chunkyBg(it, f) } }
    bounce()
    setOnClickListener { onClick() }
}

fun Button.setSelectedLook(on: Boolean, ctx: Context) {
    applyLook(if (on) Looks.PRIMARY else Looks.GLASS)
}

fun Context.chip(s: String, bg: Int, fg: Int = Ui.INK) = TextView(this).apply {
    text = s; setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f * uiScale()); setTextColor(bg)
    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); isAllCaps = true; letterSpacing = 0.1f
    setPadding(dp(10), dp(3), dp(10), dp(3))
    background = cutBg(Ui.PANEL2, bg, 1f, 6)
}

/** Kit connection badge: green when a kit is plugged in, pink when not. */
fun TextView.showKit(connected: Boolean, status: String) {
    text = if (connected) "\u25CF  ${status.ifBlank { "Connected" }}" else "\u25CF  Plug in your kit"
    setTextColor(if (connected) Ui.ACC else Ui.RED)
    background = context.cutBg(Ui.PANEL2, if (connected) Ui.ACC else Ui.RED, 1f, 6)
}

/** Game-logo style title: every letter a different bright colour, tilted. */
fun Context.logo(s: String, sp: Float): TextView {
    val span = SpannableString(s)
    val sp1 = s.indexOf(' ')
    if (sp1 > 0) span.setSpan(ForegroundColorSpan(Ui.ACC), sp1, s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    return TextView(this).apply {
        text = span; setTextColor(Ui.TEXT)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp * uiScale())
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        letterSpacing = 0.12f
    }
}

fun themedSwitch(ctx: Context, text: String, checked: Boolean, onChange: (Boolean) -> Unit): android.widget.Switch =
    android.widget.Switch(ctx).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f * ctx.uiScale())
        setTextColor(Ui.TEXT)
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        isChecked = checked
        val st = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        thumbTintList = ColorStateList(st, intArrayOf(Ui.ACC, Color.WHITE))
        trackTintList = ColorStateList(st, intArrayOf(Color.argb(150, 200, 229, 42), Color.argb(90, 255, 255, 255)))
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
