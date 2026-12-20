package app.hapi.companion.feature.remote

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** A bundled, offline simulation. It has no native bridge or access to live session data. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun RemoteGuide(onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("远控使用教程", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = onClose) { Text("完成") }
                }
                AndroidView(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    factory = { context ->
                        val html = context.assets.open("peak-remote-guide.html").bufferedReader().use { it.readText() }
                        WebView(context).apply {
                            settings.apply {
                                allowFileAccess = false
                                allowContentAccess = false
                                blockNetworkLoads = true
                                javaScriptEnabled = true
                            }
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                            }
                            loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
                        }
                    },
                    onRelease = { it.destroy() },
                )
            }
        }
    }
}
