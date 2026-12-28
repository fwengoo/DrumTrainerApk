package com.drumtrainer

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.max
import kotlin.math.min

/** Where each drum hit really happens in the real recording (see AlignCore and docs/ALIGNMENT.md). */
class AlignData(val step: Double, private val map: DoubleArray, private val hits: HashMap<Long, Double>, val matched: Double, val offsetMs: Double) {
    /** recording time for a time on the chart's own timeline (beats, anything that isn't a drum hit) */
    fun time(t: Double): Double {
        val p = t / step
        if (p <= 0) return map[0] + p * step
        if (p >= map.size - 1) return map[map.size - 1] + (t - (map.size - 1) * step)
        val i = p.toInt(); val f = p - i
        return map[i] + f * (map[i + 1] - map[i])
    }
    /** recording time of one drum hit, measured individually */
    fun hit(n: Note): Double = hits[key(n.t, n.lane)] ?: time(n.t)

    companion object {
        fun key(t: Double, lane: Int): Long = Math.round(t * 1000.0) * 8 + lane
        fun load(dir: File): AlignData? {
            val f = File(dir, "align.json")
            if (!f.exists() || !audioFile(dir, "original").exists()) return null
            return try {
                val o = JSONObject(f.readText())
                val m = o.getJSONArray("map"); val map = DoubleArray(m.length()) { m.getDouble(it) }
                val n = o.getJSONArray("notes"); val hits = HashMap<Long, Double>(n.length() * 2)
                for (i in 0 until n.length()) { val a = n.getJSONArray(i); hits[key(a.getDouble(0), a.getInt(1))] = a.getDouble(2) }
                AlignData(o.getDouble("step"), map, hits, o.optDouble("matched", 0.0), o.optDouble("offsetMs", 0.0))
            } catch (e: Exception) { null }
        }
    }
}

object SongAlign {
    /** how well an audio file's onsets sit on the chart's drum hits (Songsterr's own render scores far higher than a real recording) */
    fun fit(p: Pcm, notes: List<Note>): Double {
        if (notes.isEmpty()) return 0.0
        val t0 = max(0.0, notes.first().t - 1.0)
        val a = (t0 * AudioEngine.SR).toInt()
        val b = min(p.frames, ((t0 + 60.0) * AudioEngine.SR).toInt())
        if (b - a < AudioEngine.SR) return 0.0
        val seg = p.data.copyOfRange(a * 2, b * 2)
        val ts = notes.filter { it.t >= t0 && it.t < t0 + 59.0 }.map { it.t - t0 }.toDoubleArray()
        return AlignCore.drumFit(seg, b - a, ts)
    }

    /** Aligns [org] to the chart using [ref] (the audio that matches the MIDI exactly) and writes align.json into [dir]. */
    fun compute(dir: File, chart: Chart, ref: Pcm, org: Pcm, progress: (Float) -> Unit) {
        val t = DoubleArray(chart.notes.size) { chart.notes[it].t }
        val l = IntArray(chart.notes.size) { chart.notes[it].lane }
        val r = AlignCore.align(ref.data, ref.frames, org.data, org.frames, t, l, AlignCore.Progress { progress(it) })
        val map = JSONArray(); for (v in r.map) map.put(Math.round(v * 1000.0) / 1000.0)
        val notes = JSONArray()
        for (i in t.indices) notes.put(JSONArray().put(t[i]).put(l[i]).put(Math.round(r.noteOrig[i] * 10000.0) / 10000.0))
        File(dir, "align.json").writeText(JSONObject().apply {
            put("version", 1); put("step", r.step); put("matched", r.matched); put("offsetMs", r.meanOffsetMs)
            put("origFrames", org.frames); put("map", map); put("notes", notes)
        }.toString())
    }

    /** Adds a real recording to a song that is already in the library. Returns null on success or a message. */
    fun addRecording(ctx: Context, dir: File, uri: Uri, progress: (String, Float) -> Unit): String? {
        return try {
            val chart = Chart.parse(File(dir, "chart.json").readText())
            val ref = audioFile(dir, "backing")
            if (!ref.exists()) return "This song has no audio from Songsterr to line the recording up with. Import it again with the MIDI and Songsterr's WAV."
            val ext = SongImport.displayName(ctx, uri).substringAfterLast('.', "mp3").lowercase()
            val tmp = File(dir, "original_new.$ext")
            (ctx.contentResolver.openInputStream(uri) ?: return "Couldn't open the recording.").use { i -> tmp.outputStream().use { i.copyTo(it) } }
            progress("Reading the audio...", 0.02f)
            val a = Decoder.decode(ref.path, chart.frames)
            val b = Decoder.decode(tmp.path, chart.frames)
            progress("Matching every drum hit to the recording...", 0.1f)
            compute(dir, chart, a, b) { progress("Matching every drum hit to the recording...", 0.1f + 0.9f * it) }
            for (e in arrayOf("ogg", "wav", "mp3", "m4a", "flac", "aac")) File(dir, "original.$e").delete()
            tmp.renameTo(File(dir, "original.$ext"))
            null
        } catch (e: Throwable) { "Couldn't match the recording: ${e.message}" }
    }
}
