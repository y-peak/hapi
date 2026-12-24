package app.hapi.companion.feature.chat.preview

import android.net.Uri
import android.webkit.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.hapi.companion.R
import app.hapi.data.api.ApiError
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.Base64
import java.util.UUID

typealias PreviewFetch = suspend (kind: String, ref: String) -> String
data class Page(val title: String, val path: String? = null, val source: String? = null)
internal data class Part(val text: String? = null, val page: Page? = null)

internal fun localHtml(raw: String): String? {
    val value = raw.trim().removeSurrounding("<", ">")
    if (value.startsWith("file:") && !value.startsWith("file:///")) return null
    val path = Uri.decode(value.removePrefix("file://").substringBefore('#').substringBefore('?'))
    if (path.length !in 1..2048 || path.startsWith("//") || ':' in path ||
        path.any { it.isISOControl() } || ".." in path.split('/')) return null
    return path.takeIf { it.endsWith(".html", true) || it.endsWith(".htm", true) }
}

private val marker = Regex("""[\uE000-\uF8FF]*visualize[\uE000-\uF8FF\s]*(\{[^{}\n]{1,4096}\})[\uE000-\uF8FF]*""")
private val link = Regex("""(?<!!)\[([^\]\n]{1,256})\]\(([^\n]{1,2048}?\.html?(?:[?#][^)]*)?>?)\)""", RegexOption.IGNORE_CASE)
private val document = Regex("""(?is)^\s*(?:<!doctype\s+html\b|<html\b).*?</html>\s*$""")
private val fileLine = Regex("""(?:file:///|/|\./)?[^\s:`<>\[\]()]+\.html?""", RegexOption.IGNORE_CASE)

// Convert only the presentation of assistant answers. Copy, sync and history retain the original text.
internal fun previewParts(raw: String): List<Part> {
    if (!raw.contains("htm", true)) return listOf(Part(text = raw))
    val out = mutableListOf<Part>()
    val seen = mutableSetOf<String>()
    val text = StringBuilder()
    fun flush() {
        text.toString().trim('\n','\r').takeIf { it.isNotBlank() }?.let { out.add(Part(text = it)) }
        text.clear()
    }
    fun page(src: String) {
        flush()
        out.add(Part(page = Page("HTML 页面", source = src.trim())))
    }
    fun file(path: String, label: String = "") {
        if (!seen.add(path)) return
        flush()
        out.add(Part(page = Page(label.ifBlank { path.substringAfterLast('/') }, path)))
    }
    if (document.matches(raw)) return listOf(Part(page = Page("HTML 页面", source = raw.trim())))
    val lines = raw.lines()
    var i = 0
    while (i < lines.size) {
        val line = lines[i++]
        val start = line.trimStart()
        val fence = when {
            start.startsWith("```") -> "```"
            start.startsWith("~~~") -> "~~~"
            else -> null
        }
        if (fence != null) {
            val begin = i
            while (i < lines.size && lines[i].trim() != fence) i++
            val src = lines.subList(begin, i).joinToString("\n")
            val closed = i < lines.size
            if (closed) i++
            if (closed && start.drop(3).trim().lowercase() in listOf("", "html", "htm") && document.matches(src))
                page(src)
            else lines.subList(begin-1, i).forEach { text.appendLine(it) }
            continue
        }
        val refs = mutableListOf<String>()
        val content = marker.replace(line) { m ->
            val path = runCatching { localHtml(JSONObject(m.groupValues[1]).getString("path")) }.getOrNull()
            if (path == null) m.value else { refs.add(path); "" }
        }
        val trimmed = content.trim().removeSurrounding("**").removeSurrounding("`")
        val single = link.matchEntire(trimmed)
        val local = single?.let { localHtml(it.groupValues[2]) }
        val direct = if (fileLine.matches(trimmed)) localHtml(trimmed) else null
        when {
            local != null -> file(local, single.groupValues[1])
            direct != null -> file(direct)
            else -> {
                text.appendLine(content)
                link.findAll(content).forEach { m -> localHtml(m.groupValues[2])?.let { file(it,m.groupValues[1]) } }
            }
        }
        refs.forEach { file(it) }
    }
    flush()
    return if (seen.isEmpty() && out.none { it.page != null }) listOf(Part(text = raw)) else out
}

@Composable internal fun PreviewCard(page: Page, open: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = open, shape = RoundedCornerShape(18.dp), color = colors.surfaceContainer,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = .5f))) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(42.dp).background(colors.primary.copy(alpha = .10f), RoundedCornerShape(13.dp)),
                contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_file), null, Modifier.size(25.dp), tint = colors.primary)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(page.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(if (page.path != null) "HTML · Mac 文件" else "HTML · 会话内嵌",
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            Text("预览", color = colors.primary, style = MaterialTheme.typography.labelLarge)
            Icon(painterResource(R.drawable.ic_sym_chevron_right), null, Modifier.size(18.dp), tint = colors.primary)
        }
    }
}

internal data class Asset(val mime: String, val bytes: ByteArray)
internal data class Document(val html: String, val assets: Map<String, Asset> = emptyMap(), val missing: Int = 0)

internal suspend fun readPage(page: Page, fetch: PreviewFetch): Document = withContext(Dispatchers.IO) {
    page.source?.let { return@withContext Document(it) }
    val payload = JSONObject(fetch("html", requireNotNull(page.path)))
    require(payload.optBoolean("ok"))
    val array = payload.getJSONArray("assets")
    val assets = buildMap {
        for (i in 0 until array.length()) {
            val a = array.getJSONObject(i)
            put(a.getString("path"), Asset(a.getString("mime"), Base64.getDecoder().decode(a.getString("body"))))
        }
    }
    Document(payload.getString("html"), assets, payload.optInt("missing"))
}

@Composable internal fun PreviewDialog(page: Page, fetch: PreviewFetch, close: () -> Unit) {
    var reload by remember(page) { mutableIntStateOf(0) }
    var source by remember(page) { mutableStateOf(false) }
    var data by remember(page) { mutableStateOf<Document?>(null) }
    var revision by remember(page) { mutableIntStateOf(0) }
    var loading by remember(page, reload) { mutableStateOf(true) }
    var error by remember(page, reload) { mutableStateOf<String?>(null) }
    LaunchedEffect(page, reload) {
        try {
            data = readPage(page, fetch)
            revision++
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            val code = (e as? ApiError)?.status
            if (code in listOf(401, 403, 404)) data = null
            error = when (code) {
                401 -> "请重新登录 Hub"
                403 -> "请使用 Hub 主账号查看"
                503, 504 -> "Mac 暂未响应，请稍后重试"
                else -> "无法打开预览，请检查源文件"
            }
        } finally { loading = false }
    }
    Dialog(onDismissRequest = close,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = close) { Icon(painterResource(R.drawable.ic_sym_close), "关闭") }
                    Text(page.title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleMedium)
                    if (data != null) TextButton(onClick = { source = !source }) { Text(if (source) "预览" else "源码") }
                    IconButton(onClick = { reload++ }, enabled = !loading) { Icon(painterResource(R.drawable.ic_sym_refresh), "重新加载") }
                }
                val doc = data
                if (doc != null && error != null) Text("刷新失败 · 保留上次预览",
                    Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
                if (loading && doc != null) LinearProgressIndicator(Modifier.fillMaxWidth())
                when {
                    error != null && doc == null -> Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(error!!)
                        TextButton(onClick = { reload++ }) { Text("重试") }
                    }
                    doc == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    source -> SelectionContainer {
                        Text(doc.html, Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
                            fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    }
                    else -> {
                        if (doc.missing > 0) Text("部分资源未加载",
                            Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        key(page, revision) { OfflinePage(doc) }
                    }
                }
            }
        }
    }
}

private const val POLICY = "default-src 'none'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; " +
    "img-src 'self' data: blob:; font-src 'self' data:; media-src data: blob:; base-uri 'none'; " +
    "object-src 'none'; form-action 'none'; frame-src 'none'; worker-src 'none'; connect-src 'none'"

internal class PageClient(doc: Document) : WebViewClient() {
    val host = UUID.randomUUID().toString() + ".invalid"
    private val files = doc.assets + ("index.html" to Asset("text/html", doc.html.toByteArray()))
    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
        response(request.url, request.isForMainFrame)

    fun response(url: Uri, main: Boolean): WebResourceResponse {
        val key = url.path?.removePrefix("/")
        val asset = if (url.scheme == "https" && url.authority == host && main == (key == "index.html"))
            files[key] else null
        if (asset == null) return WebResourceResponse("text/plain", "UTF-8", 404, "Not Found",
            emptyMap(), ByteArrayInputStream(ByteArray(0)))
        return WebResourceResponse(asset.mime, "UTF-8", 200, "OK",
            mapOf("Content-Security-Policy" to POLICY, "Cache-Control" to "no-store",
                "X-Content-Type-Options" to "nosniff"), ByteArrayInputStream(asset.bytes))
    }
}

@Suppress("SetJavaScriptEnabled", "DEPRECATION")
@Composable private fun OfflinePage(doc: Document) {
    AndroidView(modifier = Modifier.fillMaxSize(), factory = { context ->
        WebView(context).apply {
            settings.apply {
                allowFileAccess = false
                allowContentAccess = false
                allowFileAccessFromFileURLs = false
                allowUniversalAccessFromFileURLs = false
                blockNetworkLoads = true
                javaScriptEnabled = true
                javaScriptCanOpenWindowsAutomatically = false
                setSupportMultipleWindows(false)
                builtInZoomControls = true
                displayZoomControls = false
                useWideViewPort = true
                loadWithOverviewMode = true
                cacheMode = WebSettings.LOAD_NO_CACHE
            }
            val client = PageClient(doc)
            webViewClient = client
            loadUrl("https://" + client.host + "/index.html")
        }
    }, onRelease = { view -> view.stopLoading(); view.destroy() })
}
