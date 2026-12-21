package com.drumtrainer

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast

object YouTube {
    private val link = Regex("(?:v=|youtu\\.be/|embed/|shorts/|live/)([A-Za-z0-9_-]{11})")
    private val bare = Regex("^[A-Za-z0-9_-]{11}$")
    fun parseId(s: String?): String? {
        val t = s?.trim() ?: return null
        if (bare.matches(t)) return t
        return link.find(t)?.groupValues?.get(1)
    }
}

/** Muted, looping, full-bleed YouTube player (official embedded player). Not synced to the song on purpose. */
@SuppressLint("SetJavaScriptEnabled")
class BackgroundVideo(ctx: Context) : WebView(ctx) {
    var onError: ((Int) -> Unit)? = null

    init {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        setBackgroundColor(Color.BLACK)
        isFocusable = false; isClickable = false; isLongClickable = false
        addJavascriptInterface(object {
            @JavascriptInterface fun err(code: Int) { post { onError?.invoke(code) } }
        }, "Android")
    }

    fun play(id: String) {
        val html = PAGE.replace("%ID%", id)
        loadDataWithBaseURL("https://drumtrainer.app/", html, "text/html", "utf-8", null)
    }

    fun blank() { stopLoading(); loadUrl("about:blank") }
    fun release() { stopLoading(); loadUrl("about:blank"); removeAllViews(); destroy() }

    private companion object {
        const val PAGE = """<!DOCTYPE html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
<style>html,body{margin:0;height:100%;background:#000;overflow:hidden}
#p{position:absolute;top:50%;left:50%;width:177.78vh;min-width:100vw;height:56.25vw;min-height:100vh;transform:translate(-50%,-50%);pointer-events:none}</style></head>
<body><div id="p"></div><script src="https://www.youtube.com/iframe_api"></script>
<script>var pl;function onYouTubeIframeAPIReady(){pl=new YT.Player('p',{videoId:'%ID%',playerVars:{autoplay:1,controls:0,mute:1,loop:1,playlist:'%ID%',playsinline:1,rel:0,modestbranding:1,disablekb:1,fs:0,iv_load_policy:3},events:{onReady:function(e){e.target.mute();e.target.playVideo();},onStateChange:function(e){if(e.data===0){pl.seekTo(0);pl.playVideo();}},onError:function(e){Android.err(e.data);}}});}</script></body></html>"""
    }
}

/** Opens YouTube search for the song; the person taps a video and presses "Use this video". */
@SuppressLint("SetJavaScriptEnabled")
class VideoPicker(
    private val act: MainActivity, query: String,
    private val onPick: (String) -> Unit, private val onCancel: () -> Unit
) : LinearLayout(act) {
    private val wv = WebView(act)
    private var candidate: String? = null
    private val useBtn: Button

    init {
        orientation = VERTICAL
        setBackgroundColor(Ui.BG)
        val bar = LinearLayout(act).apply {
            orientation = HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(act.dp(12) + act.safe(), act.dp(8) + act.safe(), act.dp(12) + act.safe(), act.dp(8))
        }
        bar.addView(act.button("Cancel") { onCancel() })
        useBtn = act.button("Tap a video first", true) { candidate?.let(onPick) }
        bar.addView(useBtn, lp(WRAP, WRAP).apply { leftMargin = act.dp(10) })
        bar.addView(act.button("Paste a link") { pasteDialog() }, lp(WRAP, WRAP).apply { leftMargin = act.dp(10) })
        addView(bar)
        addView(wv, lp(MATCH, 0, 1f))
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        wv.webViewClient = object : WebViewClient() {
            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                val watching = url != null && (url.contains("/watch") || url.contains("youtu.be/"))
                candidate = if (watching) YouTube.parseId(url) else null
                useBtn.text = if (candidate != null) "Use this video" else "Tap a video first"
            }
        }
        wv.loadUrl("https://m.youtube.com/results?search_query=" + Uri.encode(query))
    }

    private fun pasteDialog() {
        val et = EditText(act)
        et.hint = "https://youtu.be/..."
        AlertDialog.Builder(act).setTitle("Paste a YouTube link").setView(et)
            .setPositiveButton("Use") { _, _ ->
                val id = YouTube.parseId(et.text.toString())
                if (id != null) onPick(id)
                else Toast.makeText(act, "That doesn't look like a YouTube link", Toast.LENGTH_LONG).show()
            }.setNegativeButton("Cancel", null).show()
    }

    fun back(): Boolean { if (wv.canGoBack()) { wv.goBack(); return true }; return false }
    fun release() { wv.stopLoading(); wv.loadUrl("about:blank"); wv.destroy() }
}
