package app.hapi.companion.feature.remote

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONObject

private class PreviewEvents(private val link: RemoteLink, private val generation: Int) {
    private val main = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun emit(kind: String, value: String) {
        if (value.length > 905000) return
        main.post {
            if (!link.connected || generation != link.generation) return@post
            when (kind) {
                "offer" -> if (value.length <= 32768) link.offer = value
                "image" -> link.directImage(value)
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun PreviewPeer(link: RemoteLink) {
    key(link.generation) {
        AndroidView(modifier = Modifier.size(1.dp), factory = { context ->
            WebView(context).apply {
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.javaScriptEnabled = true
                settings.blockNetworkLoads = true
                setBackgroundColor(0)
                addJavascriptInterface(PreviewEvents(link, link.generation), "Peak")
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                    override fun onPageFinished(view: WebView, url: String) {
                        view.evaluateJavascript("start().catch(reset);void 0", null)
                    }
                }
                val html = context.assets.open("peak-peer.html").bufferedReader().use { it.readText() }
                loadDataWithBaseURL("https://peak.invalid/", html, "text/html", "UTF-8", null)
            }
        }, update = { page ->
            val answer = link.answer
            if (answer != null && page.tag != answer) {
                page.tag = answer
                page.evaluateJavascript("answer(" + JSONObject.quote(answer) + ")", null)
            }
        }, onRelease = {
            it.removeJavascriptInterface("Peak")
            it.destroy()
        })
    }
}
