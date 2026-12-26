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

internal data class Frame(
    val id: String, val image: ImageBitmap?, val time: Long = SystemClock.elapsedRealtime(),
    val width: Int = image?.width ?: 0, val height: Int = image?.height ?: 0,
)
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

internal fun offlineStatus(reason: String, resuming: Boolean): String = when (reason) {
    "permission" -> "Mac 需要录屏权限"
    "accessibility" -> "Mac 需要辅助功能权限"
    "locked" -> "Mac 已锁屏"
    "sleep" -> "Mac 已休眠"
    "expired" -> "共享已到期"
    "stopped" -> "Mac 已停止共享"
    "offline" -> "Mac 共享连接中断"
    "capture" -> "Mac 无法读取画面"
    else -> if (resuming) "Mac 共享已停止，请重新开启" else "请在 Mac 开启共享"
}

internal fun endLabel(seconds: Int): String? {
    if (seconds !in 1..43200) return null
    val until = java.util.Date(System.currentTimeMillis() + seconds * 1000L)
    return java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(until) + " 结束"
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
    var stopReason by mutableStateOf("")
        private set
    var endsAt by mutableStateOf<String?>(null)
        private set
    var notice by mutableStateOf("")
    var frame by mutableStateOf<Frame?>(null)
    var control by mutableStateOf(false)
    var connected by mutableStateOf(false)
    var joining by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var sending by mutableStateOf(false)
    var targets by mutableStateOf<List<Destination>>(emptyList())
    var generation by mutableIntStateOf(0)
    var offer: String? = null
    var answer by mutableStateOf<String?>(null)
    var windows by mutableStateOf<List<Pair<String,String>>>(emptyList())
    var window by mutableStateOf("")
    var fileAccess by mutableStateOf(false)
    var audioAccess by mutableStateOf(false)
    var canMic by mutableStateOf(false)
    var incoming by mutableStateOf<JSONObject?>(null)
    var speaking by mutableStateOf(false)
    var listening by mutableStateOf(false)
    var direct by mutableStateOf(false)
    private var directAt = -10000L
    private var epoch = 0
    var offerKey by mutableStateOf(token())
        private set
    var route by mutableStateOf("")
        private set
    private val meter = FrameMeter()
    var videoStats by mutableStateOf(VideoStats())
        private set
    private fun clearVideoStats() {
        meter.clear()
        videoStats = VideoStats()
    }
    private var switching = false
    private var lastFrame = 0L
    private var peerCurrent = false
    private var avc = false
    private var afterVideo = ""
    private var firstPacket = 0L
    private val sentVideo = linkedMapOf<String, Long>()
    var renderVideo: ((String) -> Unit)? = null

    private var videoJob: Job? = null
    private fun stopVideo() {
        videoJob?.cancel()
        videoJob = null
    }

    private fun subscribe(expected: Int) {
        if (videoJob?.isActive == true) return
        val key = offerKey
        videoJob = scope.launch {
            while (isActive && connected && avc && !direct && epoch == expected && key == offerKey) {
                val request = payload("video").put("relayKey", key).put("window", window)
                    .put("afterVideo", afterVideo)
                try {
                    api.peakVideo(request.toString()).collect { line ->
                        val batch = withContext(Dispatchers.Default) { JSONObject(line) }
                        if (epoch == expected && !switching && peerCurrent) renderBatch(batch, expected)
                    }
                    delay(40)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // The authenticated control loop decides when to stop or rejoin.
                    delay(450)
                }
            }
        }
    }

    fun allowRelay(supported: Boolean) {
        stopVideo()
        avc = supported
        sentVideo.clear()
        afterVideo = ""
        firstPacket = 0L
    }

    fun relayedVideo(text: String) {
        if (!connected || switching || !peerCurrent || direct || !avc || text.length > 256) return
        val video = runCatching { JSONObject(text) }.getOrNull() ?: return
        val width = video.optInt("width")
        val height = video.optInt("height")
        val id = video.optString("id")
        val time = sentVideo.remove(id) ?: return
        val now = SystemClock.elapsedRealtime()
        if (width !in 1..4096 || height !in 1..4096 || now - time > 2500) return
        route = "hub"
        videoStats = meter.relayed(now, now - time)
        frame = Frame(id, null, time, width, height)
        lastFrame = now
        firstPacket = 0L
    }

    private suspend fun renderBatch(update: JSONObject, expected: Int) {
        val packets = update.optJSONArray("video") ?: return
        if (!avc || direct || packets.length() !in 1..16 || update.optString("relayKey") != offerKey) return
        val batch = withContext(Dispatchers.Default) { JSONObject.quote(packets.toString()) }
        if (epoch != expected || direct || !avc || batch.length > 3200000) return
        val now = SystemClock.elapsedRealtime()
        if (firstPacket == 0L) firstPacket = now
        for (i in 0 until packets.length()) {
            afterVideo = packets.getJSONObject(i).getString("id")
            sentVideo[afterVideo] = now
            if (sentVideo.size > 32) sentVideo.remove(sentVideo.keys.first())
        }
        renderVideo?.invoke(batch)
    }

    private fun restartPeer() {
        allowRelay(false)
        offerKey = token()
        clearVideoStats()
        route = ""
        offer = null
        answer = null
        direct = false
        directAt = -10000L
        peerCurrent = false
    }

    private fun endMedia() {
        endsAt = null
        generation++
        epoch++
        restartPeer()
        windows = emptyList()
        window = ""
        fileAccess = false
        audioAccess = false
        canMic = false
        incoming = null
        speaking = false
        listening = false
        direct = false
        directAt = -10000L
        switching = false
        peerCurrent = false
    }

    // Only the local renderer can report a displayed video frame. Input also needs
    // a fresh reference from the authenticated Mac connection for this offer.
    fun directVideo(text: String) {
        if (!connected || switching || !peerCurrent || text.length > 256) return
        val video = runCatching { JSONObject(text) }.getOrNull() ?: return
        val width = video.optInt("width")
        val height = video.optInt("height")
        if (width !in 1..4096 || height !in 1..4096) return
        route = video.optString("route").takeIf { it == "p2p" || it == "turn" } ?: "rtc"
        val prev = frame
        if (!direct || prev == null || prev.width != width || prev.height != height) {
            frame = Frame("", null, 0L, width, height)
            control = false
        }
        lastFrame = SystemClock.elapsedRealtime()
        videoStats = meter.presented(route, lastFrame, video.optLong("count"), video.optInt("rttMs", -1))
        directAt = lastFrame
        if (!direct) stopVideo()
        direct = true
    }

    fun chooseWindow(id: String) {
        if (busy || !connected || switching || window == id) return
        val previous = generation
        switching = true
        invalidateFrame()
        lastFrame = SystemClock.elapsedRealtime()
        scope.launch {
            try {
                val reply = post(payload("view").put("window", id))
                if (generation != previous) return@launch
                if (reply.optBoolean("ok")) {
                    window = id
                    restartPeer()
                } else notice = "窗口已关闭，请重新选择"
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { if (generation == previous) notice = "窗口切换未确认" }
            finally { if (previous == generation) switching = false }
        }
    }

    private fun syncMedia(update: JSONObject) {
        if (update.optString("offerKey") == offerKey) {
            update.optString("answer").takeIf { it.isNotEmpty() }?.let { answer = it }
            val ref = update.optString("reference")
            val previous = frame
            if (direct && previous != null && ref.isNotBlank() && ref != previous.id) {
                frame = previous.copy(id = ref, time = SystemClock.elapsedRealtime())
            }
        }
        windows = buildList {
            update.optJSONArray("windows")?.let { rows ->
                for (i in 0 until rows.length()) {
                    val w = rows.getJSONObject(i)
                    add(w.getString("id") to w.getString("name"))
                }
            }
        }
        fileAccess = update.optBoolean("files")
        audioAccess = update.optBoolean("sound")
        incoming = update.optJSONObject("incoming")
        canMic = audioAccess && update.optBoolean("control") && update.optBoolean("virtualMic")
        if (!canMic) speaking = false
        if (!audioAccess) listening = false
    }

    suspend fun auxiliary(body: JSONObject, current: Int): JSONObject {
        check(connected && current == generation)
        val reply = post(body.put("share", session).put("client", client))
        check(connected && current == generation && reply.optBoolean("ok"))
        return reply
    }

    suspend fun confirmedQuestions(sid: String): Set<String> =
        app.hapi.companion.feature.sessions.lookupQuestions(listOf(sid), api::peakQuestions)[sid].orEmpty()

    suspend fun taskStatus(sid: String): String = withContext(Dispatchers.IO) {
        val state = JSONObject(api.peakTasks(listOf(sid))).optJSONObject("states")?.optJSONObject(sid)
        state?.optString("status").orEmpty()
    }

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
        endMedia()
        action?.cancel()
        completed = null
        connected = false
        joining = false
        invalidateFrame()
        session = ""
        client = ""
    }

    private fun invalidateFrame() {
        stopVideo()
        epoch++
        peerCurrent = false
        clearVideoStats()
        route = ""
        directAt = -10000L
        direct = false
        speaking = false
        listening = false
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
        stopReason = ""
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
            var offlineSince: Long? = null
            try {
                // Let an old leave finish before establishing a new viewer.
                prior?.join()
                while (isActive) {
                    try {
                        if (mustJoin) {
                            val host = post(JSONObject().put("op", "status"))
                            if (!host.optBoolean("online")) {
                                // A permission failure or explicit stop cannot recover via a network retry.
                                val reason = host.optString("reason")
                                val now = SystemClock.elapsedRealtime()
                                if (expected != null && offlineSince == null && (reason.isEmpty() || reason == "offline")) {
                                    offlineSince = now
                                    status = "正在确认 Mac 共享…"
                                    delay(1500)
                                    continue
                                }
                                stopReason = reason
                                status = offlineStatus(stopReason, expected != null)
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
                            endMedia()
                            endsAt = endLabel(host.optInt("remaining"))
                            connected = true
                            joining = false
                            status = "等待首帧…"
                            lastFrame = SystemClock.elapsedRealtime()
                            mustJoin = false
                        }
                        val expectedEpoch = epoch
                        if (direct && SystemClock.elapsedRealtime() - directAt >= 1300) {
                            invalidateFrame()
                            restartPeer()
                            status = "正在恢复画面…"
                            continue
                        }
                        val update = post(payload("read").put("after", frame?.id.orEmpty())
                            .put("offer", offer).put("offerKey", offerKey)
                            .put("window", window).put("direct", direct)
                            .put("stream", true).put("avc", avc && !direct).put("afterVideo", afterVideo))
                        if (expectedEpoch != epoch || switching) { delay(80); continue }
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
                        syncMedia(update)
                        if (window != update.optString("window")) {
                            invalidateFrame()
                            restartPeer()
                            window = update.optString("window")
                            lastFrame = SystemClock.elapsedRealtime()
                            continue
                        }
                        peerCurrent = true
                        if (firstPacket > 0 && SystemClock.elapsedRealtime() - firstPacket > 2800) allowRelay(false)
                        if (avc && !direct && update.optBoolean("stream")) subscribe(expectedEpoch)
                        else stopVideo()
                        if (epoch != expectedEpoch) continue
                        if (update.has("image") && !direct) {
                            val image = withContext(Dispatchers.Default) { decode(update) }
                            if (epoch != expectedEpoch || direct) continue
                            if (route.isNotEmpty()) clearVideoStats()
                            route = ""
                            frame = image
                            lastFrame = SystemClock.elapsedRealtime()
                        }
                        val age = SystemClock.elapsedRealtime() - lastFrame
                        if (age > 12000 && window.isEmpty()) {
                            status = "Mac 未传回画面，请检查录屏权限"
                            break
                        }
                        if (age > 2500 && videoStats != VideoStats()) clearVideoStats()
                        if (age > 6000 && frame != null) invalidateFrame()
                        control = window.isEmpty() && frame?.let {
                            it.id.isNotBlank() && SystemClock.elapsedRealtime() - it.time <= 4000
                        } == true && update.optBoolean("control")
                        status = when {
                            window.isNotEmpty() && age > 3000 -> "画面不可见，请切回主屏幕"
                            window.startsWith("d") -> "扩展屏 · 仅查看"
                            window.isNotEmpty() -> "单窗口 · 仅查看"
                            age > 6000 -> "等待画面恢复…"
                            frame == null -> "等待首帧…"
                            control -> "主屏幕 · 可操作"
                            else -> "主屏幕 · 仅查看"
                        }
                        failureStart = null
                        resolveCommand(update)
                        delay(when {
                            busy -> 110
                            videoJob?.isActive == true -> 350
                            direct -> 450
                            else -> 250
                        })
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        ensureActive()
                        if (direct || afterVideo.isNotEmpty() || answer != null) restartPeer()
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
        if (!connected || !control || busy || snapshot == null || snapshot.id.isBlank()) return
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
