package com.drumtrainer

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.max
import kotlin.math.min

/** Turns the drum part of a Standard MIDI file (e.g. a Songsterr export) into a chart. */
object MidiChart {
    /** General MIDI drum note -> lane. Hi-hat pedal (44) and percussion are left out: they have no pad. */
    private val lanes = HashMap<Int, Int>().apply {
        for (n in intArrayOf(35, 36)) put(n, 0)
        for (n in intArrayOf(37, 38, 39, 40)) put(n, 1)
        for (n in intArrayOf(22, 26, 42, 46)) put(n, 2)
        for (n in intArrayOf(48, 50)) put(n, 3)
        for (n in intArrayOf(45, 47)) put(n, 4)
        for (n in intArrayOf(41, 43)) put(n, 5)
        for (n in intArrayOf(49, 52, 55, 57)) put(n, 6)
        for (n in intArrayOf(51, 53, 59)) put(n, 7)
    }

    /** Returns chart.json text. Throws IllegalArgumentException with a message fit to show the user. */
    fun build(data: ByteArray, title: String, artist: String, audioSeconds: Double): String {
        var p = 0
        fun u8(): Int { if (p >= data.size) throw IllegalArgumentException("That MIDI file is damaged."); return data[p++].toInt() and 0xFF }
        fun u16() = (u8() shl 8) or u8()
        fun u32() = (u16().toLong() shl 16) or u16().toLong()
        fun varlen(): Long { var v = 0L; while (true) { val b = u8(); v = (v shl 7) or (b and 0x7F).toLong(); if (b and 0x80 == 0) break }; return v }

        require(data.size > 14 && String(data, 0, 4, Charsets.US_ASCII) == "MThd") { "That isn't a MIDI file." }
        p = 8; u16()
        val tracks = u16(); val div = u16()
        require(div and 0x8000 == 0 && div > 0) { "This MIDI file uses timing the app can't read." }
        p = 8 + 6 + (u32Skip(data) )
        val tempos = ArrayList<LongArray>()      // tick, microseconds per quarter
        val sigs = ArrayList<LongArray>()        // tick, numerator, denominator
        val hits = ArrayList<LongArray>()        // tick, lane (channel 10 notes)
        val named = ArrayList<LongArray>()       // tick, lane (notes of tracks called "drums" etc. on any channel)
        val seen = ArrayList<String>()           // what the file holds, for the error message
        val shaped = ArrayList<List<LongArray>>() // tracks whose notes look like a drum kit, whatever they are called
        for (t in 0 until tracks) {
            var trackName = ""; val chans = java.util.TreeSet<Int>(); var count = 0; val notesUsed = java.util.TreeSet<Int>()
            val own = ArrayList<LongArray>()
            if (p + 8 > data.size) break
            val id = String(data, p, 4, Charsets.US_ASCII); p += 4
            val len = u32()                       // read first: u32() moves p, so it must not be inside the sum
            val end = min(data.size.toLong(), p + len).toInt()
            if (id != "MTrk") { p = end; continue }
            var tick = 0L; var run = 0
            while (p < end) {
                tick += varlen()
                var st = u8()
                if (st < 0x80) { if (run == 0) break; p--; st = run } else if (st < 0xF0) run = st
                if (st == 0xFF) {
                    val type = u8(); val len = varlen().toInt(); val m = p
                    if (type == 0x51 && len == 3) tempos.add(longArrayOf(tick, ((u8() shl 16) or (u8() shl 8) or u8()).toLong()))
                    if (type == 0x58 && len >= 2) sigs.add(longArrayOf(tick, u8().toLong(), 1L shl u8()))
                    if (type == 0x03) trackName = String(data, m, min(len, data.size - m), Charsets.ISO_8859_1).trim()
                    p = m + len
                } else if (st == 0xF0 || st == 0xF7) {
                    p += varlen().toInt()
                } else {
                    val kind = st and 0xF0; val ch = st and 0x0F
                    val a = u8(); val b = if (kind == 0xC0 || kind == 0xD0) 0 else u8()
                    if (kind == 0x90 && b > 0) {
                        chans.add(ch + 1); count++; notesUsed.add(a)
                        lanes[a]?.let { l -> own.add(longArrayOf(tick, l.toLong())); if (ch == 9) hits.add(longArrayOf(tick, l.toLong())) }
                    }
                }
            }
            if (count > 0) seen.add("${trackName.ifEmpty { "track ${t + 1}" }} (channel ${chans.joinToString("/")}, $count notes, pitches ${notesUsed.take(6).joinToString(",")}${if (notesUsed.size > 6) "..." else ""})")
            // a drum-shaped track: mostly General MIDI drum pitches, with a kick and a snare in it
            if (count >= 16 && own.size >= 0.9 * count && own.any { it[1] == 0L } && own.any { it[1] == 1L } && notesUsed.size <= 16) shaped.add(own)
            if (Regex("drum|perc|kit", RegexOption.IGNORE_CASE).containsMatchIn(trackName)) named.addAll(own)
            p = end
        }
        if (hits.size < 8 && named.size >= 8) hits.addAll(named)       // drum track on an unusual channel
        if (hits.size < 8) shaped.maxByOrNull { it.size }?.let { hits.addAll(it) }    // last resort: whichever track looks like a kit
        require(hits.size >= 8) {
            "No drum part in that MIDI file. It contains: " + (seen.joinToString(", ").ifEmpty { "no notes" }) +
                ". On Songsterr open the Drums track first, then export again."
        }

        tempos.sortBy { it[0] }
        if (tempos.isEmpty() || tempos[0][0] != 0L) tempos.add(0, longArrayOf(0, 500000))
        sigs.sortBy { it[0] }
        if (sigs.isEmpty() || sigs[0][0] != 0L) sigs.add(0, longArrayOf(0, 4, 4))
        val secAt = DoubleArray(tempos.size)
        for (i in 1 until tempos.size) secAt[i] = secAt[i - 1] + (tempos[i][0] - tempos[i - 1][0]) * tempos[i - 1][1] / 1e6 / div
        fun sec(tick: Long): Double {
            var i = tempos.size - 1
            while (i > 0 && tempos[i][0] > tick) i--
            return secAt[i] + (tick - tempos[i][0]) * tempos[i][1] / 1e6 / div
        }

        hits.sortWith(compareBy({ it[0] }, { it[1] }))
        val notes = ArrayList<Pair<Double, Int>>()
        val lastAt = DoubleArray(8) { -9.0 }
        for (h in hits) {
            val t = sec(h[0]); val l = h[1].toInt()
            if (t - lastAt[l] < 0.02) continue       // same pad twice at once
            lastAt[l] = t; notes.add(t to l)
        }
        val lastTick = hits.last()[0]
        val endTick = lastTick + 4L * div

        val beats = JSONArray(); val downs = JSONArray()
        var tk = 0L
        while (tk <= endTick) { beats.put(sec(tk)); tk += div }
        for (i in sigs.indices) {
            val from = sigs[i][0]; val to = if (i + 1 < sigs.size) sigs[i + 1][0] else endTick + 1
            val measure = max(1L, sigs[i][1] * 4L * div / max(1L, sigs[i][2]))
            var m = from
            while (m < to && m <= endTick) { downs.put(sec(m)); m += measure }
        }
        val duration = max(notes.last().first + 3.0, audioSeconds)
        val arr = JSONArray()
        for ((t, l) in notes) arr.put(JSONArray().put(t).put(l))
        return JSONObject().apply {
            put("version", 1); put("title", title); put("artist", artist); put("sample_rate", 44100)
            put("frames", (duration * 44100).toInt()); put("duration", duration)
            put("bpm", 60e6 / tempos[0][1]); put("beats", beats); put("downbeats", downs); put("notes", arr)
        }.toString()
    }

    private fun u32Skip(d: ByteArray): Int =
        ((d[4].toInt() and 0xFF) shl 24 or ((d[5].toInt() and 0xFF) shl 16) or ((d[6].toInt() and 0xFF) shl 8) or (d[7].toInt() and 0xFF)) - 6
}

object SongImport {
    private val audioExt = setOf("mp3", "wav", "ogg", "m4a", "flac", "aac")

    fun displayName(ctx: Context, uri: Uri): String =
        try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        } catch (e: Exception) { null } ?: (uri.lastPathSegment ?: "song")

    fun isMidi(name: String) = name.lowercase().let { it.endsWith(".mid") || it.endsWith(".midi") }
    fun isAudio(name: String) = name.substringAfterLast('.', "").lowercase() in audioExt

    fun importMidi(ctx: Context, midi: Uri, audio: Uri?): String? = importMidi(ctx, midi, listOfNotNull(audio)) { _, _ -> }

    private fun audioSeconds(f: File): Double = try {
        val r = MediaMetadataRetriever(); r.setDataSource(f.path)
        val ms = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toDoubleOrNull() ?: 0.0
        r.release(); ms / 1000.0
    } catch (e: Exception) { 0.0 }

    /**
     * MIDI plus up to two audio files. With one audio file it is the backing track. With two, the one whose onsets sit on the
     * MIDI's drum hits is Songsterr's own render (the backing track, exactly in time with the notes) and the other is the real
     * recording, which is lined up with the notes hit by hit. Returns null on success, or a message the user can act on.
     */
    fun importMidi(ctx: Context, midi: Uri, audios: List<Uri>, progress: (String, Float) -> Unit): String? {
        val tmp = File(File(ctx.filesDir, "songs").apply { mkdirs() }, "tmp_${System.nanoTime()}").apply { mkdirs() }
        try {
            val name = displayName(ctx, midi).substringBeforeLast('.').replace('_', ' ').trim()
            val (artist, title) = if (" - " in name) name.substringBefore(" - ").trim() to name.substringAfter(" - ").trim() else "" to name
            val files = ArrayList<File>()
            for ((k, a) in audios.take(2).withIndex()) {
                val ext = displayName(ctx, a).substringAfterLast('.', "mp3").lowercase()
                val f = File(tmp, "audio$k.$ext")
                (ctx.contentResolver.openInputStream(a) ?: return "Couldn't open the audio file.").use { i -> f.outputStream().use { i.copyTo(it) } }
                files.add(f)
            }
            val bytes = ctx.contentResolver.openInputStream(midi)?.use { it.readBytes() } ?: return "Couldn't open the MIDI file."
            val t = title.ifEmpty { "Untitled" }
            var json = MidiChart.build(bytes, t, artist, files.maxOfOrNull { audioSeconds(it) } ?: 0.0)
            var alignWith: File? = null
            if (files.size == 1) {
                files[0].renameTo(File(tmp, "backing.${files[0].extension}"))
                json = MidiChart.build(bytes, t, artist, audioSeconds(File(tmp, "backing.${files[0].extension}")))
            } else if (files.size == 2) {
                progress("Reading the audio...", 0.02f)
                val chart = Chart.parse(json)
                val p0 = Decoder.decode(files[0].path, chart.frames); progress("Reading the audio...", 0.08f)
                val p1 = Decoder.decode(files[1].path, chart.frames); progress("Working out which file is which...", 0.14f)
                val f0 = SongAlign.fit(p0, chart.notes); val f1 = SongAlign.fit(p1, chart.notes)
                val refI = if (f0 >= f1) 0 else 1
                val ref = files[refI]; val org = files[1 - refI]; val pr = if (refI == 0) p0 else p1; val po = if (refI == 0) p1 else p0
                val refFile = File(tmp, "backing.${ref.extension}"); ref.renameTo(refFile)
                val orgFile = File(tmp, "original.${org.extension}"); org.renameTo(orgFile)
                json = MidiChart.build(bytes, t, artist, audioSeconds(refFile))
                File(tmp, "chart.json").writeText(json)
                val c2 = Chart.parse(json)
                progress("Matching every drum hit to the recording...", 0.2f)
                SongAlign.compute(tmp, c2, pr, po) { progress("Matching every drum hit to the recording...", 0.2f + 0.8f * it) }
                alignWith = orgFile
            }
            File(tmp, "chart.json").writeText(json)
            val label = (if (artist.isNotEmpty()) "$artist - $title" else title).replace(Regex("[^A-Za-z0-9 _.-]"), "_").ifEmpty { "Imported song" }
            val dest = File(tmp.parentFile, label)
            dest.deleteRecursively()
            if (!tmp.renameTo(dest)) { tmp.deleteRecursively(); return "Couldn't save the song." }
            return null
        } catch (e: IllegalArgumentException) {
            tmp.deleteRecursively(); return e.message
        } catch (e: Throwable) {
            tmp.deleteRecursively(); return "Import failed: ${e.message}"
        }
    }
}
