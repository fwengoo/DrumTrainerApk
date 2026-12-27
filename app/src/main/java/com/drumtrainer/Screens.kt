package com.drumtrainer

import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class LibraryScreen(private val act: MainActivity) : Screen {
    override val root = LinearLayout(act)
    private var syncKitRef: (() -> Unit)? = null

    private val palettes = arrayOf(
        Pair(Ui.PINK, Color.parseColor("#FF9A3D")), Pair(Ui.CYAN, Ui.PURPLE),
        Pair(Ui.LIME, Color.parseColor("#14C8A0")), Pair(Ui.YELLOW, Color.parseColor("#FF5F6D")),
        Pair(Ui.PURPLE, Ui.PINK)
    )

    init {
        root.orientation = LinearLayout.VERTICAL
        root.background = PartyDrawable()
        root.setPadding(act.dp(32) + act.safe(), act.dp(20) + act.safe(), act.dp(32) + act.safe(), act.dp(20) + act.safe())
        val head = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(act.logo("DRUM TRAINER", 36f), lp(0, WRAP, 1f))
        val kit = act.chip("", Ui.PINK).also { it.showKit(act.midi.connected, act.midi.status) }
        head.addView(kit)
        root.addView(head)
        act.midi.onStatus = { s -> act.runOnUiThread { kit.showKit(act.midi.connected, s); syncKitRef?.invoke() } }

        val songs = Library.list(act)
        if (songs.isEmpty()) {
            val empty = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                setPadding(act.dp(30), act.dp(30), act.dp(30), act.dp(30))
                background = act.glassBg(24)
            }
            empty.addView(act.label("No songs yet", 30f, Ui.YELLOW, true))
            empty.addView(act.label("Tap Search Songsterr, find a song, and export it (MIDI, plus MP3 or WAV if you want the music). Tap Search Songsterr to do all of that inside this app. Songs are saved here, so you only import once.",
                17f, Ui.DIM).apply { gravity = Gravity.CENTER; setPadding(0, act.dp(10), 0, 0) })
            root.addView(empty, lp(MATCH, 0, 1f).apply { topMargin = act.dp(18) })
        } else {
            val list = ListView(act)
            list.divider = ColorDrawable(Color.TRANSPARENT)
            list.dividerHeight = act.dp(12)
            list.isVerticalScrollBarEnabled = false
            list.overScrollMode = View.OVER_SCROLL_NEVER
            list.selector = act.cutBg(Color.TRANSPARENT, Ui.ACC, 2f, 14)
            list.setDrawSelectorOnTop(true)
            list.adapter = object : BaseAdapter() {
                override fun getCount() = songs.size
                override fun getItem(p: Int) = songs[p]
                override fun getItemId(p: Int) = p.toLong()
                override fun getView(p: Int, v: View?, parent: ViewGroup): View {
                    val s = songs[p]
                    val row = LinearLayout(act).apply {
                        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                        setPadding(act.dp(14), act.dp(12), act.dp(20), act.dp(12))
                        background = act.glassBg(20)
                    }
                    val pal = palettes[Math.abs(s.chart.title.hashCode()) % palettes.size]
                    val art = TextView(act).apply {
                        text = "\u266A"; gravity = Gravity.CENTER
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 34f * act.uiScale())
                        setTextColor(Ui.ACC); typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
                        background = act.cutBg(Ui.PANEL2, Ui.LINE, 1f, 10)
                    }
                    row.addView(art, lp(act.dp(76), act.dp(76)))
                    val mid = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(act.dp(16), 0, act.dp(8), 0) }
                    mid.addView(act.label(s.chart.title, 22f, Ui.TEXT, true))
                    if (s.chart.artist.isNotEmpty()) mid.addView(act.label(s.chart.artist, 14f, Ui.DIM))
                    val chips = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, act.dp(6), 0, 0) }
                    chips.addView(act.chip("${s.chart.bpm.toInt()} BPM", Ui.CYAN))
                    chips.addView(act.chip("${s.chart.notes.size} notes", Ui.YELLOW), lp(WRAP, WRAP).apply { leftMargin = act.dp(8) })
                    mid.addView(chips)
                    row.addView(mid, lp(0, WRAP, 1f))
                    val best = act.bestOverall(s)
                    val badge = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
                    if (best >= 0f) {
                        val g = gradeFor(best.toDouble())
                        badge.addView(act.label(g, 38f, Ui.gradeColor(g), true))
                        badge.addView(act.label("best ${best.toInt()}%", 12f, Ui.DIM))
                    } else {
                        badge.addView(act.chip("NEW", Ui.ACC))
                    }
                    row.addView(badge)
                    return row
                }
            }
            list.setOnItemClickListener { _, _, p, _ -> act.openSong(songs[p]) }
            list.setOnItemLongClickListener { _, _, p, _ ->
                AlertDialog.Builder(act).setMessage("Delete \"${songs[p].chart.title}\"?")
                    .setPositiveButton("Delete") { _, _ -> Library.delete(songs[p]); act.showLibrary() }
                    .setNegativeButton("Cancel", null).show()
                true
            }
            root.addView(list, lp(MATCH, 0, 1f).apply { topMargin = act.dp(16) })
        }
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, act.dp(14), 0, 0) }
        row.addView(act.button("Search Songsterr", songs.isEmpty()) { act.show(SongsterrScreen(act)) })
        row.addView(act.button("Pick files") { act.pickFiles() }, lp(WRAP, WRAP).apply { leftMargin = act.dp(12) })
        // Kit setup and timing only make sense with a kit plugged in, so they only appear then.
        val kitBtns = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        kitBtns.addView(act.button(if (act.kitDone) "Kit setup" else "Set up my kit (do this first)", !act.kitDone) { act.showKitSetup() },
            lp(WRAP, WRAP).apply { leftMargin = act.dp(12) })
        kitBtns.addView(act.button(if (act.calibrated) "Timing" else "Timing (do this second)", act.kitDone && !act.calibrated) { act.showCalibration() },
            lp(WRAP, WRAP).apply { leftMargin = act.dp(12) })
        row.addView(kitBtns)
        val plug = act.label("Plug in your drum kit to set it up", 14f, Ui.DIM).apply { setPadding(act.dp(16), 0, 0, 0) }
        row.addView(plug, lp(WRAP, WRAP).apply { gravity = Gravity.CENTER_VERTICAL })
        fun syncKit() {
            val on = act.midi.connected
            kitBtns.visibility = if (on) View.VISIBLE else View.GONE
            plug.visibility = if (on) View.GONE else View.VISIBLE
        }
        syncKit(); syncKitRef = ::syncKit
        root.addView(row)
    }

    override fun onBack() { act.finish() }
    override fun destroy() { act.midi.onStatus = null }
}

/** Letter grade for a percentage (same bands as Scoring.grade). */
fun gradeFor(p: Double) = when { p >= 95 -> "S"; p >= 90 -> "A"; p >= 80 -> "B"; p >= 70 -> "C"; p >= 60 -> "D"; else -> "F" }

class CalibrationScreen(private val act: MainActivity, private val onDone: (() -> Unit)? = null) : Screen {
    override val root = LinearLayout(act)
    private val handler = Handler(Looper.getMainLooper())
    private val clicks = DoubleArray(20) { 2.4 + 0.6 * it }
    private var engine: AudioEngine? = null
    private val hits = ArrayList<Double>()
    private val lastHit = act.label("Hit any pad to check it is detected.", 22f, Ui.TEXT, true)
    private val info = act.label("", 15f, Ui.DIM)
    private val offsetLabel = act.label("", 18f, Ui.ORANGE, true)
    private val kit = act.chip("", Ui.PINK).also { it.showKit(act.midi.connected, act.midi.status) }
    private lateinit var go: Button
    private var offset = act.offsetFor(1f)

    init {
        root.orientation = LinearLayout.VERTICAL
        root.background = PartyDrawable()
        root.setPadding(act.dp(32) + act.safe(), act.dp(20) + act.safe(), act.dp(32) + act.safe(), act.dp(20) + act.safe())
        root.addView(act.label("Kit check & timing", 28f, Ui.TEXT, true))
        root.addView(kit, lp(WRAP, WRAP).apply { topMargin = act.dp(6) })
        root.addView(lastHit, lp(WRAP, WRAP).apply { topMargin = act.dp(24) })
        root.addView(info, lp(WRAP, WRAP).apply { topMargin = act.dp(8) })
        info.text = "To set your timing: press Start, then hit any pad exactly on each click (20 clicks)."
        root.addView(offsetLabel, lp(WRAP, WRAP).apply { topMargin = act.dp(20) })
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, act.dp(20), 0, 0) }
        go = act.button("Start", true) { startCal() }
        row.addView(go)
        row.addView(act.button("Back") { act.showLibrary() }, lp(WRAP, WRAP).apply { leftMargin = act.dp(12) })
        root.addView(row)
        showOffset()
        act.midi.onStatus = { s -> act.runOnUiThread { kit.showKit(act.midi.connected, s) } }
        act.hitListener = { lane, note, nanos ->
            val e = engine
            if (e != null) synchronized(hits) { hits.add(e.songTimeAt(nanos)) }
            act.runOnUiThread {
                lastHit.text = if (lane >= 0) "${Lane.NAMES[lane]}  (note $note)" else "Note $note is not mapped to a lane"
                lastHit.setTextColor(if (lane >= 0) Ui.GREEN else Ui.RED)
            }
        }
    }

    private fun showOffset() { offsetLabel.text = if (act.calibrated) "Your timing offset: ${offset.toInt()} ms" else "Timing not set yet" }

    private fun startCal() {
        if (!act.midi.connected) {
            info.text = "No kit connected. Plug the Nitro Pro into the tablet, then press Start."
            return
        }
        synchronized(hits) { hits.clear() }
        val n = AudioEngine.SR * 30
        val e = AudioEngine(ShortArray(n * 2), ShortArray(n * 2), n, clicks, BooleanArray(clicks.size) { it % 4 == 0 })
        e.metronome = true
        engine = e
        go.isEnabled = false
        info.text = "Hit any pad on every click..."
        e.start(0.0, 0.0)
        handler.post(object : Runnable {
            override fun run() {
                val en = engine ?: return
                if (en.songTimeAt(System.nanoTime()) > clicks.last() + 1.0) { finishCal(); return }
                handler.postDelayed(this, 100)
            }
        })
    }

    private fun finishCal() {
        engine?.stop(); engine = null
        go.isEnabled = true
        val d = synchronized(hits) {
            hits.mapNotNull { h -> clicks.minByOrNull { abs(it - h) }?.let { c -> (h - c) * 1000.0 } }.filter { abs(it) < 300 }
        }.sorted()
        if (d.isEmpty()) { info.text = "No hits were heard from the kit. Check the cable, then try again."; return }
        if (d.size < 8) { info.text = "Only ${d.size} hits were heard. Try again and hit on every click."; return }
        offset = d[d.size / 2].toFloat()
        act.setOffset(1f, offset)
        act.prefs.edit().putBoolean("cal_done", true).apply()
        info.text = if (onDone != null) "Done. Opening your song..." else "Done. The game now compensates for your phone's audio delay and your pad response."
        showOffset()
        onDone?.let { cb -> handler.postDelayed({ cb() }, 1200) }
    }

    override fun onBack() { act.showLibrary() }
    override fun onPause() { engine?.stop(); engine = null; go.isEnabled = true }
    override fun destroy() { handler.removeCallbacksAndMessages(null); engine?.stop(); act.hitListener = null; act.midi.onStatus = null }
}

