package app.hapi.companion.feature.monitor

import androidx.core.content.edit
import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.hapi.companion.di.HubGraph
import app.hapi.companion.feature.chat.quotaWindows
import app.hapi.companion.feature.chat.subscriptionPeriod
import app.hapi.data.api.ApiError
import app.hapi.data.api.RequestTimedOutException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import org.json.JSONException
import kotlinx.coroutines.*
import org.json.JSONObject

internal fun monitorFailure(error: Exception): String = when (error) {
    is ApiError -> when (error.status) {
        401 -> "请重新登录 Hub"
        403 -> "仅 Hub 主账号可查看监控"
        404 -> "当前 Hub 暂不支持监控"
        else -> "监控服务返回错误（HTTP " + error.status + "）"
    }
    is SocketTimeoutException, is RequestTimedOutException -> "监控请求超时"
    is ConnectException, is UnknownHostException -> "无法连接 Hub"
    is JSONException -> "监控数据格式异常"
    else -> "读取监控数据失败"
}

internal val LocalMonitor = staticCompositionLocalOf<MonitorController?> { null }

internal class MonitorController {
    var shown by mutableStateOf(false)
    var selected by mutableStateOf<String?>(null)
    var data by mutableStateOf<JSONObject?>(null)
    var notice by mutableStateOf("")
    var quota by mutableStateOf("{}")
    var forecast by mutableStateOf<Double?>(null)
    var tab by mutableIntStateOf(0)
    var days by mutableIntStateOf(7)
    var filter by mutableIntStateOf(0)
    var retry by mutableIntStateOf(0)
    var reminders by mutableStateOf(true)
    private var direct = false

    fun open(sid: String? = null) {
        selected = sid
        direct = sid != null
        shown = true
    }

    fun back() {
        if (selected == null || direct) shown = false
        selected = null
    }
}

internal fun warnings(data: JSONObject?, quota: String, now: Long): Map<String, String> = buildMap {
    if (data?.optBoolean("offline") == true) put("mac", "Mac 已离线")
    if (quotaWindows(quota, now).any { it.minutes == 10080 && it.free < 15 }) put("week", "本周额度剩余不足 15%")
    if ((subscriptionPeriod(quota, now)?.days ?: 100) <= 3) put("plan", "ChatGPT 本期剩余不超过 3 天")
    for (row in data?.rows("sessions").orEmpty()) {
        if (!row.busy() || row.waiting()) continue
        val t = row.latest() ?: continue
        if (!t.isNull("end")) continue
        val speeds = t.speeds()
        if (now - t.optLong("last", now) >= 300) put("stall", "有任务已 5 分钟没有新进度")
        else if (speeds.size >= 8 && median(speeds.takeLast(3)) < median(speeds.dropLast(3)) * .5)
            put("slow", "有会话最近几次响应速度明显下降")
    }
}

@Composable
internal fun MonitorHost(hub: HubGraph?, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val prefs = remember(context) { context.getSharedPreferences("peak_monitor", Context.MODE_PRIVATE) }
    val c = remember(hub) { hub?.let { MonitorController().apply { reminders = prefs.getBoolean(it.hubUrl, true) } } }
    CompositionLocalProvider(LocalMonitor provides c) { content() }
    if (c == null || hub == null) return
    val balance = hub.deepSeekBalance
    val api = hub.session.api
    val alerted = remember(hub) { mutableMapOf<String, Long>() }
    var checked by remember(hub) { mutableLongStateOf(0L) }
    var accountsAt by remember(hub) { mutableLongStateOf(0L) }
    var fetching by remember(hub) { mutableStateOf(false) }
    var unavailable by remember(hub) { mutableStateOf(false) }
    fun notify(messages: Map<String, String>, now: Long) {
        if (!c.reminders) return
        val due = messages.filterKeys { now-(alerted[it] ?: 0L) >= 86400 }
        if (due.isNotEmpty()) {
            Toast.makeText(context, due.values.joinToString(" · "), Toast.LENGTH_LONG).show()
            due.keys.forEach { alerted[it] = now }
        }
    }
    LaunchedEffect(c, owner, c.retry, c.shown, c.reminders) {
        val visible = c.shown
        if (!visible && (!c.reminders || unavailable)) return@LaunchedEffect
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var failures = 0
            while (isActive) {
                val now = System.currentTimeMillis()/1000
                if (!visible && now-checked in 0..89) {
                    delay((90 - (now-checked))*1000)
                    continue
                }
                var connectionFailed = false
                val snapshot = try {
                    val raw = api.peakMonitor()
                    withContext(Dispatchers.Default) { JSONObject(raw) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    c.notice = monitorFailure(e)
                    connectionFailed = e is ConnectException || e is UnknownHostException
                    if (e is ApiError && e.status in listOf(401, 403, 404)) {
                        unavailable = true
                        c.data = null
                        break
                    }
                    null
                }
                checked = if (snapshot?.optBoolean("loading") == true) now - 87 else now
                unavailable = false
                if (snapshot?.optBoolean("ok") == true || snapshot?.optBoolean("offline") == true) c.data = snapshot
                if (snapshot != null) c.notice = when {
                    snapshot.optBoolean("offline") -> "Mac 已离线"
                    snapshot.optBoolean("loading") -> ""
                    !snapshot.optBoolean("ok") -> "未收到 Mac 的统计数据"
                    else -> ""
                }
                failures = if (connectionFailed) failures+1 else 0
                if (snapshot != null && !snapshot.optBoolean("loading") && !fetching && now-accountsAt !in 0..74) {
                    fetching = true
                    launch {
                        c.quota = try {
                            api.peakQuota().also { JSONObject(it) }
                        } catch (e: CancellationException) { throw e } catch (_: Exception) { "{}" }
                        val week = quotaWindows(c.quota, now).find { it.minutes == 10080 && it.reset > now }
                        c.forecast = week?.let {
                            val key = "weekly/" + hub.hubUrl
                            val history = weeklyHistory(prefs.getString(key, null), now, it.reset, it.free)
                            prefs.edit { putString(key, history.first) }
                            history.second
                        }
                        balance.load(false)
                        val messages = warnings(null, c.quota, now).toMutableMap()
                        if (!balance.failed && balance.last?.let { it.low || !it.available } == true)
                            messages["wallet"] = "DeepSeek " + balance.last?.label
                        notify(messages, now)
                        accountsAt = now
                    }.invokeOnCompletion { fetching = false }
                }
                notify(warnings(snapshot, "{}", now) + if (failures >= 2)
                    mapOf("hub" to "Hub 暂时无法连接") else emptyMap(), now)
                delay(if (snapshot?.optBoolean("loading") == true) 1500L else if (visible) 3000L else 90000L)
            }
        }
    }
    if (c.shown) Dialog(onDismissRequest = c::back,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        MonitorPanel(c, hub.deliveryMeter, balance) {
            c.reminders = it
            prefs.edit { putBoolean(hub.hubUrl, it) }
        }
    }
}
