package com.drumtrainer

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.*
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Opens the YouTube picker over a screen and reports back when it closes. */
class PickerHost(
    private val act: MainActivity, private val host: FrameLayout, private val song: SongInfo,
    private val onClosed: () -> Unit
) {
    private var picker: VideoPicker? = null
    val isOpen get() = picker != null

    fun open() {
        val q = "${song.chart.artist} ${song.chart.title} official music video".trim()
        val p = VideoPicker(act, q, { id -> act.setVideo(song, id); close() }, { close() })
        picker = p
        host.addView(p, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    fun back(): Boolean { val p = picker ?: return false; if (!p.back()) close(); return true }
    fun close() { picker?.let { it.release(); host.removeView(it) }; picker = null; onClosed() }
}

/** Speed, drums, metronome, video (and timing in the pause menu). Everything saves as soon as it changes. */
class OptionsPanel(
    private val act: MainActivity, private val song: SongInfo, private val showTiming: Boolean,
    private val onChooseVideo: () -> Unit, private val onVideoRemoved: () -> Unit
) : LinearLayout(act) {
    private val speedBtns = ArrayList<Button>()
    private val speeds = intArrayOf(50, 60, 70, 80, 90, 100)
    private val videoStatus = act.label("", 15f, Ui.DIM)
    private val offsetText = act.label("", 16f, Ui.TEXT)

    init {
        orientation = VERTICAL
        fun sw(t: String, key: String) = Switch(act).apply {
            text = t; setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f * act.uiScale()); setTextColor(Ui.TEXT)
            isChecked = act.prefs.getBoolean(key, false)
            setOnCheckedChangeListener { _, c -> act.prefs.edit().putBoolean(key, c).apply() }
        }
        addView(sw("Hear the drums (Hard only)", "drums"), lp(MATCH, WRAP))
        addView(sw("Metronome", "metro"), lp(MATCH, WRAP).apply { topMargin = act.dp(8) })
        val sp = LinearLayout(act).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        sp.addView(act.label("Speed  ", 17f))
        for (v in speeds) {
            val b = act.button("$v%") { act.prefs.edit().putFloat("speed", v / 100f).apply(); refresh() }
            b.minWidth = 0; b.minimumWidth = 0; b.setPadding(act.dp(10), 0, act.dp(10), 0)
            speedBtns.add(b); sp.addView(b, lp(WRAP, WRAP).apply { leftMargin = act.dp(4) })
        }
        addView(sp, lp(MATCH, WRAP).apply { topMargin = act.dp(12) })
        if (showTiming) {
            val off = LinearLayout(act).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            off.addView(act.label("Timing  ", 17f))
            off.addView(act.button("-") { nudge(-5f) }.apply { minWidth = 0; minimumWidth = 0 })
            off.addView(offsetText.apply { setPadding(act.dp(14), 0, act.dp(14), 0) })
            off.addView(act.button("+") { nudge(5f) }.apply { minWidth = 0; minimumWidth = 0 })
            addView(off, lp(MATCH, WRAP).apply { topMargin = act.dp(10) })
        }
        val vr = LinearLayout(act).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        vr.addView(act.label("Video  ", 17f))
        vr.addView(videoStatus.apply { setPadding(0, 0, act.dp(12), 0) })
        vr.addView(act.button("Choose") { onChooseVideo() })
        vr.addView(act.button("Remove") { act.setVideo(song, null); refreshVideo(); onVideoRemoved() }, lp(WRAP, WRAP).apply { leftMargin = act.dp(6) })
        addView(vr, lp(MATCH, WRAP).apply { topMargin = act.dp(10) })
        refresh()
    }

    fun speed(): Float = act.prefs.getFloat("speed", 1f)
    private fun nudge(d: Float) { val s = speed(); act.setOffset(s, act.offsetFor(s) + d); refresh() }
    fun refreshVideo() { videoStatus.text = if (act.videoFor(song) == null) "None" else "On (muted, loops)" }
    fun refresh() {
        for (i in speedBtns.indices) speedBtns[i].setSelectedLook(abs(speed() - speeds[i] / 100f) < 0.001f, act)
        offsetText.text = "${act.offsetFor(speed()).toInt()} ms"
        refreshVideo()
    }
}

private fun Screen.cardPanel(act: MainActivity, content: View, widthDp: Int): ScrollView {
    val box = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(act.dp(28), act.dp(20), act.dp(28), act.dp(20))
        background = GradientDrawable().apply {
            setColor(Color.argb(240, 12, 13, 20)); cornerRadius = act.dp(16).toFloat()
            setStroke(act.dp(1), Color.parseColor("#2C3142"))
        }
        addView(content)
    }
    return ScrollView(act).apply { addView(box); visibility = View.GONE }.also { _ -> }
}

/** Beat Saber style: pick a difficulty and you are straight into the song. */
class SongScreen(private val act: MainActivity, private val song: SongInfo) : Screen {
    override val root = FrameLayout(act)
    private val sets = Difficulty.values().associateWith { Simplifier.apply(song.chart, it) }
    private lateinit var options: OptionsPanel
    private lateinit var picker: PickerHost
    private lateinit var optionsHost: ScrollView

    private fun bg(col: Int, focused: Boolean) = GradientDrawable().apply {
        cornerRadius = act.dp(14).toFloat(); setColor(col)
        if (focused) setStroke(act.dp(4), Color.WHITE)
    }

    private fun card(d: Difficulty): Button {
        val col = Color.parseColor(when (d) { Difficulty.EASY -> "#2FBF71"; Difficulty.MEDIUM -> "#FF8C1A"; Difficulty.HARD -> "#E5484D" })
        return Button(act).apply {
            text = "${d.label}\n${sets[d]!!.size} notes  -  ${d.blurb}"
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f * act.uiScale())
            setTextColor(Color.BLACK)
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            setPadding(act.dp(22), act.dp(10), act.dp(22), act.dp(10))
            minHeight = act.dp(84); minimumHeight = act.dp(84)
            background = bg(col, false)
            isFocusable = true
            setOnFocusChangeListener { v, f -> v.background = bg(col, f) }
            setOnClickListener { start(d) }
        }
    }

    init {
        root.setBackgroundColor(Ui.BG)
        val body = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(act.dp(32) + act.safe(), act.dp(24) + act.safe(), act.dp(32) + act.safe(), act.dp(24) + act.safe())
        }
        val left = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL }
        left.addView(act.label(song.chart.title, 34f, Ui.TEXT, true))
        left.addView(act.label(song.chart.artist, 17f, Ui.DIM))
        left.addView(act.label("${song.chart.bpm.toInt()} BPM", 15f, Ui.DIM))
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, act.dp(24), 0, 0) }
        row.addView(act.button("Back") { act.showLibrary() })
        row.addView(act.button("Options") { optionsHost.visibility = View.VISIBLE }, lp(WRAP, WRAP).apply { leftMargin = act.dp(10) })
        left.addView(row)
        body.addView(left, lp(0, MATCH, 1f))

        val right = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL }
        val last = act.prefs.getString("diff_${song.dir.name}", "MEDIUM")
        var focusMe: Button? = null
        for (d in Difficulty.values()) {
            val c = card(d)
            if (d.name == last) focusMe = c
            right.addView(c, lp(MATCH, WRAP).apply { topMargin = act.dp(10) })
        }
        body.addView(right, lp(0, MATCH, 1.2f))
        root.addView(body, FrameLayout.LayoutParams(MATCH, MATCH))

        picker = PickerHost(act, root, song) { options.refreshVideo(); optionsHost.visibility = View.VISIBLE }
        options = OptionsPanel(act, song, false, { optionsHost.visibility = View.GONE; picker.open() }, {})
        val content = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        content.addView(act.label("Options", 24f, Ui.TEXT, true))
        content.addView(options, lp(MATCH, WRAP).apply { topMargin = act.dp(12) })
        content.addView(act.button("Done", true) { optionsHost.visibility = View.GONE; focusMe?.requestFocus() },
            lp(WRAP, WRAP).apply { topMargin = act.dp(16) })
        optionsHost = cardPanel(act, content, 520)
        val w = min(act.dp(520), (act.resources.displayMetrics.widthPixels * 0.92f).toInt())
        root.addView(optionsHost, FrameLayout.LayoutParams(w, WRAP, Gravity.CENTER))
        focusMe?.requestFocus()
    }

    private fun start(d: Difficulty) {
        act.prefs.edit().putString("diff_${song.dir.name}", d.name).apply()
        act.show(PlayScreen(act, song, d, sets[d]!!))
    }

    override fun onBack() {
        if (picker.back()) return
        if (optionsHost.visibility == View.VISIBLE) optionsHost.visibility = View.GONE else act.showLibrary()
    }
    override fun destroy() { if (picker.isOpen) picker.close() }
}

class PlayScreen(
    private val act: MainActivity, private val song: SongInfo,
    private val difficulty: Difficulty, private val notes: List<Note>
) : Screen {
    override val root = FrameLayout(act)
    private val video = BackgroundVideo(act)
    private val dim = View(act)
    private val renderer = Highway()
    private val gl = GLTextureView(act, renderer)
    private val handler = Handler(Looper.getMainLooper())
    private var session: Session? = null
    private var started = false
    private var videoId: String? = act.videoFor(song)

    private val pct = act.label("100%", 44f, Ui.TEXT, true)
    private val pts = act.label("", 13f, Ui.DIM)
    private val grade = act.label("S", 30f, Ui.ORANGE, true)
    private val judge = act.label("", 32f, Ui.TEXT, true)
    private val combo = act.label("", 18f, Ui.DIM, true)
    private val bar = ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal)
    private val panelHost = ScrollView(act)
    private val status = act.label("Loading song...", 20f, Ui.DIM)
    private lateinit var options: OptionsPanel
    private lateinit var picker: PickerHost
    private lateinit var resumeBtn: Button

    init {
        root.setBackgroundColor(Ui.BG)
        root.addView(video, FrameLayout.LayoutParams(MATCH, MATCH))
        dim.setBackgroundColor(Color.argb(130, 0, 0, 0)); dim.isClickable = true
        root.addView(dim, FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(gl, FrameLayout.LayoutParams(MATCH, MATCH))
        buildHud(); buildPanel(); applyVideo()
        root.addView(status, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
        Thread {
            try {
                val b = Decoder.decode(audioFile(song.dir, "backing").path, song.chart.frames)
                val d = Decoder.decode(audioFile(song.dir, "drums").path, song.chart.frames)
                val eng = AudioEngine(b.data, d.data, min(b.frames, d.frames), song.chart.beats, song.chart.beatDown)
                act.runOnUiThread {
                    val s = Session(song.chart, eng, notes); session = s; renderer.session = s
                    status.visibility = View.GONE
                    begin()                                   // no "Start" button: you are playing
                }
            } catch (t: Throwable) {
                act.runOnUiThread { status.text = "Couldn't load this song (${t.message}). Try importing it again." }
            }
        }.start()
    }

    private fun applyVideo() {
        val id = videoId
        if (id == null) {
            video.blank(); video.visibility = View.GONE; dim.visibility = View.GONE
            renderer.backdropAlpha = 1f
        } else {
            video.visibility = View.VISIBLE; dim.visibility = View.VISIBLE
            renderer.backdropAlpha = 0.55f
            video.onError = { code ->
                val msg = if (code == 101 || code == 150 || code == 153) "The owner doesn't allow that video to play in other apps. Pick a different one."
                else "The video couldn't be played (error $code)."
                Toast.makeText(act, msg, Toast.LENGTH_LONG).show()
            }
            video.play(id)
        }
    }

    private fun buildHud() {
        val left = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(act.dp(28) + act.safe(), act.dp(20) + act.safe(), 0, 0) }
        left.addView(pct); left.addView(pts); left.addView(grade)
        root.addView(left, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.START))
        val right = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END; setPadding(0, act.dp(90) + act.safe(), act.dp(28) + act.safe(), 0) }
        right.addView(judge); right.addView(combo)
        root.addView(right, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.END))
        bar.max = 1000
        bar.progressTintList = android.content.res.ColorStateList.valueOf(Ui.ORANGE)
        root.addView(bar, FrameLayout.LayoutParams(MATCH, act.dp(6), Gravity.BOTTOM))
        root.addView(act.button("II") { pausePressed() }, FrameLayout.LayoutParams(act.dp(64), act.dp(48), Gravity.TOP or Gravity.END)
            .apply { setMargins(0, act.dp(16) + act.safe(), act.dp(16) + act.safe(), 0) })
    }

    /** The pause menu. */
    private fun buildPanel() {
        picker = PickerHost(act, root, song) { videoId = act.videoFor(song); applyVideo(); options.refreshVideo(); panelHost.visibility = View.VISIBLE }
        options = OptionsPanel(act, song, true, { panelHost.visibility = View.GONE; picker.open() }, { videoId = null; applyVideo() })
        val content = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        content.addView(act.label("Paused", 26f, Ui.TEXT, true))
        content.addView(act.label("${song.chart.title}  -  ${difficulty.label}", 14f, Ui.DIM))
        content.addView(options, lp(MATCH, WRAP).apply { topMargin = act.dp(12) })
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, act.dp(18), 0, 0) }
        resumeBtn = act.button("Resume", true) { begin() }
        row.addView(resumeBtn)
        row.addView(act.button("Restart") { started = false; begin() }, lp(WRAP, WRAP).apply { leftMargin = act.dp(10) })
        row.addView(act.button("Difficulty") { act.showSong(song) }, lp(WRAP, WRAP).apply { leftMargin = act.dp(10) })
        content.addView(row)
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(act.dp(28), act.dp(20), act.dp(28), act.dp(20))
            background = GradientDrawable().apply { setColor(Color.argb(240, 12, 13, 20)); cornerRadius = act.dp(16).toFloat(); setStroke(act.dp(1), Color.parseColor("#2C3142")) }
            addView(content)
        }
        panelHost.addView(box)
        panelHost.visibility = View.GONE
        val w = min(act.dp(520), (act.resources.displayMetrics.widthPixels * 0.92f).toInt())
        root.addView(panelHost, FrameLayout.LayoutParams(w, WRAP, Gravity.CENTER))
    }

    private fun begin() {
        val s = session ?: return
        panelHost.visibility = View.GONE
        options.refresh()
        s.engine.speed = options.speed()
        s.engine.drumsOn = act.prefs.getBoolean("drums", false) && difficulty == Difficulty.HARD
        s.engine.metronome = act.prefs.getBoolean("metro", false)
        s.offsetMs = act.offsetFor(options.speed())
        val resume = started
        if (!resume) s.scoring = Scoring(notes)
        val from = if (resume) max(0.0, s.pausedClock - 1.0) else 0.0
        s.engine.start(from, if (resume) 0.0 else 60.0 / song.chart.bpm)
        s.speed = s.engine.effSpeed
        s.running = true; started = true
        act.hitListener = { lane, _, nanos ->
            if (lane >= 0 && s.running) {
                val t = s.engine.songTimeAt(nanos) - s.offsetMs / 1000.0 * s.speed
                val q = s.scoring.onHit(lane, t, s.speed.toDouble())
                s.flash(lane, nanos, if (q > 0) q else 1)
            }
        }
        handler.removeCallbacksAndMessages(null)
        handler.post(tick)
    }

    private val tick = object : Runnable {
        override fun run() {
            val s = session ?: return
            if (!s.running) return
            val t = s.engine.songTimeAt(System.nanoTime()) - s.offsetMs / 1000.0 * s.speed
            val sc = s.scoring
            sc.update(t, s.speed.toDouble())
            val p = sc.percentSoFar()
            pct.text = "${p.toInt()}%"; grade.text = sc.grade(p)
            pts.text = "${(sc.earned * 100).toInt()} / ${(sc.maxScore * 100).toInt()}"
            bar.progress = (1000 * (t / song.chart.duration).coerceIn(0.0, 1.0)).toInt()
            if ((System.nanoTime() - sc.lastNs) < 450_000_000L) {
                when (sc.lastQ) {
                    3 -> { judge.text = "PERFECT"; judge.setTextColor(Color.parseColor("#FFD84A")) }
                    2 -> { judge.text = "GREAT"; judge.setTextColor(Ui.GREEN) }
                    1 -> { judge.text = "GOOD"; judge.setTextColor(Color.parseColor("#5AA9FF")) }
                    else -> { judge.text = "MISS"; judge.setTextColor(Ui.RED) }
                }
            } else judge.text = ""
            combo.text = if (sc.combo >= 4) "${sc.combo} in a row" else ""
            if (t > song.chart.duration + 1.5) { finish(); return }
            handler.postDelayed(this, 40)
        }
    }

    private fun pausePressed() {
        val s = session ?: return
        if (!s.running) return
        val clock = s.engine.stop()
        s.running = false; s.pausedClock = clock; s.pausedPos = clock - s.offsetMs / 1000.0 * s.speed
        act.hitListener = null; handler.removeCallbacksAndMessages(null)
        options.refresh()
        panelHost.visibility = View.VISIBLE
        resumeBtn.requestFocus()
    }

    private fun finish() {
        val s = session ?: return
        s.engine.stop(); s.running = false; started = false
        act.hitListener = null
        val sc = s.scoring; val p = sc.percentTotal()
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(act.dp(40), act.dp(24), act.dp(40), act.dp(24))
            background = GradientDrawable().apply { setColor(Color.argb(240, 12, 13, 20)); cornerRadius = act.dp(16).toFloat() }
        }
        box.addView(act.label(sc.grade(p), 72f, Ui.ORANGE, true))
        box.addView(act.label("${p.toInt()}% of the possible score  -  ${difficulty.label}", 20f, Ui.TEXT, true))
        box.addView(act.label("Perfect ${sc.perfect}   Great ${sc.great}   Good ${sc.good}   Missed ${sc.miss}\nLongest streak ${sc.bestCombo}",
            15f, Ui.DIM).apply { gravity = Gravity.CENTER; setPadding(0, act.dp(8), 0, act.dp(16)) })
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        val again = act.button("Play again", true) { root.removeView(box); begin() }
        row.addView(again)
        row.addView(act.button("Difficulty") { act.showSong(song) }, lp(WRAP, WRAP).apply { leftMargin = act.dp(10) })
        row.addView(act.button("Songs") { act.showLibrary() }, lp(WRAP, WRAP).apply { leftMargin = act.dp(10) })
        box.addView(row)
        root.addView(box, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
        again.requestFocus()
    }

    override fun onBack() {
        if (picker.back()) return
        if (session?.running == true) pausePressed() else act.showSong(song)
    }
    override fun onPause() { pausePressed(); gl.paused = true; video.onPause() }
    override fun onResume() { gl.paused = false; video.onResume() }
    override fun destroy() {
        handler.removeCallbacksAndMessages(null)
        session?.let { it.running = false; it.engine.stop() }
        act.hitListener = null
        if (picker.isOpen) picker.close()
        video.release()
    }
}
