package app.hapi.companion.feature.remote

import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Base64
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.hapi.data.api.HapiApi
import app.hapi.data.api.ApiError
import app.hapi.protocol.wire.SendMessageRequest
import java.util.UUID
import kotlinx.coroutines.*
import org.json.JSONObject

internal data class Frame(val id: String, val image: ImageBitmap, val time: Long = SystemClock.elapsedRealtime())
internal data class Destination(val sid: String, val title: String)
private fun token() = UUID.randomUUID().toString().replace("-", "")

internal fun destinations(data: JSONObject): List<Destination> = buildList {
    if (!data.optBoolean("online")) return@buildList
    val threads = data.getJSONArray("threads")
    for (i in 0 until threads.length()) {
        val row = threads.getJSONObject(i)
        if (row.optBoolean("active") && !row.optBoolean("frozen") && !row.isNull("sid")) {
            add(Destination(row.getString("sid"), row.optString("title").ifBlank { "未命名会话" }))
        }
    }
}

private fun decode(data: JSONObject): Frame {
    val encoded = data.getString("image")
    require(encoded.length <= 900000)
    val bytes = Base64.decode(encoded, Base64.DEFAULT)
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    require(options.outWidth in 1..1920 && options.outHeight in 1..1920)
    return Frame(data.getString("frame"), requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size)).asImageBitmap())
}

// Scoped to the current signed-in Hub. Never retain a pairing code, frame or queued input.
internal class RecentShare {
    var share: String? = null
    var autoConnect = true
    var status by mutableStateOf("未连接 Mac 画面")
    var previousStream: Job? = null

    fun forget() {
        share = null
        autoConnect = false
    }
}

internal class RemoteLink(
    private val api: HapiApi, private val scope: CoroutineScope, private val recent: RecentShare,
) {
    var status by recent::status
    var notice by mutableStateOf("")
    var frame by mutableStateOf<Frame?>(null)
    var control by mutableStateOf(false)
    var connected by mutableStateOf(false)
    var joining by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var sending by mutableStateOf(false)
    var targets by mutableStateOf<List<Destination>>(emptyList())
    private var stream: Job? = null
    private var action: Job? = null
    private var session = ""
    private var client = ""
    private var completed: (() -> Unit)? = null
    private var pending = ""
    private var sentAt = 0L
    private var retry: Triple<String, String, String>? = null
    // A default 30s HTTP timeout outlives the relay's 12s viewer lease.
    private suspend fun post(obj: JSONObject): JSONObject {
        val body = withTimeoutOrNull(4500) {
            withContext(Dispatchers.IO) { api.peakDesktop(obj.toString()) }
        }
            ?: throw java.io.IOException("Desktop timeout")
        return withContext(Dispatchers.Default) { JSONObject(body) }
    }

    private fun payload(op: String) =
        JSONObject().put("op", op).put("client", client).put("share", session)

    suspend fun refreshTargets() {
        try {
            targets = withContext(Dispatchers.IO) { destinations(JSONObject(api.peakStatus())) }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { targets = emptyList() }
    }

    fun disconnect() {
        recent.forget()
        pause()
        status = "已断开"
    }

    fun pause() {
        if (!connected && !joining && stream == null) return
        val old = stream
        if (old != null) {
            old.cancel()
            recent.previousStream = old
        }
        stream = null
        reset()
        status = "画面已暂停"
    }

    private fun reset() {
        action?.cancel()
        completed = null
        connected = false
        joining = false
        invalidateFrame()
        session = ""
        client = ""
    }

    private fun invalidateFrame() {
        frame = null
        control = false
        if (busy) notice = "操作结果未确认，请先查看电脑"
        busy = false
        pending = ""
        completed = null
        action?.cancel()
    }

    fun resume() {
        if (stream != null || joining || connected) return
        if (recent.autoConnect) start(recent.share)
    }

    fun connect() {
        if (stream != null || joining || connected) return
        recent.share = null
        recent.autoConnect = true
        start(null)
    }

    private fun start(previous: String?) {
        joining = true
        notice = ""
        client = token()
        status = if (previous == null) "正在连接 Mac…" else "正在恢复画面…"
        val prior = recent.previousStream
        recent.previousStream = null
        stream = scope.launch(start = CoroutineStart.LAZY) {
            var leave: JSONObject? = null
            var expected = previous
            var mustJoin = true
            var failureStart: Long? = null
            var lastFrame = 0L
            var offlineSince: Long? = null
            try {
                // Let an old leave finish before establishing a new viewer.
                prior?.join()
                while (isActive) {
                    try {
                        if (mustJoin) {
                            val host = post(JSONObject().put("op", "status"))
                            if (!host.optBoolean("online")) {
                                // The relay has already missed 10 seconds of Mac heartbeats, or received stop.
                                // Confirm once to tolerate a relay restart, without a full network retry cycle.
                                val now = SystemClock.elapsedRealtime()
                                if (expected != null && offlineSince == null) {
                                    offlineSince = now
                                    status = "正在确认 Mac 共享…"
                                    delay(1500)
                                    continue
                                }
                                status = if (expected == null) "请在 Mac 开启共享" else "Mac 共享已停止，请重新开启"
                                break
                            }
                            offlineSince = null
                            val current = host.getString("share")
                            if (current.isBlank() || (expected != null && expected != current)) {
                                recent.forget()
                                status = "Mac 已重新共享，请点连接"
                                break
                            }
                            session = current
                            val joined = post(payload("join"))
                            ensureActive()
                            if (!joined.optBoolean("ok")) {
                                val reason = joined.optString("error", "连接失败")
                                if (reason.contains("另一台手机") &&
                                    (failureStart == null || SystemClock.elapsedRealtime() - failureStart < 13_000)) {
                                    throw java.io.IOException("Previous viewer closing")
                                }
                                recent.forget()
                                status = reason
                                break
                            }
                            expected = current
                            recent.share = session
                            leave = payload("leave")
                            connected = true
                            joining = false
                            status = "等待首帧…"
                            lastFrame = SystemClock.elapsedRealtime()
                            mustJoin = false
                        }
                        val update = post(payload("read").put("after", frame?.id.orEmpty()))
                        ensureActive()
                        if (!update.optBoolean("ok")) {
                            mustJoin = true
                            invalidateFrame()
                            status = "正在确认 Mac 共享…"
                            if (failureStart == null) {
                                failureStart = SystemClock.elapsedRealtime()
                                continue
                            }
                            throw java.io.IOException("Renew viewer")
                        }
                        if (update.has("image")) {
                            frame = withContext(Dispatchers.Default) { decode(update) }
                            lastFrame = SystemClock.elapsedRealtime()
                        }
                        val age = SystemClock.elapsedRealtime() - lastFrame
                        if (age > 12000) {
                            status = "Mac 未传回画面，请检查录屏权限"
                            break
                        }
                        if (age > 6000) invalidateFrame()
                        control = frame != null && update.optBoolean("control")
                        status = when {
                            age > 6000 -> "等待画面恢复…"
                            frame == null -> "等待首帧…"
                            control -> "主屏幕 · 可操作"
                            else -> "主屏幕 · 仅查看"
                        }
                        failureStart = null
                        resolveCommand(update)
                        delay(if (busy) 180 else 400)
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        ensureActive()
                        invalidateFrame()
                        if (e is ApiError && e.status in listOf(401, 403)) {
                            recent.forget()
                            status = if (e.status == 403) "请使用 Hub 主账号" else "Hub 登录已失效，请重新登录"
                            break
                        }
                        val now = SystemClock.elapsedRealtime()
                        if (failureStart == null) failureStart = now
                        val seconds = (now - failureStart) / 1000
                        if (seconds >= if (expected != null) 45 else 15) {
                            status = when (e) {
                                is ApiError -> "Hub 请求失败（${e.status}），请重连"
                                is IllegalArgumentException -> "画面解码失败，请重连"
                                is java.io.IOException -> "Hub 连接中断，请检查网络"
                                else -> "画面读取失败，请重连"
                            }
                            break
                        }
                        status = when (e.message) {
                            "Previous viewer closing" -> "等待上一次连接释放…"
                            "Desktop timeout" -> "请求超时，正在重连 · ${seconds}秒"
                            else -> "正在恢复画面 · ${seconds}秒"
                        }
                        delay(if (seconds < 4) 500 else 1500)
                    }
                }
            } finally {
                if (isActive) {
                    reset()
                    stream = null
                }
                leave?.let { body ->
                    withContext(NonCancellable) { withTimeoutOrNull(2500) { runCatching { post(body) } } }
                }
            }
        }
        stream?.start()
    }

    private fun resolveCommand(update: JSONObject) {
        if (!busy) return
        val matched = update.optString("ack") == pending
        if (!matched && SystemClock.elapsedRealtime() - sentAt <= 8000) return
        notice = when (if (matched) update.optString("result") else "") {
            "done" -> {
                completed?.invoke()
                "已向 Mac 发出操作"
            }
            "denied" -> "Mac 未允许操作，或输入框不可写"
            "missing" -> "请先打开目标应用或选中输入框"
            "stale" -> "画面已变化，请重新确认"
            "failed" -> "Mac 操作失败"
            else -> "结果未确认，请查看画面，勿重复操作"
        }
        completed = null
        busy = false
    }

    fun command(command: Control, snapshot: Frame? = frame, onSuccess: (() -> Unit)? = null) {
        if (!connected || !control || busy || snapshot == null) return
        if (SystemClock.elapsedRealtime() - snapshot.time > 4000) {
            notice = "画面已过期，请等待刷新"
            return
        }
        completed = onSuccess
        pending = token()
        busy = true
        sentAt = SystemClock.elapsedRealtime()
        notice = "正在执行 · " + command.label
        val body = payload("command").put("id", pending).put("frame", snapshot.id)
            .put("kind", command.kind).put("text", command.text)
        command.point?.let { body.put("x", it.first.toDouble()).put("y", it.second.toDouble()) }
        action = scope.launch {
            try {
                val reply = post(body)
                if (!reply.optBoolean("ok") && pending == body.getString("id")) {
                    busy = false
                    notice = reply.optString("error", "Mac 拒绝了操作")
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { if (pending == body.getString("id")) notice = "正在核对操作结果…" }
        }
    }

    fun send(target: Destination, text: String, clear: () -> Unit) {
        if (sending || text.isBlank()) return
        val id = retry?.takeIf { it.first == target.sid && it.second == text }?.third ?: UUID.randomUUID().toString()
        sending = true
        notice = "正在核对目标会话…"
        scope.launch {
            try {
                refreshTargets()
                if (target !in targets) {
                    notice = "会话状态有变化，请重新选择"
                    return@launch
                }
                retry = Triple(target.sid, text, id)
                api.sendMessage(target.sid, SendMessageRequest(text = text, localId = id, deliveryMode = "queue"))
                retry = null
                clear()
                notice = "已提交到「${target.title}」，忙时排队"
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { notice = "未收到确认，已保留草稿，请先检查会话" }
            finally { sending = false }
        }
    }
}
