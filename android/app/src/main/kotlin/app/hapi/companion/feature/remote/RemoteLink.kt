package app.hapi.companion.feature.remote

import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Base64
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.hapi.data.api.HapiApi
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

internal class RemoteLink(private val api: HapiApi, private val scope: CoroutineScope) {
    var status by mutableStateOf("等待连接")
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
    private suspend fun post(obj: JSONObject) = JSONObject(api.peakDesktop(obj.toString()))

    private fun payload(op: String) =
        JSONObject().put("op", op).put("client", client).put("share", session)

    suspend fun refreshTargets() {
        try {
            targets = destinations(JSONObject(api.peakStatus()))
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { targets = emptyList() }
    }

    fun disconnect() {
        stream?.cancel()
        action?.cancel()
        completed = null
        connected = false
        joining = false
        frame = null
        control = false
        if (busy) notice = "未确认操作结果，请查看电脑"
        busy = false
        pending = ""
        session = ""
        client = ""
        status = "已断开"
    }

    fun connect(pin: String) {
        if (joining || connected || pin.length != 8) return
        joining = true
        notice = ""
        client = token()
        status = "正在连接 Mac…"
        stream = scope.launch {
            var leave: JSONObject? = null
            try {
                val data = post(JSONObject().put("op", "status"))
                if (!data.optBoolean("online")) {
                    status = "请在 Mac 开启共享"
                    return@launch
                }
                session = data.getString("share")
                val joined = post(payload("join").put("pin", pin))
                if (!joined.optBoolean("ok")) {
                    status = joined.optString("error", "连接失败")
                    return@launch
                }
                leave = payload("leave")
                connected = true
                joining = false
                status = "等待首帧…"
                var errors = 0
                var last = SystemClock.elapsedRealtime()
                while (isActive) {
                    try {
                        val update = post(payload("read").put("after", frame?.id.orEmpty()))
                        ensureActive()
                        if (!update.optBoolean("ok")) {
                            status = update.optString("error", "共享已结束")
                            break
                        }
                        if (update.has("image")) {
                            frame = withContext(Dispatchers.Default) { decode(update) }
                            last = SystemClock.elapsedRealtime()
                        }
                        val age = SystemClock.elapsedRealtime() - last
                        if (age > 6000) frame = null
                        control = frame != null && update.optBoolean("control")
                        status = when {
                            age > 6000 -> "等待画面恢复…"
                            frame == null -> "等待首帧…"
                            control -> "主屏幕 · 可操作"
                            else -> "主屏幕 · 仅查看"
                        }
                        if (busy && (update.optString("ack") == pending || SystemClock.elapsedRealtime() - sentAt > 8000)) {
                            notice = when (if (update.optString("ack") == pending) update.optString("result") else "") {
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
                        errors = 0
                        delay(if (busy) 180 else 400)
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) {
                        frame = null
                        control = false
                        status = "正在重新连接…"
                        if (++errors >= 4) { status = "已断开，请重新连接"; break }
                        delay(800)
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { status = "连接失败，请检查 Hub 和 Mac" }
            finally {
                if (isActive) {
                    val reason = status
                    disconnect()
                    status = reason
                }
                leave?.let { body ->
                    withContext(NonCancellable) { withTimeoutOrNull(2500) { runCatching { post(body) } } }
                }
            }
        }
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
