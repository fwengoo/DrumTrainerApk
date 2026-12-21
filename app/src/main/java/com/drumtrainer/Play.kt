package com.drumtrainer

import android.animation.ValueAnimator
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.SpannableString
import android.text.Spanned
import android.text.style.RelativeSizeSpan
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
    private val offsetText = act.label("", 16f, Ui.TEXT, true)

    init {
        orientation = VERTICAL
        fun sw(t: String, key: String) = themedSwitch(act, t, act.prefs.getBoolean(key, false)) { c ->
            act.prefs.edit().putBoolean(key, c).apply()
        }
        addView(sw("Hear the drums (Hard only)", "drums"), lp(MATCH, WRAP))
        addView(sw("Metronome", "metro"), lp(MATCH, WRAP).apply { topMargin = act.dp(8) })
        val sp = LinearLayout(act).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        sp.addView(act.label("Speed  ", 17f))
        for (v in speeds) {
            val b = act.button("$v%") { act.prefs.edit().putFloat("speed", v / 100f).apply(); refresh() }
            b.minWidth = 0; b.minimumWidth = 0; b.setPadding(act.dp(10), 0, act.dp(10), act.dp(5))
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

/** Beat Saber style: pick a difficulty and you are straight into the song. */
class SongScreen(private val act: MainActivity, private val song: SongInfo) : Screen {
    override val root = FrameLayout(act)
    private val sets = Difficulty.values().associateWith { Simplifier.apply(song.chart, it) }
    private lateinit var options: OptionsPanel
    private lateinit var picker: PickerHost
    private lateinit var optionsHost: ScrollView

    private fun tile(d: Difficulty): Button {
        val look = when (d) { Difficulty.KIDS -> Looks.KIDS; Difficulty.EASY -> Looks.EASY; Difficulty.MEDIUM -> Looks.PRIMARY; Difficulty.HARD -> Looks.HARD }
        val stars = when (d) { Difficulty.KIDS -> "\u2605\u2606\u2606\u2606"; Difficulty.EASY -> "\u2605\u2605\u2606\u2606"; Difficulty.MEDIUM -> "\u2605\u2605\u2605\u2606"; Difficulty.HARD -> "\u2605\u2605\u2605\u2605" }
        val best = act.bestFor(song, d)
        val head = "${d.label}   $stars"
        val sub = "${sets[d]!!.size} notes  -  ${d.blurb}" + (if (best >= 0f) "  -  Best ${best.toInt()}% ${gradeFor(best.toDouble())}" else "")
        val sp = SpannableString("$head\n$sub")
        sp.setSpan(RelativeSizeSpan(1.6f), 0, head.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return Button(act).apply {
            text = sp
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f * act.uiScale())
            typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            setPadding(act.dp(22), act.dp(4), act.dp(22), act.dp(10))
            minHeight = act.dp(66); minimumHeight = act.dp(66)
            applyLook(look)
            isFocusable = true
            setOnFocusChangeListener { v, f -> (v.tag as? Look)?.let { v.background = act.chunkyBg(it, f, 22) } }
            background = act.chunkyBg(look, false, 22)
            bounce()
            setOnClickListener { start(d) }
        }
    }

    init {
        root.background = PartyDrawable()
        val body = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(act.dp(32) + act.safe(), act.dp(24) + act.safe(), act.dp(32) + act.safe(), act.dp(24) + act.safe())
        }
        val left = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL }
        left.addView(act.label(song.chart.title, 38f, Ui.TEXT, true))
        if (song.chart.artist.isNotEmpty()) left.addView(act.label(song.chart.artist, 18f, Ui.DIM))
        val chips = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, act.dp(10), 0, 0) }
        chips.addView(act.chip("${song.chart.bpm.toInt()} BPM", Ui.CYAN))
        chips.addView(act.chip("${(song.chart.duration / 60).toInt()}:${"%02d".format((song.chart.duration % 60).toInt())}", Ui.LIME),
            lp(WRAP, WRAP).apply { leftMargin = act.dp(8) })
        left.addView(chips)
        left.addView(act.label("Pick your difficulty", 16f, Ui.DIM), lp(WRAP, WRAP).apply { topMargin = act.dp(18) })
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, act.dp(18), 0, 0) }
        row.addView(act.button("Back") { act.showLibrary() })
        row.addView(act.button("Options") { optionsHost.visibility = View.VISIBLE }, lp(WRAP, WRAP).apply { leftMargin = act.dp(10) })
        left.addView(row)
        body.addView(left, lp(0, MATCH, 1f))

        val right = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL }
        val last = act.prefs.getString("diff_${song.dir.name}", "MEDIUM")
        var focusMe: Button? = null
        for (d in Difficulty.values()) {
            val c = tile(d)
            if (d.name == last) focusMe = c
            right.addView(c, lp(MATCH, WRAP).apply { topMargin = act.dp(8) })
        }
        val rightScroll = ScrollView(act).apply { isFillViewport = true; isVerticalScrollBarEnabled = false; addView(right, FrameLayout.LayoutParams(MATCH, MATCH)) }
        body.addView(rightScroll, lp(0, MATCH, 1.25f))
        root.addView(body, FrameLayout.LayoutParams(MATCH, MATCH))

        picker = PickerHost(act, root, song) { options.refreshVideo(); optionsHost.visibility = View.VISIBLE }
        options = OptionsPanel(act, song, false, { optionsHost.visibility = View.GONE; picker.open() }, {})
        val content = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(act.dp(28), act.dp(22), act.dp(28), act.dp(22))
            background = act.glassBg(26, Ui.PINK)
        }
        content.addView(act.label("Options", 26f, Ui.YELLOW, true))
        content.addView(options, lp(MATCH, WRAP).apply { topMargin = act.dp(12) })
        content.addView(act.button("Done", true) { optionsHost.visibility = View.GONE; focusMe?.requestFocus() },
            lp(WRAP, WRAP).apply { topMargin = act.dp(16) })
        optionsHost = ScrollView(act).apply { addView(content); visibility = View.GONE }
        val w = min(act.dp(540), (act.resources.displayMetrics.widthPixels * 0.92f).toInt())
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
    private var shownNs = 0L
    private var lastCombo = 0
    private var results: View? = null
    private var confetti: View? = null

    private val pct = act.label("100%", 38f, Ui.YELLOW, true)
    private val pts = act.label("", 12f, Ui.DIM)
    private val grade = act.label("S", 40f, Ui.YELLOW, true)
    private val judge = act.label("", 42f, Ui.TEXT, true)
    private val combo = act.label("", 60f, Ui.TEXT, true)
    private val comboSub = act.label("", 14f, Ui.DIM, true)
    private val bar = Strip(act)
    private val panelHost = ScrollView(act)
    private val status = act.label("Loading song...", 22f, Ui.DIM, true)
    private lateinit var options: OptionsPanel
    private lateinit var picker: PickerHost
    private lateinit var resumeBtn: Button

    init {
        root.setBackgroundColor(Ui.BG)
        root.addView(video, FrameLayout.LayoutParams(MATCH, MATCH))
        dim.setBackgroundColor(Color.argb(110, 12, 0, 40)); dim.isClickable = true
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
        // score card, top left
        val card = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(act.dp(18), act.dp(8), act.dp(20), act.dp(10))
            background = act.glassBg(22, Ui.PINK)
        }
        val nums = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        nums.addView(pct); nums.addView(pts)
        card.addView(nums)
        card.addView(grade, lp(WRAP, WRAP).apply { leftMargin = act.dp(16) })
        root.addView(card, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.START)
            .apply { setMargins(act.dp(24) + act.safe(), act.dp(18) + act.safe(), 0, 0) })

        // combo, top centre
        val cb = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        cb.addView(combo); cb.addView(comboSub)
        root.addView(cb, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
            .apply { setMargins(0, act.dp(8) + act.safe(), 0, 0) })

        // judgement, right
        val right = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        right.addView(judge)
        root.addView(right, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.END)
            .apply { setMargins(0, act.dp(96) + act.safe(), act.dp(28) + act.safe(), 0) })

        root.addView(bar, FrameLayout.LayoutParams(MATCH, act.dp(10), Gravity.BOTTOM)
            .apply { setMargins(act.dp(16), 0, act.dp(16), act.dp(10)) })
        root.addView(act.button("II") { pausePressed() }, FrameLayout.LayoutParams(act.dp(70), act.dp(56), Gravity.TOP or Gravity.END)
            .apply { setMargins(0, act.dp(18) + act.safe(), act.dp(20) + act.safe(), 0) })
    }

    /** The pause menu. */
    private fun buildPanel() {
        picker = PickerHost(act, root, song) { videoId = act.videoFor(song); applyVideo(); options.refreshVideo(); panelHost.visibility = View.VISIBLE }
        options = OptionsPanel(act, song, true, { panelHost.visibility = View.GONE; picker.open() }, { videoId = null; applyVideo() })
        val content = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(act.dp(28), act.dp(22), act.dp(28), act.dp(22))
            background = act.glassBg(26, Ui.CYAN)
        }
        content.addView(act.label("Paused", 30f, Ui.YELLOW, true))
        content.addView(act.label("${song.chart.title}  -  ${difficulty.label}", 14f, Ui.DIM))
        content.addView(options, lp(MATCH, WRAP).apply { topMargin = act.dp(12) })
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, act.dp(18), 0, 0) }
        resumeBtn = act.button("Resume", true) { begin() }
        row.addView(resumeBtn)
        row.addView(act.button("Restart") { started = false; begin() }, lp(WRAP, WRAP).apply { leftMargin = act.dp(10) })
        row.addView(act.button("Difficulty") { act.showSong(song) }, lp(WRAP, WRAP).apply { leftMargin = act.dp(10) })
        content.addView(row)
        panelHost.addView(content)
        panelHost.visibility = View.GONE
        val w = min(act.dp(540), (act.resources.displayMetrics.widthPixels * 0.92f).toInt())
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
        if (!resume) { s.scoring = Scoring(notes, difficulty.leniency); lastCombo = 0; shownNs = 0L; combo.text = ""; comboSub.text = "" }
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

    private fun comboColor(c: Int) = when { c >= 50 -> Ui.CYAN; c >= 25 -> Ui.PINK; c >= 10 -> Ui.YELLOW; else -> Color.WHITE }

    private val tick = object : Runnable {
        override fun run() {
            val s = session ?: return
            if (!s.running) return
            val t = s.engine.songTimeAt(System.nanoTime()) - s.offsetMs / 1000.0 * s.speed
            val sc = s.scoring
            sc.update(t, s.speed.toDouble())
            val p = sc.percentSoFar()
            val g = sc.grade(p)
            pct.text = "${p.toInt()}%"; grade.text = g; grade.setTextColor(Ui.gradeColor(g))
            pts.text = "${(sc.earned * 100).toInt()} / ${(sc.maxScore * 100).toInt()}"
            bar.value = (t / song.chart.duration).coerceIn(0.0, 1.0).toFloat()

            val ns = sc.lastNs
            if ((System.nanoTime() - ns) < 450_000_000L) {
                when (sc.lastQ) {
                    3 -> { judge.text = "PERFECT!"; judge.setTextColor(Ui.YELLOW) }
                    2 -> { judge.text = "GREAT"; judge.setTextColor(Ui.LIME) }
                    1 -> { judge.text = "GOOD"; judge.setTextColor(Ui.CYAN) }
                    else -> { judge.text = "MISS"; judge.setTextColor(Ui.RED) }
                }
                if (ns != shownNs) { shownNs = ns; judge.pop(if (sc.lastQ == 3) 1.6f else 1.35f) }
            } else judge.text = ""

            val c = sc.combo
            if (c != lastCombo) {
                if (c >= 3) {
                    combo.text = "$c"; comboSub.text = "IN A ROW"
                    val tierUp = comboColor(c) != comboColor(lastCombo) && c > lastCombo
                    combo.setTextColor(comboColor(c))
                    if (c > lastCombo) combo.pop(if (tierUp) 1.7f else 1.22f)
                } else { combo.text = ""; comboSub.text = "" }
                lastCombo = c
            }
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

    private fun clearResults() {
        results?.let { root.removeView(it) }; results = null
        confetti?.let { root.removeView(it) }; confetti = null
    }

    private fun finish() {
        val s = session ?: return
        s.engine.stop(); s.running = false; started = false
        act.hitListener = null
        val sc = s.scoring; val p = sc.percentTotal()
        val g = sc.grade(p)
        val gc = Ui.gradeColor(g)
        val improved = act.saveBest(song, difficulty, p.toFloat())
        val nStars = when { p >= 90 -> 3; p >= 75 -> 2; p >= 50 -> 1; else -> 0 }

        val box = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(act.dp(40), act.dp(22), act.dp(40), act.dp(22))
            background = act.glassBg(30, gc)
        }
        val colL = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        val colR = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        colL.addView(act.label("\u2605".repeat(nStars) + "\u2606".repeat(3 - nStars), 40f, Ui.YELLOW, true))
        colL.addView(act.label(g, 104f, gc, true))
        val pctLabel = act.label("0%", 34f, Ui.TEXT, true)
        colR.addView(pctLabel)
        colR.addView(act.label("of the possible score  -  ${difficulty.label}", 15f, Ui.DIM))
        if (improved) colR.addView(act.chip("NEW BEST!", Ui.YELLOW), lp(WRAP, WRAP).apply { topMargin = act.dp(10) })
        val chips = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, act.dp(12), 0, act.dp(12)) }
        chips.addView(act.chip("Perfect ${sc.perfect}", Ui.YELLOW))
        chips.addView(act.chip("Great ${sc.great}", Ui.LIME), lp(WRAP, WRAP).apply { leftMargin = act.dp(6) })
        chips.addView(act.chip("Good ${sc.good}", Ui.CYAN), lp(WRAP, WRAP).apply { leftMargin = act.dp(6) })
        chips.addView(act.chip("Missed ${sc.miss}", Ui.PINK, Color.WHITE), lp(WRAP, WRAP).apply { leftMargin = act.dp(6) })
        colR.addView(chips)
        colR.addView(act.label("Longest streak: ${sc.bestCombo}", 15f, Ui.DIM))
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, act.dp(14), 0, 0) }
        val again = act.button("Play again", true) { clearResults(); started = false; begin() }
        row.addView(again)
        row.addView(act.button("Difficulty") { act.showSong(song) }, lp(WRAP, WRAP).apply { leftMargin = act.dp(10) })
        row.addView(act.button("Songs") { act.showLibrary() }, lp(WRAP, WRAP).apply { leftMargin = act.dp(10) })
        colR.addView(row)
        box.addView(colL, lp(WRAP, WRAP).apply { rightMargin = act.dp(36) })
        box.addView(colR, lp(WRAP, WRAP))
        clearResults()
        results = box
        root.addView(box, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
        box.pop(0.6f)
        if (p >= 50) {
            val cf = ConfettiView(act, p >= 90)
            confetti = cf
            root.addView(cf, FrameLayout.LayoutParams(MATCH, MATCH))
        }
        ValueAnimator.ofFloat(0f, p.toFloat()).apply {
            duration = 1100
            addUpdateListener { pctLabel.text = "${(it.animatedValue as Float).toInt()}%" }
            start()
        }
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
