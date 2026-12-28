package com.drumtrainer

import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.exp

/** The 3D scrolling note highway. The song clock comes from [Session.visualTime] at the moment each frame is drawn. */
class Highway : GLSurfaceView.Renderer {
    @Volatile var session: Session? = null
    /** 1 = solid road; below 1 the road is see-through so a video behind it shows. */
    @Volatile var backdropAlpha = 1f

    private companion object {
        const val COLW = 0.5f
        const val HW = Lane.COLUMNS * COLW / 2f
        const val LOOK = 3.6          // seconds of song visible ahead
        const val SCROLL = 3.0f       // world units per song-second
        const val ZFAR = (LOOK * SCROLL).toFloat()
        const val MAXV = 90000
        const val PLAIN = 0f; const val PAD = 1f; const val DISC = 2f; const val BAR = 3f

        const val VS = """#version 300 es
uniform mat4 uMVP;
layout(location=0) in vec3 aPos;
layout(location=1) in vec4 aCol;
layout(location=2) in vec2 aUV;
layout(location=3) in float aShape;
out vec4 vCol; out vec2 vUV; out float vShape;
void main(){ vCol=aCol; vUV=aUV; vShape=aShape; gl_Position=uMVP*vec4(aPos,1.0); }"""

        const val FS = """#version 300 es
precision mediump float;
in vec4 vCol; in vec2 vUV; in float vShape;
out vec4 o;
void main(){
  vec2 p = vUV*2.0-1.0; float a = 1.0; vec3 c = vCol.rgb;
  if (vShape > 0.5 && vShape < 1.5) {
    vec2 q = abs(p) - vec2(0.45, 0.30); float d = length(max(q, 0.0)) - 0.45;
    a = 1.0 - smoothstep(-0.02, 0.12, d);
    c *= 0.72 + 0.4*(1.0 - abs(p.y));
    c = mix(c, vec3(1.0), 0.28*smoothstep(0.7, 0.0, length(p)));
  } else if (vShape > 1.5 && vShape < 2.5) {
    float r = length(p); a = 1.0 - smoothstep(0.88, 1.0, r);
    float ring = smoothstep(0.35, 0.45, r)*(1.0 - smoothstep(0.5, 0.62, r));
    c = mix(c, vec3(1.0), 0.5*ring + 0.22*(1.0 - r));
  } else if (vShape > 2.5) {
    a = 1.0 - smoothstep(0.6, 1.0, abs(p.y));
    c = mix(c, vec3(1.0), 0.35*(1.0 - abs(p.y)));
  }
  o = vec4(c, vCol.a * a);
}"""
    }

    private val verts = FloatArray(MAXV * 10)
    private var n = 0
    private val fb = ByteBuffer.allocateDirect(MAXV * 10 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private var prog = 0
    private var vbo = 0
    private var mvpLoc = 0
    private val proj = FloatArray(16)
    private val view = FloatArray(16)
    private val vp = FloatArray(16)

    private fun compile(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src); GLES20.glCompileShader(s)
        val ok = IntArray(1); GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) throw RuntimeException("Shader error: " + GLES20.glGetShaderInfoLog(s))
        return s
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0.07f, 0.075f, 0.09f, 1f)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFuncSeparate(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA, GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, compile(GLES20.GL_VERTEX_SHADER, VS))
        GLES20.glAttachShader(prog, compile(GLES20.GL_FRAGMENT_SHADER, FS))
        GLES20.glLinkProgram(prog)
        mvpLoc = GLES20.glGetUniformLocation(prog, "uMVP")
        val b = IntArray(1); GLES20.glGenBuffers(1, b, 0); vbo = b[0]
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        GLES20.glViewport(0, 0, w, h)
        Matrix.perspectiveM(proj, 0, 50f, w.toFloat() / h, 0.1f, 80f)
        Matrix.setLookAtM(view, 0, 0f, 2.5f, 3.0f, 0f, 0f, -3.2f, 0f, 1f, 0f)     // hit line sits about 15% up from the bottom edge
        Matrix.multiplyMM(vp, 0, proj, 0, view, 0)
    }

    private fun fade(z: Float): Float = if (z >= -3.5f) 1f else ((ZFAR + z) / (ZFAR - 3.5f)).coerceIn(0f, 1f)

    private var yOff = 0f

    private fun vtx(x: Float, z: Float, c: FloatArray, a: Float, u: Float, v: Float, shape: Float) {
        if (n >= MAXV) return
        val o = n * 10
        verts[o] = x; verts[o + 1] = yOff; verts[o + 2] = z
        verts[o + 3] = c[0]; verts[o + 4] = c[1]; verts[o + 5] = c[2]; verts[o + 6] = a
        verts[o + 7] = u; verts[o + 8] = v; verts[o + 9] = shape
        n++
    }

    /** Flat quad on the highway. z0 is the near edge, z1 the far edge. */
    private fun quad(x0: Float, x1: Float, z0: Float, z1: Float, c: FloatArray, alpha: Float, shape: Float = PLAIN) {
        val a = alpha * fade((z0 + z1) / 2f)
        if (a <= 0.003f) return
        vtx(x0, z0, c, a, 0f, 0f, shape); vtx(x1, z0, c, a, 1f, 0f, shape); vtx(x1, z1, c, a, 1f, 1f, shape)
        vtx(x0, z0, c, a, 0f, 0f, shape); vtx(x1, z1, c, a, 1f, 1f, shape); vtx(x0, z1, c, a, 0f, 1f, shape)
    }

    private fun colX(col: Int) = -HW + (col + 0.5f) * COLW

    private val white = floatArrayOf(1f, 1f, 1f)
    private val asphalt = floatArrayOf(0.075f, 0.08f, 0.10f)
    private val pink = floatArrayOf(0.784f, 0.898f, 0.165f)
    private val grey = floatArrayOf(0.5f, 0.52f, 0.6f)

    private val shade = FloatArray(3)

    /** One drum gem; [scale] > 1 is used for hit flashes. [solid] stacks layers so the gem looks like a thick puck. */
    private fun gem(lane: Int, z: Float, c: FloatArray, alpha: Float, scale: Float = 1f, solid: Boolean = false) {
        if (!solid) { flat(lane, z, c, alpha, scale); return }
        val layers = 4
        val height = if (lane == Lane.KICK) 0.03f else 0.07f
        for (k in 0 until layers) {
            val f = k / (layers - 1).toFloat()
            val m = 0.30f + 0.70f * f * f              // sides dark, top bright
            shade[0] = c[0] * m; shade[1] = c[1] * m; shade[2] = c[2] * m
            yOff = height * f
            flat(lane, z, shade, alpha, scale)
        }
        yOff = 0f
    }

    private fun flat(lane: Int, z: Float, c: FloatArray, alpha: Float, scale: Float) {
        if (lane == Lane.KICK) {
            val w = HW * 0.97f * scale; val d = 0.055f * scale
            quad(-w, w, z + d, z - d, c, alpha, BAR)
            return
        }
        val x = colX(Lane.COLUMN[lane])
        when (lane) {
            2 -> { val w = COLW * 0.46f * scale; val d = 0.10f * scale; quad(x - w, x + w, z + d, z - d, c, alpha, DISC) }
            6, 7 -> { val w = COLW * 0.5f * scale; val d = 0.12f * scale; quad(x - w, x + w, z + d, z - d, c, alpha, DISC) }
            else -> { val w = COLW * 0.46f * scale; val d = 0.13f * scale; quad(x - w, x + w, z + d, z - d, c, alpha, PAD) }
        }
    }

    override fun onDrawFrame(gl: GL10?) {
        val ba = backdropAlpha
        val s0 = session
        val now = System.nanoTime()
        val pulse = if (s0 != null) beatPulse(s0.chart.beats, s0.visualTime(now)) else 0f
        GLES20.glClearColor(0.07f + 0.03f * pulse, 0.075f + 0.04f * pulse, 0.09f + 0.03f * pulse, if (ba < 1f) 0f else 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        val s = s0 ?: return
        val t = s.visualTime(now)
        n = 0

        // road + lane tints + separators
        quad(-HW - 0.06f, HW + 0.06f, 0.9f, -ZFAR, asphalt, ba)
        for (c in 0 until Lane.COLUMNS) {
            val rgb = Lane.RGB[Lane.COLUMN_LANE[c]]
            quad(-HW + c * COLW, -HW + (c + 1) * COLW, 0.9f, -ZFAR, rgb, 0.11f + 0.07f * pulse)
        }
        for (c in 0..Lane.COLUMNS) {
            val x = -HW + c * COLW
            quad(x - 0.007f - 0.004f * pulse, x + 0.007f + 0.004f * pulse, 0.9f, -ZFAR, grey, 0.35f + 0.3f * pulse)
        }
        quad(-HW - 0.07f, -HW - 0.02f, 0.9f, -ZFAR, pink, 0.75f + 0.25f * pulse)
        quad(HW + 0.02f, HW + 0.07f, 0.9f, -ZFAR, pink, 0.75f + 0.25f * pulse)

        // beat lines
        val beats = s.chart.beats
        var bi = lowerBound(beats, t - 0.3)
        while (bi < beats.size && beats[bi] <= t + LOOK) {
            val z = -((beats[bi] - t) * SCROLL).toFloat()
            val down = s.chart.beatDown[bi]
            quad(-HW, HW, z + (if (down) 0.016f else 0.009f), z - (if (down) 0.016f else 0.009f), white, if (down) 0.5f else 0.2f)
            bi++
        }

        // strike zone: receptors + hit line
        for (lane in 0 until 8) {
            val age = (now - s.flashNs[lane]) / 1e6f
            val live = age in 0f..220f
            val rgb = Lane.RGB[lane]
            if (lane == Lane.KICK) gem(lane, 0f, rgb, 0.22f + if (live) 0.7f * (1f - age / 220f) else 0f)
            else gem(lane, 0f, rgb, 0.28f + if (live) 0.7f * (1f - age / 220f) else 0f)
            if (live) {
                val q = s.flashQ[lane]
                val burst = if (q == 3) white else if (q == 2) floatArrayOf(0.5f, 1f, 0.6f) else rgb
                gem(lane, 0f, burst, 0.75f * (1f - age / 220f), 1f + age / 220f * 1.5f)
            }
        }
        quad(-HW - 0.14f, HW + 0.14f, 0.20f, -0.20f, pink, 0.14f + 0.22f * pulse)          // soft glow
        quad(-HW - 0.08f, HW + 0.08f, 0.085f + 0.015f * pulse, -0.085f - 0.015f * pulse, pink, 0.60f)   // lime band
        quad(-HW - 0.08f, HW + 0.08f, 0.045f + 0.012f * pulse, -0.045f - 0.012f * pulse, white, 1.0f)   // bright core

        // notes, far to near; the kick bars go underneath the pads
        val nt = s.noteT; val nl = s.noteLane
        val st = s.scoring.state
        val lo = lowerBound(nt, t - 0.25)
        var hi = lo
        while (hi < nt.size && nt[hi] <= t + LOOK) hi++
        for (pass in 0..1) {
            var i = hi - 1
            while (i >= lo) {
                val kick = nl[i] == Lane.KICK
                if ((pass == 0) == kick && st[i].toInt() != 1) {
                    val z = -((nt[i] - t) * SCROLL).toFloat()
                    if (st[i].toInt() == 2) gem(nl[i], z, grey, 0.3f)
                    else {
                        gem(nl[i], z, Lane.RGB[nl[i]], 0.30f, if (kick) 1.12f else 1.45f)   // soft glow halo
                        gem(nl[i], z, Lane.RGB[nl[i]], 1f, 1f, true)
                    }
                }
                i--
            }
        }

        // upload + draw
        fb.clear(); fb.put(verts, 0, n * 10); fb.position(0)
        GLES20.glUseProgram(prog)
        GLES20.glUniformMatrix4fv(mvpLoc, 1, false, vp, 0)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, n * 40, fb, GLES20.GL_DYNAMIC_DRAW)
        GLES20.glVertexAttribPointer(0, 3, GLES20.GL_FLOAT, false, 40, 0)
        GLES20.glVertexAttribPointer(1, 4, GLES20.GL_FLOAT, false, 40, 12)
        GLES20.glVertexAttribPointer(2, 2, GLES20.GL_FLOAT, false, 40, 28)
        GLES20.glVertexAttribPointer(3, 1, GLES20.GL_FLOAT, false, 40, 36)
        for (a in 0..3) GLES20.glEnableVertexAttribArray(a)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, n)
    }

    /** 1.0 right on a beat, fading quickly to 0: drives the glow that pumps with the music. */
    private fun beatPulse(beats: DoubleArray, t: Double): Float {
        if (beats.size < 2 || t < beats[0]) return 0f
        val i = lowerBound(beats, t + 1e-6) - 1
        if (i < 0 || i >= beats.size - 1) return 0f
        val period = beats[i + 1] - beats[i]
        if (period <= 0.0) return 0f
        return exp(-((t - beats[i]) / period).toFloat() * 5f)
    }

    private fun lowerBound(a: DoubleArray, x: Double): Int {
        var lo = 0; var hi = a.size
        while (lo < hi) { val m = (lo + hi) ushr 1; if (a[m] < x) lo = m + 1 else hi = m }
        return lo
    }
}
