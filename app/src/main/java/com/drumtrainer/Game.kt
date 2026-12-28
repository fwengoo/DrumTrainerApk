package com.drumtrainer

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipInputStream
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.max
import kotlin.math.min

object Lane {
    const val KICK = 0
    val NAMES = arrayOf("Kick", "Snare", "Hi-hat", "Tom 1", "Tom 2", "Tom 3", "Crash", "Ride")
    val RGB = arrayOf(
        floatArrayOf(1.00f, 0.55f, 0.10f), floatArrayOf(0.95f, 0.18f, 0.20f),
        floatArrayOf(1.00f, 0.90f, 0.15f), floatArrayOf(0.20f, 0.50f, 1.00f),
        floatArrayOf(0.20f, 0.85f, 0.35f), floatArrayOf(0.70f, 0.35f, 0.95f),
        floatArrayOf(0.15f, 0.90f, 0.95f), floatArrayOf(1.00f, 0.55f, 0.80f)
    )
    /** highway column for each lane (kick is a full-width bar, so -1) */
    val COLUMN = intArrayOf(-1, 1, 0, 2, 3, 4, 5, 6)
    /** lane shown in each of the 7 columns, left to right */
    val COLUMN_LANE = intArrayOf(2, 1, 3, 4, 5, 6, 7)
    const val COLUMNS = 7
    fun isCymbal(l: Int) = l == 2 || l == 6 || l == 7
}

class Note(val t: Double, val lane: Int)

class Chart(
    val title: String, val artist: String, val duration: Double, val frames: Int, val bpm: Double,
    val beats: DoubleArray, val beatDown: BooleanArray, val notes: List<Note>
) {
    companion object {
        fun parse(json: String): Chart {
            val o = JSONObject(json)
            val b = o.getJSONArray("beats")
            val beats = DoubleArray(b.length()) { b.getDouble(it) }
            val d = o.getJSONArray("downbeats")
            val downs = DoubleArray(d.length()) { d.getDouble(it) }
            val down = BooleanArray(beats.size) { i -> downs.any { abs(it - beats[i]) < 0.05 } }
            val n = o.getJSONArray("notes")
            val notes = ArrayList<Note>(n.length())
            for (i in 0 until n.length()) {
                val a = n.getJSONArray(i)
                notes.add(Note(a.getDouble(0), a.getInt(1)))
            }
            notes.sortBy { it.t }
            return Chart(
                o.optString("title", "Untitled"), o.optString("artist", ""),
                o.getDouble("duration"), o.getInt("frames"), max(40.0, o.optDouble("bpm", 120.0)),
                beats, down, notes
            )
        }
    }
}

class SongInfo(val dir: File, val chart: Chart, val align: AlignData? = null)

/** Imported songs use .ogg; the bundled sample song uses .wav. */
fun audioFile(dir: File, name: String): File =
    arrayOf("ogg", "wav", "mp3", "m4a", "flac", "aac").map { File(dir, "$name.$it") }.firstOrNull { it.exists() } ?: File(dir, "$name.ogg")

enum class Difficulty(val label: String, val blurb: String, val leniency: Double = 1.0) {
    KIDS("Kids", "Just kick and snare, nice and slow", 1.8),
    EASY("Easy", "Kick, snare and hi-hat on the beat"),
    MEDIUM("Medium", "The groove, without the fast stuff"),
    HARD("Hard", "Every note in the song")
}

/**
 * Builds Easy and Medium charts from the full one using the song's beat grid.
 * The audio is never touched; only the notes you are asked to play change.
 */
object Simplifier {
    // how important each lane is when too many notes land together (index = lane)
    private val rank = intArrayOf(0, 1, 4, 5, 6, 7, 2, 3)

    private fun lastLE(a: DoubleArray, x: Double): Int {
        var lo = 0; var hi = a.size - 1; var r = -1
        while (lo <= hi) { val m = (lo + hi) ushr 1; if (a[m] <= x) { r = m; lo = m + 1 } else hi = m - 1 }
        return r
    }

    fun apply(chart: Chart, d: Difficulty): List<Note> {
        val b = chart.beats
        if (d == Difficulty.HARD || b.size < 4) return chart.notes
        if (d == Difficulty.KIDS) return kids(chart)
        if (chart.notes.size >= 8) return adaptive(chart, if (d == Difficulty.MEDIUM) 0.7 else 0.35)
        val picked = ArrayList<Note>()
        // Swung / shuffled songs put their "and" at 2/3 of a beat instead of 1/2: only then accept that position.
        var swung = 0; var straight16 = 0
        for (n in chart.notes) {
            val i = lastLE(b, n.t).coerceIn(0, b.size - 2)
            val per = b[i + 1] - b[i]
            if (per <= 0.0) continue
            val ph = (n.t - b[i]) / per
            val q = ph - floor(ph)
            if (abs(q - 0.667) < 0.035) swung++
            if (abs(q - 0.75) < 0.035) straight16++
        }
        val swingFeel = swung > chart.notes.size / 10 && swung > straight16 * 3 / 2
        for (n in chart.notes) {
            val i = lastLE(b, n.t).coerceIn(0, b.size - 2)
            val period = b[i + 1] - b[i]
            if (period <= 0.0) continue
            val phase = (n.t - b[i]) / period
            val p = phase - floor(phase)
            val onBeat = minOf(p, 1 - p) * period < 0.045
            val onHalf = abs(p - 0.5) * period < 0.045
            val onSwing = swingFeel && abs(p - 0.667) * period < 0.045
            val isDown = chart.beatDown[(i + phase.roundToInt()).coerceIn(0, b.size - 1)]
            if (d == Difficulty.MEDIUM) {
                if (onBeat || onHalf || onSwing) picked.add(n)
            } else when (n.lane) {
                0 -> if (onBeat || onHalf) picked.add(n)
                1, 2 -> if (onBeat) picked.add(n)
                7 -> if (onBeat) picked.add(Note(n.t, 2))       // ride keeps time like a hat
                6 -> if (onBeat && isDown) picked.add(n)
                else -> {}                                       // no toms on Easy
            }
        }
        val out = if (d == Difficulty.MEDIUM) thin(picked, 3) { if (it == 2) 0.10 else 0.14 } else thin(picked, 2) { 0.28 }
        return if (d == Difficulty.EASY && out.size < 8) apply(chart, Difficulty.MEDIUM) else out
    }

    // ---- Adaptive simplification -------------------------------------------------------------
    // Each bar gets a difficulty score from how fast the hands and the kick foot have to move, how many
    // limbs play at once and how much is off the beat. Bars at or under the level's limit are left exactly
    // as written; only bars above it lose notes, least important first, until they fit.

    private fun nearBeat(b: DoubleArray, t: Double): BooleanArray {          // [onBeat, onHalf]
        val i = lastLE(b, t).coerceIn(0, b.size - 2)
        val per = b[i + 1] - b[i]
        if (per <= 0.0) return booleanArrayOf(false, false)
        val p = (t - b[i]) / per; val q = p - floor(p)
        return booleanArrayOf(minOf(q, 1 - q) * per < 0.045, abs(q - 0.5) * per < 0.045)
    }

    private fun strains(l: List<Note>, prevHand: Double?, prevFoot: Double?): DoubleArray {
        val s = DoubleArray(l.size)
        var ph = prevHand; var pf = prevFoot
        var i = 0
        while (i < l.size) {
            var j = i
            while (j + 1 < l.size && l[j + 1].t - l[i].t < 0.03) j++
            val t = l[i].t
            val hands = (i..j).filter { l[it].lane != 0 }
            val foot = (i..j).filter { l[it].lane == 0 }
            if (hands.isNotEmpty()) {
                val gap = if (ph != null) t - ph else 9.0
                val v = minOf(max(0.0, (0.32 - gap) / 0.12), 2.5)
                for (k in hands) s[k] += v
                ph = t
            }
            if (foot.isNotEmpty()) {
                val gap = if (pf != null) t - pf else 9.0
                val v = minOf(max(0.0, (0.42 - gap) / 0.15), 2.5)
                for (k in foot) s[k] += v
                pf = t
            }
            val limbs = minOf(hands.size, 2) + (if (foot.isNotEmpty()) 1 else 0)
            if (limbs >= 3) for (k in i..j) s[k] += 0.3
            if (hands.size > 2) for (k in i..j) s[k] += 0.5 * (hands.size - 2)
            i = j + 1
        }
        return s
    }

    private fun barDifficulty(l: List<Note>, s: DoubleArray, beats: DoubleArray): Double {
        if (l.isEmpty()) return 0.0
        var off = 0
        for (n in l) { val nb = nearBeat(beats, n.t); if (!nb[0] && !nb[1]) off++ }
        return s.sum() / l.size + 0.5 * off / l.size
    }

    /** How willing we are to drop a note: backbone kick/snare on the beat last, off-beat extras first. */
    private fun dropWeight(n: Note, beats: DoubleArray, downs: List<Double>): Double {
        val nb = nearBeat(beats, n.t)
        return when (n.lane) {
            0, 1 -> if (nb[0]) 0.12 else if (nb[1]) 0.45 else 0.8
            2, 7 -> if (nb[0]) 0.45 else if (nb[1]) 0.7 else 1.0
            6 -> if (downs.any { abs(it - n.t) < 0.05 }) 0.5 else 1.0
            else -> if (nb[0]) 0.6 else 0.95
        }
    }

    private fun adaptive(chart: Chart, limit: Double): List<Note> {
        val beats = chart.beats
        val downs = ArrayList<Double>()
        for (i in beats.indices) if (chart.beatDown[i]) downs.add(beats[i])
        val bounds = ArrayList<Double>(if (downs.size >= 2) downs else beats.filterIndexed { i, _ -> i % 4 == 0 })
        bounds.add(beats.last() + (beats.last() - beats[beats.size - 2]) * 4)
        val all = chart.notes.sortedBy { it.t }
        val out = ArrayList<Note>()
        var idx = 0
        var ph: Double? = null; var pf: Double? = null
        for (k in 0 until bounds.size - 1) {
            val hi = bounds[k + 1] - 0.02
            val bar = ArrayList<Note>()
            while (idx < all.size && (all[idx].t < hi || k == bounds.size - 2)) { bar.add(all[idx]); idx++ }
            while (bar.isNotEmpty()) {
                val s = strains(bar, ph, pf)
                if (barDifficulty(bar, s, beats) <= limit) break
                var best = -1; var bestScore = 0.05
                for (m in bar.indices) {
                    val nb = nearBeat(beats, bar[m].t)
                    val sc = (s[m] + (if (nb[0] || nb[1]) 0.0 else 0.3)) * dropWeight(bar[m], beats, downs)
                    if (sc > bestScore) { bestScore = sc; best = m }
                }
                if (best < 0) break
                bar.removeAt(best)
            }
            out.addAll(bar)
            bar.lastOrNull { it.lane != 0 }?.let { ph = it.t }
            bar.lastOrNull { it.lane == 0 }?.let { pf = it.t }
        }
        return out
    }

    /** Kids: only kick and snare, on the beat, never closer than 0.45 s (fast songs go half-time). */
    private fun kids(chart: Chart): List<Note> {
        val b = chart.beats
        val gaps = (1 until b.size).map { b[it] - b[it - 1] }.sorted()
        val per = gaps[gaps.size / 2]
        if (per < 0.45) return spaced(fallbackPattern(chart, 2))
        val picked = chart.notes.filter { n ->
            if (n.lane != 0 && n.lane != 1) return@filter false
            val i = lastLE(b, n.t).coerceIn(0, b.size - 2)
            minOf(n.t - b[i], b[i + 1] - n.t) <= 0.05
        }
        val out = spaced(picked)
        return if (out.size >= 8) out else spaced(fallbackPattern(chart, 1))
    }

    private fun spaced(notes: List<Note>): List<Note> {
        val res = ArrayList<Note>()
        var last = -9.0
        for (n in notes.sortedWith(compareBy<Note>({ it.t }, { -it.lane }))) {
            if (res.isNotEmpty() && n.t - last < 0.03) continue   // kick + snare together: keep the snare
            if (n.t - last < 0.45) continue
            res.add(n); last = n.t
        }
        return res
    }

    /** Steady kick, snare, kick, snare on the beat for songs with no clean kick/snare to borrow. */
    private fun fallbackPattern(chart: Chart, step: Int): List<Note> {
        if (chart.notes.isEmpty()) return emptyList()
        val first = chart.notes.first().t - 0.05
        val lastT = chart.notes.last().t
        val sel = chart.beats.filter { it in first..lastT }
        return sel.filterIndexed { i, _ -> i % step == 0 }.mapIndexed { k, t -> Note(t, if (k % 2 == 0) 0 else 1) }
    }

    /** At most [maxSimul] notes at once (most important lanes win) and a minimum gap between hits on one pad. */
    private fun thin(notes: List<Note>, maxSimul: Int, minGap: (Int) -> Double): List<Note> {
        val s = notes.sortedBy { it.t }
        val res = ArrayList<Note>()
        val last = DoubleArray(8) { -9.0 }
        var i = 0
        while (i < s.size) {
            var j = i
            while (j + 1 < s.size && s[j + 1].t - s[i].t < 0.03) j++
            var kept = 0
            for (n in s.subList(i, j + 1).sortedBy { rank[it.lane] }) {
                if (kept >= maxSimul || n.t - last[n.lane] < minGap(n.lane)) continue
                res.add(n); last[n.lane] = n.t; kept++
            }
            i = j + 1
        }
        return res
    }
}

object Library {
    private fun root(ctx: Context) = File(ctx.filesDir, "songs").apply { mkdirs() }

    fun load(dir: File): SongInfo? =
        try { SongInfo(dir, Chart.parse(File(dir, "chart.json").readText()), AlignData.load(dir)) } catch (e: Exception) { null }

    fun list(ctx: Context): List<SongInfo> =
        (root(ctx).listFiles() ?: emptyArray()).filter { it.isDirectory && !it.name.startsWith("tmp_") }
            .mapNotNull { load(it) }.sortedBy { it.chart.title.lowercase() }

    /** Returns null on success, or a message the user can act on. */
    fun importZip(ctx: Context, uri: Uri): String? {
        val tmp = File(root(ctx), "tmp_${System.nanoTime()}").apply { mkdirs() }
        try {
            val want = setOf("chart.json", "drums.ogg", "backing.ogg")
            val ins = ctx.contentResolver.openInputStream(uri) ?: return "Couldn't open that file."
            ZipInputStream(ins.buffered()).use { z ->
                var e = z.nextEntry
                while (e != null) {
                    val name = File(e.name).name
                    if (name in want) File(tmp, name).outputStream().use { z.copyTo(it) }
                    z.closeEntry(); e = z.nextEntry
                }
            }
            if (!want.all { File(tmp, it).exists() }) { tmp.deleteRecursively(); return "Pick the MIDI file you exported from Songsterr (and its MP3 or WAV)." }
            val c = Chart.parse(File(tmp, "chart.json").readText())
            val label = (if (c.artist.isNotEmpty()) "${c.artist} - ${c.title}" else c.title)
                .replace(Regex("[^A-Za-z0-9 _.-]"), "_")
            val dest = File(root(ctx), label)
            dest.deleteRecursively()
            if (!tmp.renameTo(dest)) { tmp.deleteRecursively(); return "Couldn't save the song." }
            return null
        } catch (ex: Exception) {
            tmp.deleteRecursively()
            return "Import failed: ${ex.message}"
        }
    }

    fun delete(song: SongInfo) { song.dir.deleteRecursively() }

    /** Copies the bundled song into the library the first time the app runs, so there is something to play. */
    fun installSample(ctx: Context) {
        val prefs = ctx.getSharedPreferences("drum", Context.MODE_PRIVATE)
        if (prefs.getBoolean("sample_installed", false)) return
        val dest = File(root(ctx), "Drum Trainer Originals - Neon Highway")
        try {
            dest.mkdirs()
            for (n in arrayOf("chart.json", "drums.wav", "backing.wav"))
                ctx.assets.open("sample/$n").use { i -> File(dest, n).outputStream().use { o -> i.copyTo(o) } }
            prefs.edit().putBoolean("sample_installed", true).apply()
        } catch (e: Exception) { dest.deleteRecursively() }
    }
}

/**
 * Score = sum(weight x accuracy).  Each note's weight reflects how hard it is to play:
 * lane, simultaneous limbs, fast repeats on one pad, and local density.  The theoretical
 * maximum is the sum of all weights.  Timing windows are in REAL milliseconds, so slowing
 * a song down does not make it easier to be "perfect".
 */
class Scoring(private val notes: List<Note>, private val lenient: Double = 1.0) {
    private val n = notes.size
    val weights = DoubleArray(n)
    val state = ByteArray(n)               // 0 pending, 1 hit, 2 missed
    val maxScore: Double
    @Volatile var earned = 0.0
    @Volatile var maxJudged = 0.0
    @Volatile var combo = 0
    var bestCombo = 0
    var perfect = 0; var great = 0; var good = 0; var miss = 0
    @Volatile var lastQ = -1               // 0 miss, 1 good, 2 great, 3 perfect
    @Volatile var lastNs = 0L
    private var lo = 0
    private var mp = 0

    init {
        val base = doubleArrayOf(1.0, 1.0, 0.8, 1.2, 1.2, 1.2, 1.3, 1.1)
        val lastOfLane = DoubleArray(8) { -9.0 }
        for (i in 0 until n) {
            val nt = notes[i]
            var w = base[nt.lane]
            var simult = 0
            var j = i - 1
            while (j >= 0 && nt.t - notes[j].t < 0.012) { simult++; j-- }
            j = i + 1
            while (j < n && notes[j].t - nt.t < 0.012) { simult++; j++ }
            w += 0.35 * simult
            val gap = nt.t - lastOfLane[nt.lane]
            if (gap < 0.13) w *= 1.4 else if (gap < 0.2) w *= 1.2
            lastOfLane[nt.lane] = nt.t
            var a = i; while (a > 0 && nt.t - notes[a - 1].t < 0.5) a--
            var b = i; while (b < n - 1 && notes[b + 1].t - nt.t < 0.5) b++
            w *= 1.0 + min(0.5, max(0, b - a - 6) * 0.03)
            weights[i] = w
        }
        maxScore = weights.sum()
    }

    fun percentSoFar(): Double = if (maxJudged <= 0) 100.0 else 100.0 * earned / maxJudged
    fun percentTotal(): Double = if (maxScore <= 0) 0.0 else 100.0 * earned / maxScore
    fun grade(p: Double) = when { p >= 95 -> "S"; p >= 90 -> "A"; p >= 80 -> "B"; p >= 70 -> "C"; p >= 60 -> "D"; else -> "F" }

    /** @return 0 = nothing matched, else 1 good / 2 great / 3 perfect */
    /** Signed distance in ms (real time, + = you were late) from [t] to the closest note on [lane], or null if none within half a second. */
    @Synchronized fun nearestMs(lane: Int, t: Double, speed: Double): Int? {
        var best: Double? = null
        for (i in max(0, lo - 4) until n) {
            if (notes[i].t > t + 0.5 * speed) break
            if (notes[i].lane != lane || notes[i].t < t - 0.5 * speed) continue
            val d = t - notes[i].t
            if (best == null || abs(d) < abs(best)) best = d
        }
        return best?.let { (it / speed * 1000).toInt() }
    }

    @Synchronized fun onHit(lane: Int, t: Double, speed: Double): Int {
        val win = 0.1 * speed * lenient
        while (lo < n && state[lo].toInt() != 0) lo++
        var best = -1; var bd = 1e9
        var i = lo
        while (i < n && notes[i].t <= t + win) {
            if (state[i].toInt() == 0 && notes[i].lane == lane) {
                val d = abs(notes[i].t - t)
                if (d < bd) { bd = d; best = i }
            }
            i++
        }
        if (best < 0 || bd > win) return 0
        val real = bd / speed
        val q = if (real <= 0.035 * lenient) 3 else if (real <= 0.065 * lenient) 2 else 1
        state[best] = 1
        earned += weights[best] * (if (q == 3) 1.0 else if (q == 2) 0.8 else 0.5)
        maxJudged += weights[best]
        when (q) { 3 -> perfect++; 2 -> great++; else -> good++ }
        combo++; bestCombo = max(bestCombo, combo)
        lastQ = q; lastNs = System.nanoTime()
        return q
    }

    @Synchronized fun update(t: Double, speed: Double) {
        val win = 0.1 * speed * lenient
        while (mp < n && notes[mp].t < t - win) {
            if (state[mp].toInt() == 0) {
                state[mp] = 2; miss++; combo = 0; maxJudged += weights[mp]
                lastQ = 0; lastNs = System.nanoTime()
            }
            mp++
        }
    }
}

/** Everything the renderer and the screens share about the song being played. */
class Session(val chart: Chart, val engine: AudioEngine, val notes: List<Note>) {
    @Volatile var scoring = Scoring(notes)
    @Volatile var running = false
    @Volatile var speed = 1f
    @Volatile var offsetMs = 0f
    @Volatile var pausedClock = 0.0
    @Volatile var pausedPos = -1.5
    val flashNs = LongArray(8)
    val flashQ = IntArray(8)
    val noteT = DoubleArray(notes.size) { notes[it].t }
    val noteLane = IntArray(notes.size) { notes[it].lane }

    /** The time the highway is drawn at: audio clock, shifted by the player's calibrated delay. */
    fun visualTime(now: Long): Double =
        if (running) engine.songTimeAt(now) - offsetMs / 1000.0 * speed else pausedPos

    fun flash(lane: Int, ns: Long, q: Int) { flashQ[lane] = q; flashNs[lane] = ns }
}
