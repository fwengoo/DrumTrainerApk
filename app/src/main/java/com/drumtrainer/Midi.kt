package com.drumtrainer

import android.content.Context
import android.media.midi.*
import android.os.Handler
import android.os.Looper

/**
 * MIDI note -> lane map. Starts as General MIDI (covers Alesis Nitro defaults: kick 36, snare 38/40,
 * hats 42/46, toms 48/45/43, crash 49/57, ride 51/53) and is edited by the Kit setup wizard.
 */
object Kit {
    private val map = java.util.concurrent.ConcurrentHashMap<Int, Int>()
    private val defaults = HashMap<Int, Int>().apply {
        for (n in intArrayOf(35, 36)) put(n, 0)
        for (n in intArrayOf(37, 38, 39, 40)) put(n, 1)
        for (n in intArrayOf(22, 26, 42, 46)) put(n, 2)          // 44 (hat pedal) is ignored unless you map it
        for (n in intArrayOf(48, 50)) put(n, 3)
        for (n in intArrayOf(45, 47)) put(n, 4)
        for (n in intArrayOf(41, 43)) put(n, 5)
        for (n in intArrayOf(49, 52, 55, 57)) put(n, 6)
        for (n in intArrayOf(51, 53, 59)) put(n, 7)
    }
    init { map.putAll(defaults) }

    fun laneFor(note: Int): Int = map[note] ?: -1
    fun notesFor(lane: Int): List<Int> = map.filter { it.value == lane }.keys.sorted()

    /** Gives [notes] to [lane] exclusively: they are taken off any other lane, and the lane's old notes are dropped. */
    fun assign(lane: Int, notes: Collection<Int>) {
        map.entries.removeAll { it.value == lane || it.key in notes }
        for (n in notes) map[n] = lane
    }

    fun reset() { map.clear(); map.putAll(defaults) }

    fun load(ctx: Context) {
        val s = ctx.getSharedPreferences("drum", Context.MODE_PRIVATE).getString("kitmap", null) ?: return
        map.clear()
        for (p in s.split(",")) {
            val kv = p.split(":")
            if (kv.size == 2) map[kv[0].toInt()] = kv[1].toInt()
        }
    }

    fun save(ctx: Context) {
        ctx.getSharedPreferences("drum", Context.MODE_PRIVATE).edit()
            .putString("kitmap", map.entries.joinToString(",") { "${it.key}:${it.value}" }).apply()
    }

    /** Only called once the wizard has genuinely heard a kit. The new key ignores any flag set by older builds. */
    fun markDone(ctx: Context) {
        ctx.getSharedPreferences("drum", Context.MODE_PRIVATE).edit().putBoolean("kit_done_v2", true).apply()
    }
}

class MidiInput(ctx: Context, private val onHit: (note: Int, velocity: Int, nanos: Long) -> Unit) {
    private val mm = ctx.getSystemService(Context.MIDI_SERVICE) as MidiManager
    private val handler = Handler(Looper.getMainLooper())
    @Volatile var status = "No drum kit found. Plug it into the phone with a USB cable."
    @Volatile var connected = false
    @Volatile var onStatus: ((String) -> Unit)? = null
    private var device: MidiDevice? = null
    private val ports = ArrayList<MidiOutputPort>()

    private val receiver = object : MidiReceiver() {
        override fun onSend(msg: ByteArray, offset: Int, count: Int, timestamp: Long) {
            val ts = if (timestamp != 0L) timestamp else System.nanoTime()
            var i = offset
            val end = offset + count
            while (i < end) {
                val st = msg[i].toInt() and 0xFF
                if (st < 0x80) { i++; continue }
                val type = st and 0xF0
                val len = when (type) { 0xC0, 0xD0 -> 2; 0xF0 -> 1; else -> 3 }
                if (type == 0x90 && i + 2 < end) {
                    val note = msg[i + 1].toInt() and 0x7F
                    val vel = msg[i + 2].toInt() and 0x7F
                    if (vel > 0) onHit(note, vel, ts)
                }
                i += len
            }
        }
    }

    private val cb = object : MidiManager.DeviceCallback() {
        override fun onDeviceAdded(info: MidiDeviceInfo) { tryOpen(info) }
        override fun onDeviceRemoved(info: MidiDeviceInfo) {
            if (device?.info?.id == info.id) { close(); set(false, "Kit unplugged. Plug it back in.") }
        }
    }

    private fun set(ok: Boolean, s: String) { connected = ok; status = s; onStatus?.invoke(s) }

    @Suppress("DEPRECATION")
    fun start() {
        mm.registerDeviceCallback(cb, handler)
        for (d in mm.devices) tryOpen(d)
    }

    fun stop() { mm.unregisterDeviceCallback(cb); close() }

    private fun tryOpen(info: MidiDeviceInfo) {
        if (info.outputPortCount < 1 || device != null) return
        // only real kits count: USB or Bluetooth, not the tablet's own virtual MIDI ports
        if (info.type != MidiDeviceInfo.TYPE_USB && info.type != MidiDeviceInfo.TYPE_BLUETOOTH) return
        val name = info.properties.getString(MidiDeviceInfo.PROPERTY_NAME) ?: "MIDI device"
        mm.openDevice(info, { dev ->
            if (dev == null) { set(false, "Couldn't open $name. Unplug and replug it."); return@openDevice }
            device = dev
            for (i in 0 until info.outputPortCount) dev.openOutputPort(i)?.let { it.connect(receiver); ports.add(it) }
            set(true, "Connected: $name")
        }, handler)
    }

    private fun close() {
        for (p in ports) try { p.disconnect(receiver); p.close() } catch (_: Exception) {}
        ports.clear()
        try { device?.close() } catch (_: Exception) {}
        device = null
    }
}
