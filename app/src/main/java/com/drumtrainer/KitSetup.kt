package com.drumtrainer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Top-down outline of a kit, as the drummer sees it. Tap a drum to jump to it. */
class KitDiagram(ctx: Context) : View(ctx) {
    var active = -1
    var onPick: ((Int) -> Unit)? = null
    private var flashLane = -1
    private var flashAt = 0L
    private val mapped = BooleanArray(8) { true }

    // Alesis Nitro Pro, drummer's view. x, y, radius as a fraction of the square the kit is drawn in.
    // Pad sizes follow the real kit: 10" snare and cymbals, 8" toms and kick tower; all three toms are rack-mounted.
    private val pos = arrayOf(
        floatArrayOf(0.50f, 0.84f, 0.090f),   // kick tower (label drawn inside)
        floatArrayOf(0.33f, 0.64f, 0.085f),   // snare
        floatArrayOf(0.14f, 0.50f, 0.085f),   // hi-hat
        floatArrayOf(0.37f, 0.35f, 0.068f),   // tom 1
        floatArrayOf(0.52f, 0.31f, 0.068f),   // tom 2
        floatArrayOf(0.67f, 0.35f, 0.068f),   // tom 3
        floatArrayOf(0.22f, 0.21f, 0.085f),   // crash
        floatArrayOf(0.81f, 0.27f, 0.085f)    // ride
    )
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

    fun flash(lane: Int) { flashLane = lane; flashAt = System.nanoTime(); invalidate() }
    fun refreshMapped() { for (l in 0 until 8) mapped[l] = Kit.notesFor(l).isNotEmpty(); invalidate() }

    private fun rgb(l: Int) = Color.rgb((Lane.RGB[l][0] * 255).toInt(), (Lane.RGB[l][1] * 255).toInt(), (Lane.RGB[l][2] * 255).toInt())

    override fun onDraw(c: Canvas) {
        val s = min(width, height).toFloat()
        val ox = (width - s) / 2f
        val oy = (height - s) / 2f
        val now = System.nanoTime()
        text.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f * context.uiScale(), resources.displayMetrics)
        val order = intArrayOf(0, 5, 3, 4, 1, 2, 6, 7)
        for (l in order) {
            val x = ox + pos[l][0] * s
            val y = oy + pos[l][1] * s
            val r = pos[l][2] * s
            val isActive = l == active
            val col = rgb(l)
            fill.color = col
            fill.alpha = if (isActive) 190 else if (mapped[l]) 60 else 20
            c.drawCircle(x, y, r, fill)
            val age = (now - flashAt) / 1e6f
            if (l == flashLane && age < 280f) {
                fill.color = Color.WHITE; fill.alpha = (200 * (1f - age / 280f)).toInt()
                c.drawCircle(x, y, r, fill)
            }
            line.color = if (isActive) Color.WHITE else col
            line.alpha = if (isActive) 255 else if (mapped[l]) 200 else 90
            line.strokeWidth = context.dp(if (isActive) 3 else 2).toFloat()
            c.drawCircle(x, y, r, line)
            line.strokeWidth = context.dp(1).toFloat()
            line.alpha = if (isActive) 220 else 110
            if (Lane.isCymbal(l)) { fill.color = col; fill.alpha = 160; c.drawCircle(x, y, r * 0.14f, fill) }
            else c.drawCircle(x, y, r * 0.72f, line)   // dual-zone pad: head ring inside the rim
            if (l == 1) c.drawLine(x - r * 0.6f, y + r * 0.2f, x + r * 0.6f, y + r * 0.2f, line)
            if (isActive) {
                line.color = Ui.ORANGE
                line.alpha = (120 + 120 * sin(now / 2.2e8)).toInt().coerceIn(0, 255)
                line.strokeWidth = context.dp(3).toFloat()
                c.drawCircle(x, y, r + context.dp(6) + 3f * sin(now / 2.2e8).toFloat(), line)
            }
            text.color = if (isActive) Color.WHITE else Ui.DIM
            text.isFakeBoldText = isActive
            c.drawText(Lane.NAMES[l], x, if (l == 0) y + text.textSize / 3f else y + r + text.textSize * 1.25f, text)
        }
        text.color = Ui.DIM; text.isFakeBoldText = false
        c.drawText("Alesis Nitro Pro  -  drummer's view", ox + s / 2f, oy + s * 0.995f, text)
        if (active >= 0 || now - flashAt < 300_000_000L) postInvalidateOnAnimation()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_UP) {
            val s = min(width, height).toFloat()
            val ox = (width - s) / 2f
            val oy = (height - s) / 2f
            var best = -1
            var bd = Float.MAX_VALUE
            for (l in 0 until 8) {
                val d = hypot(e.x - (ox + pos[l][0] * s), e.y - (oy + pos[l][1] * s))
                if (d < pos[l][2] * s * 1.25f && d < bd) { bd = d; best = l }
            }
            if (best >= 0) { performClick(); onPick?.invoke(best) }
        }
        return true
    }
    override fun performClick(): Boolean { super.performClick(); return true }
}

class KitSetupScreen(private val act: MainActivity, private val onDone: (() -> Unit)? = null) : Screen {
    override val root = LinearLayout(act)
    private val diagram = KitDiagram(act)
    private val handler = Handler(Looper.getMainLooper())
    private val stepLabel = act.label("", 14f, Ui.DIM)
    private val title = act.label("", 26f, Ui.TEXT, true)
    private val detail = act.label("", 16f, Ui.DIM)
    private val heard = act.label("", 18f, Ui.ORANGE, true)
    private val collected = LinkedHashSet<Int>()
    private val assigned = HashSet<Int>()
    private val conn = act.label("", 14f, Ui.RED)
    private var step = 0
    private val total = 8
    private val prompts = arrayOf(
        "Press your kick pedal", "Hit the snare", "Hit the hi-hat pad",
        "Hit tom 1 (the highest)", "Hit tom 2", "Hit tom 3 (the lowest, on the right)",
        "Hit the crash cymbal", "Hit the ride cymbal"
    )
    private val tips = arrayOf(
        "One hit is enough.",
        "Hit the head, then the rim if you want rim shots to count too.",
        "Hit it closed, then open. The foot pedal chick is ignored.",
        "Hit the head, then the rim if you like.",
        "Hit the head, then the rim if you like.",
        "Hit the head, then the rim if you like.",
        "Hit the bow, then the edge if your cymbal has zones.",
        "Hit the bow, then the bell."
    )
    private lateinit var skipBtn: android.widget.Button
    private val commit = Runnable { advance() }

    init {
        root.orientation = LinearLayout.HORIZONTAL
        root.background = PartyDrawable()
        root.setPadding(act.dp(24) + act.safe(), act.dp(16) + act.safe(), act.dp(24) + act.safe(), act.dp(16) + act.safe())
        root.addView(diagram, lp(0, MATCH, 1.25f))
        val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL; setPadding(act.dp(24), 0, 0, 0) }
        col.addView(conn)
        col.addView(stepLabel)
        col.addView(title, lp(WRAP, WRAP).apply { topMargin = act.dp(6) })
        col.addView(detail, lp(WRAP, WRAP).apply { topMargin = act.dp(8) })
        col.addView(heard, lp(WRAP, WRAP).apply { topMargin = act.dp(18) })
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, act.dp(24), 0, 0) }
        row.addView(act.button("Back") { goTo(max(0, step - 1)) })
        skipBtn = act.button("Skip") {
            if (step >= total) leave()
            else if (!act.midi.connected) refreshConn()
            else { handler.removeCallbacks(commit); goTo(step + 1) }
        }
        row.addView(skipBtn, lp(WRAP, WRAP).apply { leftMargin = act.dp(10) })
        row.addView(act.button("Reset to defaults") { Kit.reset(); assigned.clear(); goTo(0) }, lp(WRAP, WRAP).apply { leftMargin = act.dp(10) })
        col.addView(row)
        root.addView(col, lp(0, MATCH, 1f))
        diagram.onPick = { lane -> goTo(lane) }
        act.hitListener = { _, note, _ -> act.runOnUiThread { onHit(note) } }
        act.midi.onStatus = { _ -> act.runOnUiThread { refreshConn() } }
        goTo(0)
        refreshConn()
    }

    /** Shows whether a kit is plugged in, and says so plainly instead of letting the steps run with nothing to hear. */
    private fun refreshConn() {
        val ok = act.midi.connected
        conn.text = if (ok) act.midi.status else "No kit connected. Plug the Nitro Pro into the tablet with a USB cable."
        conn.setTextColor(if (ok) Ui.GREEN else Ui.RED)
        if (!ok && step < total) heard.text = "Waiting for your kit..."
        else if (ok && step < total && collected.isEmpty()) {
            val cur = Kit.notesFor(step)
            heard.text = if (cur.isEmpty()) "Not set yet" else "Currently set: " + cur.joinToString(", ")
        }
    }

    private fun goTo(i: Int) {
        handler.removeCallbacks(commit)
        collected.clear()
        step = i
        diagram.refreshMapped()
        if (i >= total) { summary(); return }
        diagram.active = i
        stepLabel.text = "Step ${i + 1} of $total"
        title.text = prompts[i]
        detail.text = tips[i] + "\nIt moves on by itself once you stop hitting. Tap a drum on the diagram to redo it."
        val cur = Kit.notesFor(i)
        heard.text = if (cur.isEmpty()) "Not set yet" else "Currently set: " + cur.joinToString(", ")
        skipBtn.text = "Skip"
    }

    private fun onHit(note: Int) {
        if (!act.midi.connected) return
        if (step >= total) { val l = Kit.laneFor(note); if (l >= 0) diagram.flash(l); return }
        collected.add(note)
        heard.text = "Heard: " + collected.joinToString(", ")
        diagram.flash(step)
        handler.removeCallbacks(commit)
        handler.postDelayed(commit, 1800)
    }

    private fun advance() {
        if (collected.isNotEmpty()) { Kit.assign(step, collected); assigned.add(step) }
        goTo(step + 1)
    }

    private fun summary() {
        diagram.active = -1
        Kit.save(act)
        refreshConn()
        stepLabel.text = ""
        title.text = "Your kit is set"
        detail.text = (0 until 8).joinToString("\n") {
            Lane.NAMES[it] + ": " + (Kit.notesFor(it).joinToString(", ").ifEmpty { "not set" })
        }
        heard.text = "Hit any pad to test it"
        skipBtn.text = "Done"
    }

    private fun leave() {
        val missing = intArrayOf(0, 1).firstOrNull { it !in assigned }
        when {
            !act.midi.connected -> { refreshConn(); heard.text = "Plug in your kit to finish" }
            missing != null -> { goTo(missing); heard.text = "Hit the ${Lane.NAMES[missing].lowercase()} so the game can hear it" }
            else -> { Kit.markDone(act); val d = onDone; if (d != null) d() else act.showLibrary() }
        }
    }
    override fun onBack() { handler.removeCallbacks(commit); Kit.save(act); act.showLibrary() }
    override fun destroy() { handler.removeCallbacksAndMessages(null); act.hitListener = null; act.midi.onStatus = null }
}
