package com.drumtrainer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.View
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/** Dark charcoal backdrop with a soft centre glow. Use as a view background. */
class PartyDrawable : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onBoundsChange(b: Rect) {
        paint.shader = RadialGradient(b.exactCenterX(), b.height() * 0.4f, max(1f, max(b.width(), b.height()) * 0.75f),
            Ui.BG2, Ui.BG, Shader.TileMode.CLAMP)
    }
    override fun draw(c: Canvas) { c.drawRect(bounds, paint) }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Suppress("OVERRIDE_DEPRECATION") override fun getOpacity(): Int = PixelFormat.OPAQUE
}

/** Vinyl-style record used as song art. */
class DiscView(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f; val r = minOf(width, height) / 2f * 0.96f
        p.style = Paint.Style.FILL
        p.shader = RadialGradient(cx, cy, r * 1.35f, Color.argb(70, 200, 229, 42), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r * 1.35f, p); p.shader = null
        p.color = Color.parseColor("#17181B"); c.drawCircle(cx, cy, r, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = r * 0.012f; p.color = Ui.LINE
        for (k in intArrayOf(100, 82, 64, 46)) c.drawCircle(cx, cy, r * k / 100f, p)
        p.style = Paint.Style.FILL; p.color = Ui.ACC; c.drawCircle(cx, cy, r * 0.2f, p)
        p.color = Ui.BG; c.drawCircle(cx, cy, r * 0.045f, p)
    }
}

/** A one-shot shower of confetti. Add it over everything; it ignores touches and stops itself. */
class ConfettiView(ctx: Context, strong: Boolean) : View(ctx) {
    private class P(val x: Float, val delay: Float, val speed: Float, val size: Float, val color: Int,
                    val spin: Float, val sway: Float, val phase: Float)
    private val ps = java.util.Random().let { r ->
        Array(if (strong) 130 else 60) {
            P(r.nextFloat(), r.nextFloat() * 0.9f, 0.30f + r.nextFloat() * 0.45f, 0.6f + r.nextFloat() * 0.9f,
                Ui.CONFETTI[r.nextInt(Ui.CONFETTI.size)], (r.nextFloat() - 0.5f) * 720f, 0.02f + r.nextFloat() * 0.05f, r.nextFloat() * 6.28f)
        }
    }
    private val start = SystemClock.uptimeMillis()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(c: Canvas) {
        val t = (SystemClock.uptimeMillis() - start) / 1000f
        val w = width.toFloat()
        val h = height.toFloat()
        val m = minOf(w, h)
        var alive = false
        for (p in ps) {
            val tt = t - p.delay
            if (tt < 0f) { alive = true; continue }
            val y = -0.05f * h + tt * p.speed * h
            if (y > h * 1.05f) continue
            alive = true
            val x = w * p.x + sin(tt * 3f + p.phase) * m * p.sway * 3f
            paint.color = p.color
            c.save(); c.translate(x, y); c.rotate(tt * p.spin)
            val z = m * 0.013f * p.size
            c.drawRect(-z, -z * 0.55f, z, z * 0.55f, paint)
            c.restore()
        }
        if (alive && t < 7f) postInvalidateOnAnimation()
    }
}

/** Thin song-progress line in the accent colour. */
class Strip(ctx: Context) : View(ctx) {
    var value = 0f
        set(v) { field = v.coerceIn(0f, 1f); invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val y = h / 2f; val t = max(2f, h * 0.35f)
        p.color = Color.argb(60, 255, 255, 255); c.drawRect(0f, y - t / 2, w, y + t / 2, p)
        p.color = Ui.ACC; c.drawRect(0f, y - t / 2, w * value, y + t / 2, p)
    }
}


/** Corner kit map (Alesis Nitro Pro layout, drummer's view): every pad in its lane colour, lighting up when its note arrives. */
class KitMiniMap(ctx: Context) : View(ctx) {
    private val pos = arrayOf(
        floatArrayOf(0.50f, 0.84f, 0.115f), floatArrayOf(0.33f, 0.64f, 0.105f), floatArrayOf(0.14f, 0.50f, 0.105f),
        floatArrayOf(0.37f, 0.35f, 0.085f), floatArrayOf(0.52f, 0.31f, 0.085f), floatArrayOf(0.67f, 0.35f, 0.085f),
        floatArrayOf(0.22f, 0.21f, 0.105f), floatArrayOf(0.81f, 0.27f, 0.105f)
    )
    private val tag = arrayOf("KICK", "SNARE", "HAT", "T1", "T2", "T3", "CRASH", "RIDE")
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; isFakeBoldText = true }
    private var lit = 0
    private val hitAt = LongArray(8)

    fun setLit(mask: Int) { if (mask != lit) { lit = mask; invalidate() } }
    fun hit(lane: Int) { if (lane in 0..7) { hitAt[lane] = System.nanoTime(); postInvalidateOnAnimation() } }
    private fun rgb(l: Int) = Color.rgb((Lane.RGB[l][0] * 255).toInt(), (Lane.RGB[l][1] * 255).toInt(), (Lane.RGB[l][2] * 255).toInt())

    override fun onDraw(c: Canvas) {
        val s = minOf(width, height).toFloat()
        val ox = (width - s) / 2f; val oy = (height - s) / 2f
        val now = System.nanoTime()
        text.textSize = s * 0.062f
        var again = false
        for (l in intArrayOf(0, 5, 3, 4, 1, 2, 6, 7)) {
            val x = ox + pos[l][0] * s; val y = oy + pos[l][1] * s; val r = pos[l][2] * s
            val col = rgb(l)
            val on = (lit shr l) and 1 == 1
            if (on) {
                fill.color = col; fill.alpha = 70; c.drawCircle(x, y, r * 1.55f, fill)
            }
            fill.color = col; fill.alpha = if (on) 255 else 85
            c.drawCircle(x, y, r, fill)
            val age = (now - hitAt[l]) / 1e6f
            if (age < 220f) { fill.color = Color.WHITE; fill.alpha = (210 * (1f - age / 220f)).toInt(); c.drawCircle(x, y, r, fill); again = true }
            line.color = if (on) Color.WHITE else col; line.alpha = if (on) 255 else 190
            line.strokeWidth = s * (if (on) 0.016f else 0.009f)
            c.drawCircle(x, y, r, line)
            text.color = if (on) Ui.INK else Color.WHITE
            c.drawText(tag[l], x, y + text.textSize / 3f, text)
        }
        if (again) postInvalidateOnAnimation()
    }
}
