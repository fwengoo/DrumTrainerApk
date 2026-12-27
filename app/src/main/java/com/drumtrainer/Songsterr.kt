package com.drumtrainer

import android.annotation.SuppressLint
import android.graphics.Bitmap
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
    override val root = LinearLayout(act)
    private val wv = WebView(act)
    private val dir = File(act.cacheDir, "songsterr").apply { deleteRecursively(); mkdirs() }
    private var desktop = true
    private val DESKTOP_UA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
    private var midi: File? = null
    private var audio: File? = null
    private val midiChip: TextView
    private val audioChip: TextView
    private val addBtn: android.widget.Button
    private val hint: TextView

    private fun refresh() {
        midiChip.text = if (midi != null) "MIDI \u2713" else "MIDI"
        midiChip.setTextColor(if (midi != null) Ui.ACC else Ui.DIM)
        audioChip.text = if (audio != null) "Audio \u2713" else "Audio (optional)"
        audioChip.setTextColor(if (audio != null) Ui.ACC else Ui.DIM)
        addBtn.isEnabled = midi != null
        addBtn.alpha = if (midi != null) 1f else 0.4f
        hint.text = when {
            midi == null -> "Find a song, then use Export (Songsterr Plus) and choose MIDI. Add audio too if you want the music."
            audio == null -> "Got the MIDI. Export the MP3 or WAV as well for music, or tap Add to library for a click track."
            else -> "Got both files. Tap Add to library."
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
    private val desktopUa = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

    /** Desktop site has the Export menu; the phone site is easier to find the sign-in on. Flip if you can't see something. */
    private fun applyView() {
        wv.settings.userAgentString = if (desktop) desktopUa else null
        wv.settings.textZoom = zoom
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setup() {
        val s = wv.settings
        s.javaScriptEnabled = true; s.domStorageEnabled = true
        s.setSupportZoom(true); s.builtInZoomControls = true; s.displayZoomControls = false
        s.useWideViewPort = true; s.loadWithOverviewMode = true
        // the full website (not the phone version) is the one with the Export menu
        s.userAgentString = DESKTOP_UA
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
        wv.addJavascriptInterface(Bridge(), "DrumApp")
        wv.webChromeClient = WebChromeClient()
        wv.webViewClient = object : WebViewClient() {
            override fun onPageStarted(v: WebView, u: String, f: Bitmap?) { }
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
        root.orientation = LinearLayout.VERTICAL
        root.background = PartyDrawable()
        val bar = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(act.dp(16) + act.safe(), act.dp(8) + act.safe(), act.dp(16) + act.safe(), act.dp(8))
        }
        bar.addView(act.button("Back") { onBack() })
        val viewBtn = act.button("Phone view") { }
        viewBtn.setOnClickListener {
            desktop = !desktop; applyView(); viewBtn.text = if (desktop) "Phone view" else "Desktop view"; wv.reload()
        }
        bar.addView(viewBtn, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = act.dp(8) })
        bar.addView(act.button("Home") { wv.loadUrl("https://www.songsterr.com/") }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = act.dp(8) })
        bar.addView(act.button("A+") { zoom = minOf(250, zoom + 25); applyView() }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = act.dp(8) })
        bar.addView(act.button("A-") { zoom = maxOf(50, zoom - 25); applyView() }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = act.dp(8) })
        midiChip = act.label("MIDI", 14f, Ui.DIM, true); audioChip = act.label("Audio (optional)", 14f, Ui.DIM, true)
        bar.addView(midiChip, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = act.dp(16) })
        bar.addView(audioChip, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = act.dp(14) })
        hint = act.label("", 12f, Ui.DIM)
        bar.addView(hint, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = act.dp(16); rightMargin = act.dp(12) })
        addBtn = act.button("Add to library", true) { addToLibrary() }
        bar.addView(addBtn)
        root.addView(bar, LinearLayout.LayoutParams(-1, -2))
        // page controls: if the sign-in link is hidden, switch between the desktop and phone versions or zoom
        val tools = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(act.dp(16) + act.safe(), 0, act.dp(16) + act.safe(), act.dp(8))
        }
        fun tool(t: String, onClick: (android.widget.Button) -> Unit) = act.button(t) { }.also { b ->
            b.setOnClickListener { onClick(b) }
            b.minHeight = act.dp(38); b.minimumHeight = act.dp(38)
            tools.addView(b, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = act.dp(8) })
        }
        tool("Home") { wv.loadUrl("https://www.songsterr.com/") }
        tool("Reload") { wv.reload() }
        tool("Phone site") { b ->
            desktop = !desktop
            wv.settings.userAgentString = if (desktop) DESKTOP_UA else null
            wv.settings.useWideViewPort = desktop; wv.settings.loadWithOverviewMode = desktop
            b.text = if (desktop) "Phone site" else "Desktop site"
            wv.reload()
        }
        tool("Bigger") { wv.settings.textZoom = minOf(wv.settings.textZoom + 20, 220) }
        tool("Smaller") { wv.settings.textZoom = maxOf(wv.settings.textZoom - 20, 60) }
        root.addView(tools, LinearLayout.LayoutParams(-1, -2))
        root.addView(wv, LinearLayout.LayoutParams(-1, 0, 1f))
        refresh()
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
