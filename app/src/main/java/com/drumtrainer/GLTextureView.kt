package com.drumtrainer

import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLExt
import android.view.TextureView

/**
 * Hosts the [Highway] renderer on a transparent TextureView so a video can sit behind it
 * (a normal GLSurfaceView would punch a hole through anything underneath).
 */
class GLTextureView(ctx: Context, private val renderer: Highway) : TextureView(ctx), TextureView.SurfaceTextureListener {
    private var thread: RenderThread? = null
    @Volatile var paused = false

    init { surfaceTextureListener = this; isOpaque = false }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) { thread = RenderThread(st, w, h).also { it.start() } }
    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) { thread?.resize(w, h) }
    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean { thread?.finish(); thread = null; return true }
    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}

    /** 4K TVs render at 1920 wide and get scaled up: plenty sharp for this scene, far cheaper. */
    private fun scaled(w: Int, h: Int): Pair<Int, Int> = if (w > 2200) Pair(1920, 1920 * h / w) else Pair(w, h)

    private inner class RenderThread(private val st: SurfaceTexture, w0: Int, h0: Int) : Thread("highway-gl") {
        @Volatile private var running = true
        @Volatile private var w = w0
        @Volatile private var h = h0
        @Volatile private var dirty = false
        fun resize(nw: Int, nh: Int) { w = nw; h = nh; dirty = true }
        fun finish() { running = false; try { join(800) } catch (_: InterruptedException) {} }

        override fun run() {
            val dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val ver = IntArray(2)
            EGL14.eglInitialize(dpy, ver, 0, ver, 1)
            val attrs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR, EGL14.EGL_NONE
            )
            val cfgs = arrayOfNulls<EGLConfig>(1)
            val num = IntArray(1)
            EGL14.eglChooseConfig(dpy, attrs, 0, cfgs, 0, 1, num, 0)
            val cfg = cfgs[0] ?: return
            val ctx = EGL14.eglCreateContext(dpy, cfg, EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
            val (sw, sh) = scaled(w, h)
            st.setDefaultBufferSize(sw, sh)
            val surf = EGL14.eglCreateWindowSurface(dpy, cfg, st, intArrayOf(EGL14.EGL_NONE), 0)
            EGL14.eglMakeCurrent(dpy, surf, surf, ctx)
            renderer.onSurfaceCreated(null, null)
            renderer.onSurfaceChanged(null, sw, sh)
            while (running) {
                if (dirty) {
                    dirty = false
                    val (a, b) = scaled(w, h)
                    st.setDefaultBufferSize(a, b)
                    renderer.onSurfaceChanged(null, a, b)
                }
                if (paused) { Thread.sleep(50); continue }
                renderer.onDrawFrame(null)
                EGL14.eglSwapBuffers(dpy, surf)
            }
            EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(dpy, surf)
            EGL14.eglDestroyContext(dpy, ctx)
            EGL14.eglTerminate(dpy)
        }
    }
}
