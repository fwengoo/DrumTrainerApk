package com.drumtrainer

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.util.TypedValue
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

object Ui {
    val BG = Color.parseColor("#0A0B10")
    val PANEL = Color.parseColor("#171A24")
    val TEXT = Color.parseColor("#EDEAE4")
    val DIM = Color.parseColor("#8E93A3")
    val ORANGE = Color.parseColor("#FF8C1A")
    val GREEN = Color.parseColor("#4BE08A")
    val RED = Color.parseColor("#FF5A5F")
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

private fun Context.btnBg(filled: Boolean, focused: Boolean) = GradientDrawable().apply {
    cornerRadius = dp(10).toFloat()
    setColor(if (filled) Ui.ORANGE else Ui.PANEL)
    if (focused) setStroke(dp(3), Color.WHITE)
    else if (!filled) setStroke(dp(1), Color.parseColor("#2C3142"))
}

fun Context.label(s: String, sp: Float = 16f, color: Int = Ui.TEXT, bold: Boolean = false) = TextView(this).apply {
    text = s; setTextSize(TypedValue.COMPLEX_UNIT_SP, sp * uiScale()); setTextColor(color)
    typeface = if (bold) Typeface.create("sans-serif-condensed", Typeface.BOLD) else Typeface.create("sans-serif", Typeface.NORMAL)
}

fun Context.button(s: String, filled: Boolean = false, onClick: () -> Unit) = Button(this).apply {
    text = s; isAllCaps = false; setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f * uiScale())
    setTextColor(if (filled) Color.BLACK else Ui.TEXT)
    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    tag = filled
    background = btnBg(filled, false)
    setPadding(dp(18), dp(8), dp(18), dp(8))
    minHeight = dp(48); minimumHeight = dp(48)
    isFocusable = true
    setOnFocusChangeListener { v, f -> v.background = btnBg(v.tag as? Boolean ?: false, f) }
    setOnClickListener { onClick() }
}

fun Button.setSelectedLook(on: Boolean, ctx: Context) {
    tag = on
    setTextColor(if (on) Color.BLACK else Ui.TEXT)
    background = ctx.btnBg(on, isFocused)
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
