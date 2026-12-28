package com.drumtrainer

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.Toast

class MainActivity : Activity() {
    lateinit var midi: MidiInput
    @Volatile var hitListener: ((lane: Int, note: Int, nanos: Long) -> Unit)? = null
    private var screen: Screen? = null
    val prefs by lazy { getSharedPreferences("drum", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Kit.load(this)
        Library.installSample(this)
        midi = MidiInput(this) { note, _, nanos -> hitListener?.invoke(Kit.laneFor(note), note, nanos) }
        midi.start()
        showLibrary()
    }

    fun show(s: Screen) {
        screen?.destroy(); screen = s
        setContentView(s.root); immersive()
    }

    fun showLibrary() = show(LibraryScreen(this))
    fun showKitSetup() = show(KitSetupScreen(this))
    fun showCalibration() = show(CalibrationScreen(this))
    fun showSong(song: SongInfo) = show(SongScreen(this, song))
    /** Song tapped: straight to difficulty choice. */
    fun openSong(song: SongInfo) = showSong(song)      // setup is optional: Kit setup / Timing live on the song list

    private fun immersive() {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
    }

    fun bestFor(song: SongInfo, d: Difficulty): Float = prefs.getFloat("best_${song.dir.name}_${d.name}", -1f)
    fun bestOverall(song: SongInfo): Float = Difficulty.values().reversed().map { bestFor(song, it) }.firstOrNull { it >= 0f } ?: -1f
    /** Stores the score if it beats the old one. Returns true only when it beat a previous best (not on a first play). */
    fun saveBest(song: SongInfo, d: Difficulty, pct: Float): Boolean {
        val key = "best_${song.dir.name}_${d.name}"
        val old = prefs.getFloat(key, -1f)
        if (pct > old) prefs.edit().putFloat(key, pct).apply()
        return old >= 0f && pct > old
    }
    val kitDone get() = prefs.getBoolean("kit_done_v2", false)
    fun videoFor(song: SongInfo): String? = prefs.getString("vid_${song.dir.name}", null)
    fun setVideo(song: SongInfo, id: String?) { prefs.edit().apply { if (id == null) remove("vid_${song.dir.name}") else putString("vid_${song.dir.name}", id) }.apply() }
    val calibrated get() = prefs.getBoolean("cal_done", false)
    fun offsetFor(speed: Float): Float = prefs.getFloat("off_${(speed * 100).toInt()}", prefs.getFloat("off_100", 0f))
    fun setOffset(speed: Float, ms: Float) { prefs.edit().putFloat("off_${(speed * 100).toInt()}", ms).apply() }

    fun pickFiles() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        @Suppress("DEPRECATION") startActivityForResult(i, 42)
    }

    private var recordingFor: SongInfo? = null
    /** Asks for the real recording (an MP3 or similar) of a song that is already in the library, then lines it up with the notes. */
    fun pickRecording(song: SongInfo) {
        recordingFor = song
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "audio/*" }
        @Suppress("DEPRECATION") startActivityForResult(i, 43)
    }

    @Suppress("DEPRECATION")
    private fun progressBox(): android.app.ProgressDialog =
        android.app.ProgressDialog(this).apply {
            setProgressStyle(android.app.ProgressDialog.STYLE_HORIZONTAL); max = 100; setCancelable(false); setMessage("Working..."); show()
        }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return
        if (requestCode == 43) {
            val song = recordingFor ?: return
            val uri = data.data ?: return
            val box = progressBox()
            Thread {
                val e = SongAlign.addRecording(this, song.dir, uri) { msg, p -> runOnUiThread { box.setMessage(msg); box.progress = (p * 100).toInt() } }
                runOnUiThread {
                    box.dismiss()
                    if (e != null) Toast.makeText(this, e, Toast.LENGTH_LONG).show()
                    else Library.load(song.dir)?.let { showSong(it); Toast.makeText(this, "Recording matched to the notes", Toast.LENGTH_LONG).show() }
                }
            }.start()
            return
        }
        if (requestCode != 42) return
        val uris = ArrayList<android.net.Uri>()
        data.clipData?.let { for (k in 0 until it.itemCount) uris.add(it.getItemAt(k).uri) }
        data.data?.let { uris.add(it) }
        val named = uris.map { it to SongImport.displayName(this, it) }
        val midi = named.firstOrNull { SongImport.isMidi(it.second) }
        val audios = named.filter { SongImport.isAudio(it.second) }.map { it.first }
        val box = if (midi != null && audios.size >= 2) progressBox() else null
        Thread {
            var ok = 0; var err: String? = null; var note = ""
            if (midi != null) {
                // MIDI (e.g. a Songsterr export) plus, optionally, one or two audio files picked at the same time
                val e = SongImport.importMidi(this, midi.first, audios) { msg, p -> runOnUiThread { box?.setMessage(msg); box?.progress = (p * 100).toInt() } }
                if (e == null) {
                    ok++
                    if (audios.isEmpty()) note = " (no audio picked: you will hear a click track only)"
                    else if (audios.size >= 2) note = " (real recording matched to the notes)"
                } else err = e
            }
            if (midi == null && audios.isNotEmpty())
                err = "That's only audio. Pick the MIDI file at the same time (select both in one go)."
            for ((u, n) in named) if (!SongImport.isMidi(n) && !SongImport.isAudio(n)) { val e = Library.importZip(this, u); if (e == null) ok++ else err = e }
            runOnUiThread {
                box?.dismiss()
                Toast.makeText(this, if (err != null && ok == 0) err else "Imported $ok song(s)$note", Toast.LENGTH_LONG).show()
                if (screen is LibraryScreen) showLibrary()
            }
        }.start()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { screen?.onBack() ?: super.onBackPressed() }
    override fun onPause() { super.onPause(); screen?.onPause() }
    override fun onResume() { super.onResume(); immersive(); screen?.onResume() }
    override fun onDestroy() { screen?.destroy(); midi.stop(); super.onDestroy() }
}
