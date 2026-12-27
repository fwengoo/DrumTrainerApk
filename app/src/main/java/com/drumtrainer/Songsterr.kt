package com.drumtrainer

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Songsterr inside the app: you search, sign in and use Songsterr's own Export menu as normal;
 * any MIDI or audio file it hands over is caught here, and "Add to library" imports them.
 */
class SongsterrScreen(private val act: MainActivity) : Screen {
    override val root = FrameLayout(act)
    private val wv = WebView(act)
    private val dir = File(act.cacheDir, "songsterr").apply { deleteRecursively(); mkdirs() }
    private val DESKTOP_UA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
    private var midi: File? = null
    private var audio: File? = null
    private val midiChip: TextView
    private val audioChip: TextView
    private val addBtn: android.widget.Button
    private val hint: TextView

    private val clearHint = Runnable { hint.visibility = View.GONE }
    /** Shows a message over the page for a few seconds, so it never sits on top of Songsterr's controls. */
    private fun say(msg: String, seconds: Int = 6) {
        hint.text = msg; hint.visibility = View.VISIBLE
        hint.removeCallbacks(clearHint); hint.postDelayed(clearHint, seconds * 1000L)
    }

    private fun refresh() {
        midiChip.text = if (midi != null) "MIDI \u2713" else "MIDI"
        midiChip.setTextColor(if (midi != null) Ui.ACC else Ui.DIM)
        audioChip.text = if (audio != null) "Audio \u2713" else "Audio"
        audioChip.setTextColor(if (audio != null) Ui.ACC else Ui.DIM)
        addBtn.isEnabled = midi != null
        addBtn.alpha = if (midi != null) 1f else 0.4f
        if (midi != null) say(if (audio == null) "Got the MIDI. Export the MP3 or WAV as well for music, or tap Add to library for a click track." else "Got both files. Tap Add to library.")
    }
    }

    private fun saved(f: File) {
        val n = f.name
        if (SongImport.isMidi(n)) midi = f else if (SongImport.isAudio(n)) audio = f else { f.delete(); return }
        act.runOnUiThread { refresh(); Toast.makeText(act, "Received ${f.name}", Toast.LENGTH_SHORT).show() }
    }

    private fun extFor(mime: String?, name: String): String {
        val m = (mime ?: "").lowercase()
        return when {
            SongImport.isMidi(name) || SongImport.isAudio(name) -> ""
            "midi" in m || "mid" in m -> ".mid"
            "mpeg" in m || "mp3" in m -> ".mp3"
            "wav" in m -> ".wav"
            "ogg" in m -> ".ogg"
            "mp4" in m || "m4a" in m || "aac" in m -> ".m4a"
            "flac" in m -> ".flac"
            else -> ""
        }
    }

    private fun clean(name: String) = name.replace(Regex("[^A-Za-z0-9 _.()-]"), "_")

    private fun fetch(url: String, ua: String, disposition: String?, mime: String?) {
        Thread {
            try {
                val c = URL(url).openConnection() as HttpURLConnection
                c.setRequestProperty("User-Agent", ua)
                CookieManager.getInstance().getCookie(url)?.let { c.setRequestProperty("Cookie", it) }
                c.connectTimeout = 15000; c.readTimeout = 60000
                if (c.responseCode !in 200..299) throw RuntimeException("Songsterr said ${c.responseCode}")
                val type = c.contentType ?: mime
                var name = clean(URLUtil.guessFileName(url, disposition, type))
                name += extFor(type, name)
                val f = File(dir, name)
                c.inputStream.use { i -> f.outputStream().use { i.copyTo(it) } }
                saved(f)
            } catch (e: Exception) {
                act.runOnUiThread { Toast.makeText(act, "Download failed: ${e.message}", Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    private inner class Bridge {
        @JavascriptInterface fun blob(b64: String, mime: String, name: String) {
            try {
                var n = clean(name.ifBlank { "songsterr" }); n += extFor(mime, n)
                val f = File(dir, n)
                f.writeBytes(Base64.decode(b64, Base64.DEFAULT))
                saved(f)
            } catch (e: Exception) {
                act.runOnUiThread { Toast.makeText(act, "Download failed: ${e.message}", Toast.LENGTH_LONG).show() }
            }
        }
    }

    private var desktop = true
    private var zoom = 100

    /** Desktop site has the Export menu; the phone site is easier to find the sign-in on. Flip if you can't see something. */
    private fun applyView() {
        wv.settings.userAgentString = if (desktop) DESKTOP_UA else null
        wv.settings.textZoom = zoom
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setup() {
        val s = wv.settings
        s.javaScriptEnabled = true; s.domStorageEnabled = true
        s.setSupportZoom(true); s.builtInZoomControls = true; s.displayZoomControls = false
        s.useWideViewPort = true; s.loadWithOverviewMode = true
        // the full website (not the phone version) is the one with the Export menu
        applyView()
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
        wv.addJavascriptInterface(Bridge(), "DrumApp")
        wv.webChromeClient = WebChromeClient()
        wv.webViewClient = object : WebViewClient() {
            override fun onPageStarted(v: WebView, u: String, f: Bitmap?) { }
            override fun onReceivedError(v: WebView, r: android.webkit.WebResourceRequest, e: android.webkit.WebResourceError) {
                if (r.isForMainFrame) say("Couldn't load that page (${e.description}). Check the internet connection, then tap Home.", 15)
            }
        }
        wv.setDownloadListener { url, ua, disposition, mime, _ ->
            if (url.startsWith("blob:")) {
                val js = "fetch('$url').then(r=>r.blob()).then(b=>{var fr=new FileReader();fr.onload=function(){" +
                    "DrumApp.blob(fr.result.split(',')[1], b.type||'${mime ?: ""}', '${(URLUtil.guessFileName(url, disposition, mime)).replace("'", "")}');};fr.readAsDataURL(b);});"
                act.runOnUiThread { wv.evaluateJavascript(js, null) }
            } else fetch(url, ua, disposition, mime)
        }
        wv.loadUrl("https://www.songsterr.com/")
    }

    init {
        root.background = PartyDrawable()
        val barH = act.dp(60) + act.safe()
        // the page fills everything under one compact control bar
        root.addView(wv, FrameLayout.LayoutParams(-1, -1).apply { topMargin = barH })
        val bar = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(act.dp(12) + act.safe(), act.safe(), act.dp(12) + act.safe(), 0)
            setBackgroundColor(Ui.BG)
        }
        fun small(t: String, filled: Boolean = false, onClick: (android.widget.Button) -> Unit): android.widget.Button =
            act.button(t, filled) { }.also { b ->
                b.setOnClickListener { onClick(b) }
                b.minHeight = act.dp(44); b.minimumHeight = act.dp(44)
                b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f * act.uiScale())
                bar.addView(b, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = act.dp(6) })
            }
        small("Back") { onBack() }
        small("Home") { wv.loadUrl("https://www.songsterr.com/") }
        small("Phone view") { b ->
            desktop = !desktop; applyView(); b.text = if (desktop) "Phone view" else "Desktop view"; wv.reload()
        }
        small("A+") { zoom = minOf(250, zoom + 25); applyView() }
        small("A-") { zoom = maxOf(50, zoom - 25); applyView() }
        midiChip = act.label("MIDI", 13f, Ui.DIM, true); audioChip = act.label("Audio", 13f, Ui.DIM, true)
        bar.addView(midiChip, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = act.dp(10) })
        bar.addView(audioChip, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = act.dp(10) })
        bar.addView(View(act), LinearLayout.LayoutParams(0, 1, 1f))
        addBtn = act.button("Add to library", true) { addToLibrary() }
        addBtn.minHeight = act.dp(44); addBtn.minimumHeight = act.dp(44)
        addBtn.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f * act.uiScale())
        bar.addView(addBtn)
        root.addView(bar, FrameLayout.LayoutParams(-1, barH, Gravity.TOP))
        hint = act.label("", 12f, Ui.TEXT)
        hint.setBackgroundColor(Color.argb(220, 18, 19, 22)); hint.setPadding(act.dp(14), act.dp(6), act.dp(14), act.dp(6))
        root.addView(hint, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = act.dp(10) })
        refresh()
        hint.visibility = View.GONE
        setup()
    }

    private fun addToLibrary() {
        val m = midi ?: return
        addBtn.isEnabled = false
        val a = audio
        Thread {
            val e = SongImport.importMidi(act, Uri.fromFile(m), a?.let { Uri.fromFile(it) })
            act.runOnUiThread {
                if (e == null) {
                    Toast.makeText(act, "Added to your library" + if (a == null) " (click track only, no audio)" else "", Toast.LENGTH_LONG).show()
                    act.showLibrary()
                } else { Toast.makeText(act, e, Toast.LENGTH_LONG).show(); refresh() }
            }
        }.start()
    }

    override fun onBack() { if (wv.canGoBack()) wv.goBack() else act.showLibrary() }
    override fun onPause() { wv.onPause() }
    override fun onResume() { wv.onResume() }
    override fun destroy() { wv.stopLoading(); wv.destroy(); dir.deleteRecursively() }
}
