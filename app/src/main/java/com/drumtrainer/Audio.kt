package com.drumtrainer

import android.media.*
import android.os.Process
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

class Pcm(val data: ShortArray, val frames: Int)

object Decoder {
    /** Decodes an .ogg/.mp3/.flac to 16-bit stereo PCM. */
    /** Plain 16-bit PCM .wav (used by the bundled song); mono is duplicated to stereo. */
    private fun decodeWav(path: String): Pcm {
        val b = ByteBuffer.wrap(File(path).readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        var p = 12; var ch = 1; var rate = AudioEngine.SR; var bits = 16; var fmt = 1; var dataPos = -1; var dataLen = 0
        while (p + 8 <= b.limit()) {
            val id = String(ByteArray(4) { b.get(p + it) }, Charsets.US_ASCII)
            val len = b.getInt(p + 4)
            if (id == "fmt ") {
                fmt = b.getShort(p + 8).toInt() and 0xFFFF; ch = b.getShort(p + 10).toInt(); rate = b.getInt(p + 12); bits = b.getShort(p + 22).toInt()
                if (fmt == 0xFFFE && len >= 26) fmt = b.getShort(p + 32).toInt() and 0xFFFF     // WAVE_FORMAT_EXTENSIBLE: real format is in the sub-format
            }
            if (id == "data") { dataPos = p + 8; dataLen = if (len < 0) b.limit() - dataPos else min(len, b.limit() - dataPos); break }
            p += 8 + len + (len and 1)
        }
        require(dataPos >= 0) { "bad wav file" }
        require(ch in 1..8 && (fmt == 1 || fmt == 3) && bits in intArrayOf(16, 24, 32)) { "unsupported wav (format $fmt, $bits-bit)" }
        val bytes = bits / 8
        val n = dataLen / bytes / ch
        val out = ShortArray(n * 2)
        fun sample(frame: Int, c: Int): Short {
            val o = dataPos + (frame * ch + c) * bytes
            return when {
                bits == 16 -> b.getShort(o)
                bits == 24 -> (((b.get(o + 2).toInt() shl 16) or ((b.get(o + 1).toInt() and 0xFF) shl 8) or (b.get(o).toInt() and 0xFF)) shr 8).toShort()
                fmt == 3 -> (b.getFloat(o).coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                else -> (b.getInt(o) shr 16).toShort()
            }
        }
        for (i in 0 until n) {
            val l = sample(i, 0)
            out[2 * i] = l
            out[2 * i + 1] = if (ch >= 2) sample(i, 1) else l
        }
        return toEngineRate(Pcm(out, n), rate)
    }

    /** Linear resample of 16-bit stereo to the engine rate (44.1 kHz); imported files are often 48 kHz. */
    private fun toEngineRate(p: Pcm, rate: Int): Pcm {
        if (rate == AudioEngine.SR || rate <= 0) return p
        val n = (p.frames.toLong() * AudioEngine.SR / rate).toInt()
        val out = ShortArray(n * 2)
        val step = rate.toDouble() / AudioEngine.SR
        for (i in 0 until n) {
            val x = i * step; val j = x.toInt(); val f = x - j
            val j2 = min(j + 1, p.frames - 1)
            for (c in 0..1) out[2 * i + c] = (p.data[2 * j + c] * (1 - f) + p.data[2 * j2 + c] * f).toInt().toShort()
        }
        return Pcm(out, n)
    }

    fun decode(path: String, expectedFrames: Int): Pcm {
        if (path.endsWith(".wav", ignoreCase = true)) return decodeWav(path)
        val ex = MediaExtractor()
        ex.setDataSource(path)
        ex.selectTrack(0)
        val fmt = ex.getTrackFormat(0)
        val rate = if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) else AudioEngine.SR
        val durFrames = if (fmt.containsKey(MediaFormat.KEY_DURATION)) (fmt.getLong(MediaFormat.KEY_DURATION) / 1e6 * rate).toInt() else 0
        val out = ShortArray((max(expectedFrames * rate.toLong() / AudioEngine.SR, durFrames.toLong()) + 2L * rate).toInt() * 2)
        val codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(fmt, null, null, 0)
        codec.start()
        val info = MediaCodec.BufferInfo()
        var pos = 0
        var inDone = false
        var outDone = false
        var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        while (!outDone) {
            if (!inDone) {
                val i = codec.dequeueInputBuffer(10_000)
                if (i >= 0) {
                    val buf = codec.getInputBuffer(i)!!
                    val n = ex.readSampleData(buf, 0)
                    if (n < 0) {
                        codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inDone = true
                    } else {
                        codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0)
                        ex.advance()
                    }
                }
            }
            val o = codec.dequeueOutputBuffer(info, 10_000)
            if (o >= 0) {
                val ob = codec.getOutputBuffer(o)!!
                ob.position(info.offset)
                ob.limit(info.offset + info.size)
                val sb = ob.order(ByteOrder.nativeOrder()).asShortBuffer()
                if (channels == 2) {
                    val take = min(sb.remaining(), out.size - pos)
                    sb.get(out, pos, take); pos += take
                } else {                                   // mono -> duplicate
                    while (sb.hasRemaining() && pos + 1 < out.size) { val s = sb.get(); out[pos++] = s; out[pos++] = s }
                }
                codec.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
            } else if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                channels = codec.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            }
        }
        codec.stop(); codec.release(); ex.release()
        return toEngineRate(Pcm(out, pos / 2), rate)
    }
}

private class Anchor(val nano: Long, val frame: Double)

/**
 * Streams the mixed backing track (+ optional drum stem + optional metronome) and exposes
 * songTimeAt(nanoTime): the song position corresponding to any System.nanoTime() moment.
 * MIDI events carry nanoTime stamps, so judging uses the same clock as the audio.
 */
class AudioEngine(
    private val backing: ShortArray, private val drums: ShortArray, private val frames: Int,
    beatTimes: DoubleArray, private val beatAccent: BooleanArray
) {
    companion object { const val SR = 44100 }

    @Volatile var drumsOn = false
    @Volatile var metronome = false
    @Volatile var speed = 1f
    @Volatile var effSpeed = 1f
        private set
    @Volatile var finished = false

    private val beatFrames = LongArray(beatTimes.size) { (beatTimes[it] * SR).toLong() }
    @Volatile private var running = false
    private var track: AudioTrack? = null
    private var thread: Thread? = null
    @Volatile private var anchor = Anchor(System.nanoTime(), 0.0)
    private var domScale = 1.0
    private var scaleKnown = false
    private var n0 = 0L
    private var f0 = 0L

    private fun click(freq: Double) =
        ShortArray(1200) { (sin(2 * PI * freq * it / SR) * exp(-it / 220.0) * 20000).toInt().toShort() }
    private val clickLo = click(1500.0)
    private val clickHi = click(2300.0)

    fun songTimeAt(nanos: Long): Double {
        val a = anchor
        return (a.frame + (nanos - a.nano) * 1e-9 * SR * effSpeed) / SR
    }

    /** Starts at [fromSeconds]. With countInPeriod > 0 and fromSeconds <= 0 you get a 4-click count-in first. */
    fun start(fromSeconds: Double, countInPeriod: Double = 0.0) {
        stop()
        finished = false
        val countIn = if (fromSeconds <= 0.0 && countInPeriod > 0.0)
            LongArray(4) { (-(4 - it) * countInPeriod * SR).toLong() } else LongArray(0)
        val start = if (countIn.isNotEmpty()) countIn[0] else (max(0.0, fromSeconds) * SR).toLong()

        val minBuf = AudioTrack.getMinBufferSize(SR, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val bufBytes = max(minBuf, 2048) * (if (speed == 1f) 2 else 4)
        val at = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(SR)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
            .setBufferSizeInBytes(bufBytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(if (speed == 1f) AudioTrack.PERFORMANCE_MODE_LOW_LATENCY else AudioTrack.PERFORMANCE_MODE_NONE)
            .build()
        effSpeed = 1f
        if (speed != 1f) {
            try { at.playbackParams = PlaybackParams().setSpeed(speed).setPitch(1f); effSpeed = speed } catch (_: Exception) {}
        }
        domScale = 1.0; scaleKnown = false; n0 = 0L; f0 = 0L
        anchor = Anchor(System.nanoTime() + (bufBytes / 4 * 1e9 / SR).toLong(), start.toDouble())
        track = at
        running = true
        thread = Thread({ loop(at, start, countIn) }, "drum-audio").also { it.start() }
    }

    /** Stops playback and returns the song position (seconds) where it stopped. */
    fun stop(): Double {
        val pos = songTimeAt(System.nanoTime())
        running = false
        try { thread?.join(1500) } catch (_: Exception) {}
        thread = null
        track?.let { try { it.pause(); it.flush(); it.release() } catch (_: Exception) {} }
        track = null
        return pos
    }

    private fun loop(at: AudioTrack, start: Long, countIn: LongArray) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val chunk = 256
        val buf = ShortArray(chunk * 2)
        val ts = AudioTimestamp()
        var pos = start
        var bi = beatFrames.indexOfFirst { it >= start }.let { if (it < 0) beatFrames.size else it }
        var ci = 0
        var cur: ShortArray? = null
        var cp = 0
        at.play()
        while (running) {
            val dOn = drumsOn
            val mOn = metronome
            for (i in 0 until chunk) {
                val f = pos + i
                var l = 0
                var r = 0
                if (f in 0 until frames) {
                    val b = f.toInt() * 2
                    l = backing[b].toInt(); r = backing[b + 1].toInt()
                    if (dOn) { l += drums[b]; r += drums[b + 1] }
                }
                while (ci < countIn.size && countIn[ci] <= f) { cur = if (ci == 0) clickHi else clickLo; cp = 0; ci++ }
                while (bi < beatFrames.size && beatFrames[bi] <= f) {
                    if (mOn && beatFrames[bi] > f - 1500) { cur = if (beatAccent[bi]) clickHi else clickLo; cp = 0 }
                    bi++
                }
                val c = cur
                if (c != null) { l += c[cp]; r += c[cp]; if (++cp >= c.size) cur = null }
                buf[2 * i] = l.coerceIn(-32768, 32767).toShort()
                buf[2 * i + 1] = r.coerceIn(-32768, 32767).toShort()
            }
            pos += chunk
            if (at.write(buf, 0, buf.size, AudioTrack.WRITE_BLOCKING) < 0) break
            updateClock(at, start, ts)
            if (pos > frames + SR) { finished = true; break }
        }
    }

    private fun updateClock(at: AudioTrack, start: Long, ts: AudioTimestamp) {
        if (!at.getTimestamp(ts) || ts.framePosition <= 0) return
        // With time-stretch active, some devices report output frames and some source frames.
        // Measure which one we're getting, once, so the clock is right either way.
        if (!scaleKnown && effSpeed < 0.95f) {
            if (n0 == 0L) {
                if (ts.framePosition > SR / 10) { n0 = ts.nanoTime; f0 = ts.framePosition }
            } else if (ts.nanoTime - n0 > 600_000_000L) {
                val rate = (ts.framePosition - f0) * 1e9 / (ts.nanoTime - n0) / SR
                domScale = if (abs(rate - effSpeed) < abs(rate - 1.0)) 1.0 else effSpeed.toDouble()
                scaleKnown = true
            }
        }
        anchor = Anchor(ts.nanoTime, start + ts.framePosition * domScale)
    }
}
