package app.hapi.companion.feature.remote

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONObject

private class PreviewEvents(private val link: RemoteLink, private val key: String) {
    private val main = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun emit(kind: String, value: String) {
        if (value.length > 32768) return
        main.post {
            if (!link.connected || key != link.offerKey) return@post
            when (kind) {
                "offer" -> link.offer = value
                "video" -> link.directVideo(value)
                "avc" -> link.allowRelay(value == "yes")
                "relayed" -> link.relayedVideo(value)
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun rememberPreviewPeer(link: RemoteLink): WebView? {
    if (!link.connected) return null
    val context = LocalContext.current
    val key = link.offerKey
    val page = remember(context, key) {
        runCatching {
            WebView(context).apply {
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.javaScriptEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
                settings.blockNetworkLoads = true
                setBackgroundColor(0)
                addJavascriptInterface(PreviewEvents(link, key), "Peak")
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                    override fun onPageFinished(view: WebView, url: String) {
                        if (link.connected && key == link.offerKey) {
                            view.evaluateJavascript("checkRelay();start().catch(reset);void 0", null)
                        }
                    }
                }
                val html = context.assets.open("peak-peer.html").bufferedReader().use { it.readText() }
                loadDataWithBaseURL("https://peak.invalid/", html, "text/html", "UTF-8", null)
            }
        }.getOrNull()
    } ?: return null
    DisposableEffect(page) {
        link.renderVideo = { batch ->
            if (link.connected && key == link.offerKey && !link.direct) {
                page.evaluateJavascript("relay(JSON.parse(" + batch + "));void 0", null)
            }
        }
        onDispose {
            link.renderVideo = null
            (page.parent as? ViewGroup)?.removeView(page)
            page.removeJavascriptInterface("Peak")
            page.stopLoading()
            page.destroy()
        }
    }
    LaunchedEffect(page, link.answer) {
        val answer = link.answer ?: return@LaunchedEffect
        page.evaluateJavascript("answer(" + JSONObject.quote(answer) + ").catch(reset);void 0", null)
    }
    return page
}

// Move the same video element between the embedded and full-screen surfaces.
@Composable
internal fun VideoSurface(page: WebView, modifier: Modifier) {
    key(page) {
        AndroidView(modifier = modifier, factory = { context ->
            FrameLayout(context).apply {
                (page.parent as? ViewGroup)?.removeView(page)
                addView(page, FrameLayout.LayoutParams(-1, -1))
            }
        }, onRelease = { it.removeAllViews() })
    }
}
