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


/** Small line icon of the kit piece for a lane (legend). */
class KitIcon(ctx: Context, private val lane: Int, private val col: Int) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        p.style = Paint.Style.STROKE; p.color = col; p.strokeWidth = w * 0.09f; p.strokeCap = Paint.Cap.ROUND
        fun drum(top: Float, bottom: Float, wide: Float) {
            val cx = w / 2; val ry = h * 0.09f
            r.set(cx - wide, top - ry, cx + wide, top + ry); c.drawOval(r, p)
            c.drawLine(cx - wide, top, cx - wide, bottom, p); c.drawLine(cx + wide, top, cx + wide, bottom, p)
            c.drawArc(RectF(cx - wide, bottom - ry, cx + wide, bottom + ry), 0f, 180f, false, p)
        }
        fun cymbal(y: Float, wide: Float, stand: Boolean) {
            val cx = w / 2
            c.drawLine(cx - wide, y + h * 0.05f, cx + wide, y - h * 0.05f, p)
            if (stand) c.drawLine(cx, y, cx, h * 0.92f, p)
        }
        when (lane) {
            Lane.KICK -> {
                c.drawCircle(w * 0.5f, h * 0.5f, w * 0.38f, p)
                p.style = Paint.Style.FILL; c.drawCircle(w * 0.5f, h * 0.5f, w * 0.1f, p)
            }
            1 -> drum(h * 0.38f, h * 0.68f, w * 0.40f)               // snare: shallow drum
            3, 4, 5 -> drum(h * 0.22f, h * 0.76f, w * 0.30f)         // toms: deeper drum
            2 -> { cymbal(h * 0.30f, w * 0.38f, true); cymbal(h * 0.42f, w * 0.38f, false) }   // hi-hat: two plates
            6 -> cymbal(h * 0.32f, w * 0.34f, true)                  // crash
            else -> { cymbal(h * 0.32f, w * 0.44f, true); p.style = Paint.Style.FILL; c.drawCircle(w * 0.5f, h * 0.30f, w * 0.05f, p) }  // ride
        }
    }
}
