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

/** Animated night-sky backdrop: deep purple, drifting colour glows and floating confetti. Use as a view background. */
class PartyDrawable : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val t0 = SystemClock.uptimeMillis()
    private var bg: Shader? = null
    private var blobShaders: Array<Shader?> = arrayOfNulls(0)

    private class Blob(val x: Float, val y: Float, val r: Float, val color: Int, val speed: Float, val phase: Float)
    private class Spark(val x: Float, val speed: Float, val size: Float, val color: Int, val phase: Float, val spin: Float)

    private val blobs = arrayOf(
        Blob(0.12f, 0.18f, 0.62f, Ui.PINK, 0.35f, 0f),
        Blob(0.88f, 0.22f, 0.55f, Ui.CYAN, 0.28f, 1.9f),
        Blob(0.45f, 1.00f, 0.75f, Ui.PURPLE, 0.22f, 3.4f),
        Blob(0.95f, 0.90f, 0.45f, Ui.YELLOW, 0.30f, 5.0f)
    )
    private val sparks = java.util.Random(11).let { r ->
        Array(28) {
            Spark(r.nextFloat(), 0.025f + r.nextFloat() * 0.05f, 0.7f + r.nextFloat(),
                Ui.CONFETTI[r.nextInt(Ui.CONFETTI.size)], r.nextFloat() * 10f, (r.nextFloat() - 0.5f) * 300f)
        }
    }

    override fun onBoundsChange(b: Rect) {
        bg = LinearGradient(0f, 0f, 0f, b.height().toFloat(), Ui.BG2, Ui.BG, Shader.TileMode.CLAMP)
        val m = minOf(b.width(), b.height()).toFloat()
        blobShaders = Array(blobs.size) { i ->
            val c = blobs[i].color and 0x00FFFFFF
            RadialGradient(0f, 0f, max(1f, blobs[i].r * m), c or (0x70 shl 24), c, Shader.TileMode.CLAMP)
        }
    }

    override fun draw(c: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        val m = minOf(w, h)
        val t = (SystemClock.uptimeMillis() - t0) / 1000f
        paint.shader = bg
        c.drawRect(b, paint)
        for (i in blobs.indices) {
            val bl = blobs[i]
            val cx = w * bl.x + sin(t * bl.speed + bl.phase) * m * 0.12f
            val cy = h * bl.y + cos(t * bl.speed * 0.8f + bl.phase) * m * 0.10f
            c.save(); c.translate(cx, cy)
            paint.shader = blobShaders[i]
            c.drawCircle(0f, 0f, bl.r * m, paint)
            c.restore()
        }
        paint.shader = null
        for (s in sparks) {
            val y = h * (1.08f - ((t * s.speed + s.phase) % 1f) * 1.16f)
            val x = w * s.x + sin(t * 0.9f + s.phase) * m * 0.02f
            paint.color = (s.color and 0x00FFFFFF) or (0x99 shl 24)
            c.save(); c.translate(x, y); c.rotate(t * s.spin)
            val z = m * 0.012f * s.size
            c.drawRect(-z, -z * 0.5f, z, z * 0.5f, paint)
            c.restore()
        }
        invalidateSelf()
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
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

/** Chunky rounded song-progress bar with a pink to yellow to cyan fill. */
class Strip(ctx: Context) : View(ctx) {
    var value = 0f
        set(v) { field = v.coerceIn(0f, 1f); invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var fill: Shader? = null

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        fill = LinearGradient(0f, 0f, max(1f, w.toFloat()), 0f, intArrayOf(Ui.PINK, Ui.YELLOW, Ui.CYAN), null, Shader.TileMode.CLAMP)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val r = h / 2f
        p.shader = null
        p.color = Color.argb(110, 0, 0, 0)
        rect.set(0f, 0f, w, h)
        c.drawRoundRect(rect, r, r, p)
        if (value > 0f) {
            p.shader = fill
            rect.set(0f, 0f, max(h, w * value), h)
            c.drawRoundRect(rect, r, r, p)
            p.shader = null
        }
    }
}
