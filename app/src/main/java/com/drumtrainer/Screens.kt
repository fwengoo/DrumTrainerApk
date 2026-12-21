package com.drumtrainer

import android.app.AlertDialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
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

    init {
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Ui.BG)
        root.setPadding(act.dp(32) + act.safe(), act.dp(20) + act.safe(), act.dp(32) + act.safe(), act.dp(20) + act.safe())
        val head = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(act.label("Drum Trainer", 30f, Ui.TEXT, true), lp(0, WRAP, 1f))
        val kit = act.label(act.midi.status, 14f, if (act.midi.connected) Ui.GREEN else Ui.RED)
        head.addView(kit)
        root.addView(head)
        act.midi.onStatus = { s -> act.runOnUiThread { kit.text = s; kit.setTextColor(if (act.midi.connected) Ui.GREEN else Ui.RED) } }

        val songs = Library.list(act)
        if (songs.isEmpty()) {
            root.addView(act.label(
                "No songs yet.\n\nMake one on your PC with Drum Chart Maker, copy the .drumsong file to this phone, then tap Import.",
                17f, Ui.DIM).apply { setPadding(0, act.dp(40), 0, 0) }, lp(MATCH, 0, 1f))
        } else {
            val list = ListView(act)
            list.divider = null
            list.selector = ColorDrawable(Color.argb(70, 255, 140, 26))
            list.setDrawSelectorOnTop(true)
            list.adapter = object : BaseAdapter() {
                override fun getCount() = songs.size
                override fun getItem(p: Int) = songs[p]
                override fun getItemId(p: Int) = p.toLong()
                override fun getView(p: Int, v: View?, parent: ViewGroup): View {
                    val s = songs[p]
                    return LinearLayout(act).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(act.dp(16), act.dp(12), act.dp(16), act.dp(12))
                        setBackgroundColor(if (p % 2 == 0) Ui.PANEL else Ui.BG)
                        addView(act.label(s.chart.title, 20f, Ui.TEXT, true))
                        addView(act.label(
                            (if (s.chart.artist.isNotEmpty()) s.chart.artist + "   " else "") +
                                "${s.chart.bpm.toInt()} BPM   ${s.chart.notes.size} notes", 13f, Ui.DIM))
                    }
                }
            }
            list.setOnItemClickListener { _, _, p, _ -> act.openSong(songs[p]) }
            list.setOnItemLongClickListener { _, _, p, _ ->
                AlertDialog.Builder(act).setMessage("Delete \"${songs[p].chart.title}\"?")
                    .setPositiveButton("Delete") { _, _ -> Library.delete(songs[p]); act.showLibrary() }
                    .setNegativeButton("Cancel", null).show()
                true
            }
            root.addView(list, lp(MATCH, 0, 1f).apply { topMargin = act.dp(14) })
        }
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, act.dp(12), 0, 0) }
        row.addView(act.button("Import songs", songs.isEmpty()) { act.pickFiles() })
        row.addView(act.button(if (act.kitDone) "Kit setup" else "Set up my kit (do this first)", !act.kitDone) { act.showKitSetup() },
            lp(WRAP, WRAP).apply { leftMargin = act.dp(12) })
        row.addView(act.button(if (act.calibrated) "Timing" else "Timing (do this second)", act.kitDone && !act.calibrated) { act.showCalibration() },
            lp(WRAP, WRAP).apply { leftMargin = act.dp(12) })
        root.addView(row)
    }

    override fun onBack() { act.finish() }
    override fun destroy() { act.midi.onStatus = null }
}

class CalibrationScreen(private val act: MainActivity, private val onDone: (() -> Unit)? = null) : Screen {
    override val root = LinearLayout(act)
    private val handler = Handler(Looper.getMainLooper())
    private val clicks = DoubleArray(20) { 2.4 + 0.6 * it }
    private var engine: AudioEngine? = null
    private val hits = ArrayList<Double>()
    private val lastHit = act.label("Hit any pad to check it is detected.", 22f, Ui.TEXT, true)
    private val info = act.label("", 15f, Ui.DIM)
    private val offsetLabel = act.label("", 18f, Ui.ORANGE, true)
    private val kit = act.label(act.midi.status, 14f, if (act.midi.connected) Ui.GREEN else Ui.RED)
    private lateinit var go: Button
    private var offset = act.offsetFor(1f)

    init {
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Ui.BG)
        root.setPadding(act.dp(32) + act.safe(), act.dp(20) + act.safe(), act.dp(32) + act.safe(), act.dp(20) + act.safe())
        root.addView(act.label("Kit check & timing", 28f, Ui.TEXT, true))
        root.addView(kit)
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
        act.midi.onStatus = { s -> act.runOnUiThread { kit.text = s; kit.setTextColor(if (act.midi.connected) Ui.GREEN else Ui.RED) } }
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

