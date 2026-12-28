package com.drumtrainer

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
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
    private val brightBtns = ArrayList<Button>()
    private val speeds = intArrayOf(50, 60, 70, 80, 90, 100)
    private val videoStatus = act.label("", 15f, Ui.DIM)
    private val offsetText = act.label("", 16f, Ui.TEXT, true)

    init {
        orientation = VERTICAL
        fun sw(t: String, key: String, def: Boolean = false) = themedSwitch(act, t, act.prefs.getBoolean(key, def)) { c ->
            act.prefs.edit().putBoolean(key, c).apply()
        }
        // Imported (Songsterr) songs have the drums mixed into the audio, so there is nothing to mute.
        if (audioFile(song.dir, "drums").exists()) addView(sw("Hear the drums (Hard only)", "drums"), lp(MATCH, WRAP))
        else addView(act.label("Drums are part of this recording, so they can't be muted.", 15f, Ui.DIM), lp(MATCH, WRAP))
        addView(sw("Metronome", "metro"), lp(MATCH, WRAP).apply { topMargin = act.dp(8) })
        if (song.align != null) {
            addView(sw("Play the real recording at 100% speed", "orig", true), lp(MATCH, WRAP).apply { topMargin = act.dp(8) })
            addView(act.label("Every drum hit is lined up with the recording (${(song.align.matched * 100).toInt()}% matched closely). Below 100% speed the clean backing track plays instead.", 13f, Ui.DIM),
                lp(MATCH, WRAP).apply { topMargin = act.dp(2) })
        } else if (!showTiming && audioFile(song.dir, "backing").exists() && !audioFile(song.dir, "drums").exists()) {
            val r = LinearLayout(act).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            r.addView(act.label("Real recording  ", 17f))
            r.addView(act.button("Add MP3") { act.pickRecording(song) })
            addView(r, lp(MATCH, WRAP).apply { topMargin = act.dp(10) })
            addView(act.label("Pick the song's real MP3 and each drum hit is lined up with it automatically.", 13f, Ui.DIM), lp(MATCH, WRAP).apply { topMargin = act.dp(2) })
        }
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
        val vb = LinearLayout(act).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        vb.addView(act.label("Video brightness  ", 17f))
        listOf("Dim", "Normal", "Bright").forEachIndexed { i, t ->
            val b = act.button(t) { act.prefs.edit().putInt("vbright", i).apply(); refresh() }
            brightBtns.add(b); vb.addView(b, lp(WRAP, WRAP).apply { leftMargin = act.dp(4) })
        }
        addView(vb, lp(MATCH, WRAP).apply { topMargin = act.dp(10) })
        refresh()
    }

    fun speed(): Float = act.prefs.getFloat("speed", 1f)
    private fun nudge(d: Float) { val s = speed(); act.setOffset(s, act.offsetFor(s) + d); refresh() }
    fun refreshVideo() { videoStatus.text = if (act.videoFor(song) == null) "None" else "On (muted, loops)" }
    fun refresh() {
        for (i in speedBtns.indices) speedBtns[i].setSelectedLook(abs(speed() - speeds[i] / 100f) < 0.001f, act)
        for (i in brightBtns.indices) brightBtns[i].setSelectedLook(act.prefs.getInt("vbright", 1) == i, act)
        offsetText.text = "${act.offsetFor(speed()).toInt()} ms"
        refreshVideo()
    }
}

/** Pick a difficulty and press START: the whole flow is one screen. */
class SongScreen(private val act: MainActivity, private val song: SongInfo) : Screen {
    override val root = FrameLayout(act)
    private val sets = Difficulty.values().associateWith { Simplifier.apply(song.chart, it) }
    private lateinit var options: OptionsPanel
    private lateinit var picker: PickerHost
    private lateinit var optionsHost: ScrollView
    private var sel: Difficulty = Difficulty.valueOf(act.prefs.getString("diff_${song.dir.name}", "EASY") ?: "EASY")
    private val rows = HashMap<Difficulty, LinearLayout>()
    private lateinit var startBtn: Button

    private fun colorOf(d: Difficulty) = when (d) { Difficulty.KIDS -> Ui.CYAN; Difficulty.EASY -> Ui.ACC; Difficulty.MEDIUM -> Ui.ORANGE; Difficulty.HARD -> Ui.RED }

    private fun styleRow(d: Difficulty, focused: Boolean = false) {
        val r = rows[d] ?: return
        val on = d == sel
        r.background = act.cutBg(if (on) Color.argb(255, 42, 47, 34) else Ui.PANEL,
            if (focused) Color.WHITE else if (on) Ui.ACC else Ui.LINE, if (on || focused) 2f else 1f, 10)
    }

    private fun difficultyRow(d: Difficulty): LinearLayout {
        val maxN = max(1, sets[Difficulty.HARD]!!.size)
        val n = sets[d]!!.size
        val r = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(act.dp(18), 0, act.dp(18), 0)
            isFocusable = true; isClickable = true
        }
        val best = act.bestFor(song, d)
        val name = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        name.addView(act.label(d.label, 22f, Ui.TEXT, true))
        name.addView(act.label(d.blurb, 11f, Ui.DIM))
        r.addView(name, lp(act.dp(190), WRAP))
        val bar = object : View(act) {
            val p = Paint()
            override fun onDraw(c: Canvas) {
                val y = height / 2f; val t = act.dp(3).toFloat()
                p.color = Color.argb(70, 0, 0, 0); c.drawRect(0f, y - t, width.toFloat(), y + t, p)
                p.color = colorOf(d); c.drawRect(0f, y - t, width * (n.toFloat() / maxN).coerceIn(0.08f, 1f), y + t, p)
            }
        }
        r.addView(bar, lp(0, act.dp(24), 1f).apply { leftMargin = act.dp(8); rightMargin = act.dp(12) })
        val right = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        right.addView(act.label("$n NOTES", 11f, Ui.DIM))
        if (best >= 0f) right.addView(act.label("BEST ${best.toInt()}% ${gradeFor(best.toDouble())}", 11f, Ui.ACC))
        r.addView(right)
        r.setOnClickListener { select(d) }
        r.setOnFocusChangeListener { _, f -> styleRow(d, f); if (f) { sel = d; refreshSel() } }
        rows[d] = r
        styleRow(d)
        return r
    }

    private fun select(d: Difficulty) { sel = d; refreshSel() }
    private fun refreshSel() { for (k in rows.keys) styleRow(k, rows[k]!!.isFocused) }

    init {
        root.background = PartyDrawable()
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(act.dp(32) + act.safe(), act.dp(24) + act.safe(), act.dp(32) + act.safe(), act.dp(20) + act.safe())
        }
        val body = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }

        // hero card: record art, title, facts
        val hero = FrameLayout(act).apply { background = act.cutBg(Color.argb(255, 32, 35, 40), Ui.LINE, 1f, 18) }
        val titles = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(act.dp(22), act.dp(18), act.dp(22), 0) }
        titles.addView(act.label(if (song.chart.artist.isNotEmpty()) song.chart.artist else "Song", 12f, Ui.DIM))
        titles.addView(act.label(song.chart.title, 38f, Ui.TEXT, true))
        hero.addView(titles, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP))
        hero.addView(DiscView(act), FrameLayout.LayoutParams(act.dp(210), act.dp(210), Gravity.CENTER).apply { topMargin = act.dp(40) })
        val facts = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; setPadding(act.dp(22), 0, act.dp(22), act.dp(16)) }
        facts.addView(act.label("${song.chart.bpm.toInt()} BPM", 12f, Ui.DIM), lp(0, WRAP, 1f))
        facts.addView(act.label("${(song.chart.duration / 60).toInt()}:${"%02d".format((song.chart.duration % 60).toInt())}", 12f, Ui.DIM), lp(0, WRAP, 1f))
        facts.addView(act.label("${song.chart.notes.size} NOTES", 12f, Ui.DIM))
        hero.addView(facts, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
        body.addView(hero, lp(0, MATCH, 1f))

        // right column: scrolling difficulty rows, with the two play buttons pinned underneath so they are always visible
        val rowsCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        rowsCol.addView(act.label("Difficulty", 12f, Ui.DIM))
        for (d in Difficulty.values()) {
            rowsCol.addView(difficultyRow(d), lp(MATCH, act.dp(60)).apply { topMargin = act.dp(8) })
        }
        val rowsScroll = ScrollView(act).apply { isVerticalScrollBarEnabled = false; addView(rowsCol) }
        val right = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        right.addView(rowsScroll, lp(MATCH, 0, 1f))
        startBtn = act.button("Play with kit", true) { start(sel) }.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f * act.uiScale())
            minHeight = act.dp(60); minimumHeight = act.dp(60)
        }
        right.addView(startBtn, lp(MATCH, WRAP).apply { topMargin = act.dp(12) })
        right.addView(act.button("Play without kit") { start(sel, true) }.apply {
            minHeight = act.dp(48); minimumHeight = act.dp(48)
        }, lp(MATCH, WRAP).apply { topMargin = act.dp(8) })
        body.addView(right, lp(0, MATCH, 1f).apply { leftMargin = act.dp(24) })
        col.addView(body, lp(MATCH, 0, 1f))

        val foot = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, act.dp(14), 0, 0) }
        foot.addView(act.button("Back") { act.showLibrary() })
        foot.addView(act.button("Options") { optionsHost.visibility = View.VISIBLE }, lp(WRAP, WRAP).apply { leftMargin = act.dp(10) })
        foot.addView(View(act), lp(0, 0, 1f))
        foot.addView(act.label("Speed ${(act.prefs.getFloat("speed", 1f) * 100).toInt()}%", 12f, Ui.DIM))
        col.addView(foot)
        root.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))

        picker = PickerHost(act, root, song) { options.refreshVideo(); optionsHost.visibility = View.VISIBLE }
        options = OptionsPanel(act, song, false, { optionsHost.visibility = View.GONE; picker.open() }, {})
        val content = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(act.dp(28), act.dp(22), act.dp(28), act.dp(22))
            background = act.glassBg(26)
        }
        content.addView(act.label("Options", 26f, Ui.ACC, true))
        content.addView(options, lp(MATCH, WRAP).apply { topMargin = act.dp(12) })
        content.addView(act.button("Done", true) { optionsHost.visibility = View.GONE; startBtn.requestFocus() },
            lp(WRAP, WRAP).apply { topMargin = act.dp(16) })
        optionsHost = ScrollView(act).apply { addView(content); visibility = View.GONE }
        val w = min(act.dp(540), (act.resources.displayMetrics.widthPixels * 0.92f).toInt())
        root.addView(optionsHost, FrameLayout.LayoutParams(w, WRAP, Gravity.CENTER))
        startBtn.requestFocus()
    }

    private fun start(d: Difficulty, watch: Boolean = false) {
        act.prefs.edit().putString("diff_${song.dir.name}", d.name).apply()
        act.show(PlayScreen(act, song, d, sets[d]!!, watch))
    }

    override fun onBack() {
        if (picker.back()) return
        if (optionsHost.visibility == View.VISIBLE) optionsHost.visibility = View.GONE else act.showLibrary()
    }
    override fun destroy() { if (picker.isOpen) picker.close() }
}

class PlayScreen(
    private val act: MainActivity, private val song: SongInfo,
    private val difficulty: Difficulty, private val synthNotes: List<Note>, private val watch: Boolean = false
) : Screen {
    private var notes: List<Note> = synthNotes          // on the recording's timeline once the real recording is in use
    private var chart: Chart = song.chart
    private var usingOrig = false
    private fun wantOrig() = song.align != null && audioFile(song.dir, "original").exists() && act.prefs.getBoolean("orig", true) && act.prefs.getFloat("speed", 1f) >= 0.995f
    private var scoreCard: View? = null
    private val kitMap = KitMiniMap(act)
    private val hint = act.label("", 16f, Ui.RED, true)
    private val monitor = act.label("", 12f, Ui.DIM)
    private var kmLo = 0
    private var noMusic = false
    private val clearHint = Runnable { hint.text = "" }
    private fun say(msg: String) { hint.setTextColor(Ui.ACC); hint.text = msg; hint.removeCallbacks(clearHint); hint.postDelayed(clearHint, 4000) }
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
        dim.isClickable = true; applyDim()
        root.addView(dim, FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(gl, FrameLayout.LayoutParams(MATCH, MATCH))
        buildHud(); buildPanel(); applyVideo()
        root.addView(status, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
        Thread {
            try {
                // Songs imported from MIDI may have no audio (click only) and never have a separate drum stem.
                val al = song.align
                val orig = wantOrig() && al != null
                val bf = if (orig) audioFile(song.dir, "original") else audioFile(song.dir, "backing")
                val df = audioFile(song.dir, "drums")
                noMusic = !bf.exists()
                val b = if (bf.exists()) Decoder.decode(bf.path, song.chart.frames) else Pcm(ShortArray(song.chart.frames * 2), song.chart.frames)
                val d = if (df.exists() && !orig) Decoder.decode(df.path, song.chart.frames) else Pcm(ShortArray(b.frames * 2), b.frames)
                var ch = song.chart
                if (orig && al != null) {
                    // the chart moves onto the recording's timeline: each drum hit where it really happens, beats and length to match
                    notes = synthNotes.map { Note(al.hit(it), it.lane) }.sortedBy { it.t }
                    ch = Chart(ch.title, ch.artist, max(al.time(ch.duration), b.frames / AudioEngine.SR.toDouble()), b.frames, ch.bpm,
                        DoubleArray(ch.beats.size) { al.time(ch.beats[it]) }, ch.beatDown, notes)
                    usingOrig = true
                } else usingOrig = false
                chart = ch
                val eng = AudioEngine(b.data, d.data, min(b.frames, d.frames), ch.beats, ch.beatDown)
                act.runOnUiThread {
                    val s = Session(ch, eng, notes); session = s; renderer.session = s
                    status.visibility = View.GONE
                    begin()                                   // no "Start" button: you are playing
                }
            } catch (t: Throwable) {
                act.runOnUiThread { status.text = "Couldn't load this song (${t.message}). Try importing it again." }
            }
        }.start()
    }

    private fun applyDim() {
        val a = when (act.prefs.getInt("vbright", 1)) { 0 -> 200; 2 -> 70; else -> 130 }
        dim.setBackgroundColor(Color.argb(a, 8, 9, 12))
    }

    private fun applyVideo() {
        val id = videoId
        if (id == null) {
            video.blank(); video.visibility = View.GONE; dim.visibility = View.GONE
            renderer.backdropAlpha = 1f
        } else {
            video.visibility = View.VISIBLE; dim.visibility = View.VISIBLE
            renderer.backdropAlpha = 0.72f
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
            background = act.glassBg(22)
        }
        val nums = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        nums.addView(pct); nums.addView(pts)
        card.addView(nums)
        card.addView(grade, lp(WRAP, WRAP).apply { leftMargin = act.dp(16) })
        scoreCard = card
        if (watch) card.visibility = View.GONE
        root.addView(card, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.START)
            .apply { setMargins(act.dp(24) + act.safe(), act.dp(32) + act.safe(), 0, 0) })

        // combo, top centre
        val cb = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        cb.addView(combo); cb.addView(comboSub)
        root.addView(cb, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
            .apply { setMargins(0, act.dp(24) + act.safe(), 0, 0) })

        // kit map, bottom left: pads in lane colours, lit when their note arrives
        val side = min(act.dp(230), (act.resources.displayMetrics.heightPixels * 0.42f).toInt())
        root.addView(kitMap, FrameLayout.LayoutParams(side, side, Gravity.BOTTOM or Gravity.START)
            .apply { setMargins(act.dp(20) + act.safe(), 0, 0, act.dp(28) + act.safe()) })

        root.addView(hint, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
            .apply { setMargins(0, 0, 0, act.dp(36) + act.safe()) })

        root.addView(monitor, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.START)
            .apply { setMargins(act.dp(24) + act.safe(), 0, 0, act.dp(8) + act.safe()) })

        // judgement, right
        val right = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        right.addView(judge)
        root.addView(right, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.END)
            .apply { setMargins(0, act.dp(108) + act.safe(), act.dp(28) + act.safe(), 0) })

        root.addView(bar, FrameLayout.LayoutParams(MATCH, act.dp(12), Gravity.TOP)
            .apply { setMargins(act.dp(16) + act.safe(), act.dp(6) + act.safe(), act.dp(16) + act.safe(), 0) })
        root.addView(act.button("II") { pausePressed() }, FrameLayout.LayoutParams(act.dp(70), act.dp(56), Gravity.TOP or Gravity.END)
            .apply { setMargins(0, act.dp(32) + act.safe(), act.dp(20) + act.safe(), 0) })
    }

    /** The pause menu. */
    private fun buildPanel() {
        picker = PickerHost(act, root, song) { videoId = act.videoFor(song); applyVideo(); options.refreshVideo(); panelHost.visibility = View.VISIBLE }
        options = OptionsPanel(act, song, true, { panelHost.visibility = View.GONE; picker.open() }, { videoId = null; applyVideo() })
        val content = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(act.dp(28), act.dp(22), act.dp(28), act.dp(22))
            background = act.glassBg(26)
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
        if (song.align != null && wantOrig() != usingOrig) {      // speed or the recording switch changed: reload with the right audio
            s.engine.stop(); act.hitListener = null; handler.removeCallbacksAndMessages(null)
            act.show(PlayScreen(act, song, difficulty, synthNotes, watch)); return
        }
        panelHost.visibility = View.GONE
        options.refresh(); applyDim()
        s.engine.speed = options.speed()
        s.engine.drumsOn = act.prefs.getBoolean("drums", false) && (difficulty == Difficulty.HARD || watch)
        s.engine.metronome = act.prefs.getBoolean("metro", false) || noMusic     // MIDI-only songs: the click is all there is
        s.offsetMs = act.offsetFor(options.speed())
        val resume = started
        if (!resume) { s.scoring = Scoring(notes, difficulty.leniency); lastCombo = 0; shownNs = 0L; combo.text = ""; comboSub.text = "" }
        kmLo = 0
        // a long drum-free intro is skipped: start a few bars before the first note
        val firstNote = notes.firstOrNull()?.t ?: 0.0
        val skip = if (firstNote > 12.0) firstNote - 5.0 else 0.0
        val from = if (resume) max(0.0, s.pausedClock - 1.0) else skip
        if (!resume && skip > 0) say("Skipped ${skip.toInt()} s of intro with no drums.")
        else if (!resume && usingOrig) say("Playing the real recording")
        s.engine.start(from, if (resume) 0.0 else 60.0 / chart.bpm)
        s.speed = s.engine.effSpeed
        s.running = true; started = true
        if (!watch) act.hitListener = { lane, note, nanos ->
            if (lane < 0 && s.running) hint.post {
                hint.setTextColor(Ui.RED); hint.text = "Pad sent note $note, which isn't mapped to a drum. Run Kit setup."
                hint.removeCallbacks(clearHint); hint.postDelayed(clearHint, 2500)
            }
            if (lane >= 0 && s.running) {
                val t = s.engine.songTimeAt(nanos) - s.offsetMs / 1000.0 * s.speed
                val near = s.scoring.nearestMs(lane, t, s.speed.toDouble())
                val q = s.scoring.onHit(lane, t, s.speed.toDouble())
                monitor.post {
                    monitor.text = "Last hit: ${Lane.NAMES[lane]} (note $note)  -  " + when {
                        near == null -> "no ${Lane.NAMES[lane].lowercase()} note near that moment"
                        q > 0 -> "scored (${if (near >= 0) near else -near} ms ${if (near >= 0) "late" else "early"})"
                        else -> "missed by ${if (near >= 0) near else -near} ms ${if (near >= 0) "late" else "early"}"
                    }
                }
                s.flash(lane, nanos, if (q > 0) q else 1)
                kitMap.post { kitMap.hit(lane) }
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
            run {
                var mask = 0
                while (kmLo < notes.size && notes[kmLo].t < t - 0.10) kmLo++
                var k = kmLo
                while (k < notes.size && notes[k].t <= t + 0.18) { mask = mask or (1 shl notes[k].lane); k++ }
                kitMap.setLit(mask)
            }
            val sc = s.scoring
            if (!watch) sc.update(t, s.speed.toDouble())     // playing without a kit: nothing is scored or missed
            val p = sc.percentSoFar()
            val g = sc.grade(p)
            pct.text = "${p.toInt()}%"; grade.text = g; grade.setTextColor(Ui.gradeColor(g))
            pts.text = "${(sc.earned * 100).toInt()} / ${(sc.maxScore * 100).toInt()}"
            bar.value = (t / chart.duration).coerceIn(0.0, 1.0).toFloat()

            val ns = sc.lastNs
            if (!watch && (System.nanoTime() - ns) < 450_000_000L) {
                when (sc.lastQ) {
                    3 -> { judge.text = "PERFECT!"; judge.setTextColor(Ui.YELLOW) }
                    2 -> { judge.text = "GREAT"; judge.setTextColor(Ui.LIME) }
                    1 -> { judge.text = "GOOD"; judge.setTextColor(Ui.CYAN) }
                    else -> { judge.text = "MISS"; judge.setTextColor(Ui.RED) }
                }
                if (ns != shownNs) { shownNs = ns; judge.pop(if (sc.lastQ == 3) 1.6f else 1.35f) }
            } else judge.text = ""

            val c = if (watch) 0 else sc.combo
            if (c != lastCombo) {
                if (c >= 3) {
                    combo.text = "$c"; comboSub.text = "IN A ROW"
                    val tierUp = comboColor(c) != comboColor(lastCombo) && c > lastCombo
                    combo.setTextColor(comboColor(c))
                    if (c > lastCombo) combo.pop(if (tierUp) 1.7f else 1.22f)
                } else { combo.text = ""; comboSub.text = "" }
                lastCombo = c
            }
            if (t > chart.duration + 1.5) { finish(); return }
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
        if (watch) { act.showSong(song); return }
        val sc = s.scoring; val p = sc.percentTotal()
        val g = sc.grade(p)
        val gc = Ui.gradeColor(g)
        val improved = act.saveBest(song, difficulty, p.toFloat())
        val nStars = when { p >= 90 -> 3; p >= 75 -> 2; p >= 50 -> 1; else -> 0 }

        val box = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(act.dp(40), act.dp(22), act.dp(40), act.dp(22))
            background = act.cutBg(Color.argb(245, 28, 30, 35), gc, 2f, 18)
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
        chips.addView(act.chip("Missed ${sc.miss}", Ui.RED), lp(WRAP, WRAP).apply { leftMargin = act.dp(6) })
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
