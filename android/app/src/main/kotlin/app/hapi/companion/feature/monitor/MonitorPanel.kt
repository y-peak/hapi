package app.hapi.companion.feature.monitor

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.hapi.companion.BalanceRow
import app.hapi.companion.DeepSeekBalance
import app.hapi.companion.R
import app.hapi.companion.feature.chat.*
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*

private val colors @Composable get() = MaterialTheme.colorScheme
private val type @Composable get() = MaterialTheme.typography
private fun stamp(t: Long, fmt: String = "HH:mm:ss") = SimpleDateFormat(fmt, Locale.CHINA).format(Date(t*1000))
private fun decimal(value: Double) = String.format(Locale.US, "%.1f", value)
private fun count(value: Long) = String.format(Locale.US, "%,d", value)
private fun clock(seconds: Long) = when {
    seconds < 0 -> "—"
    seconds < 60 -> "$seconds 秒"
    seconds < 3600 -> (seconds/60).toString()+" 分 "+seconds%60+" 秒"
    else -> (seconds/3600).toString()+" 时 "+seconds/60%60+" 分"
}

@Composable private fun Hint(text: String) = Text(text, style = type.bodySmall, color = colors.onSurfaceVariant)
@Composable private fun Title(text: String) = Text(text, style = type.titleMedium, fontWeight = FontWeight.SemiBold)
@Composable private fun Block(action: (() -> Unit)? = null, body: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(21.dp)
    Surface(Modifier.fillMaxWidth().clip(shape).then(if (action != null) Modifier.clickable { action() } else Modifier),
        color = colors.surface, shape = shape, border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = .36f))) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp), content = body)
    }
}

@Composable private fun Split(label: String, value: String, tint: Color = colors.onSurface) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = colors.onSurfaceVariant, style = type.bodyMedium)
        Text(value, fontWeight = FontWeight.Medium, color = tint, style = type.bodyMedium)
    }
}

@Composable private fun Tabs(labels: List<String>, selected: Int, choose: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().background(colors.surfaceContainerHigh, RoundedCornerShape(16.dp))
        .padding(4.dp).selectableGroup()) {
        labels.forEachIndexed { i, text ->
            val on = selected == i
            Box(Modifier.weight(1f).clip(RoundedCornerShape(13.dp))
                .background(if (on) colors.surface else Color.Transparent)
                .selectable(on, role = Role.Tab) { choose(i) }.heightIn(min = 40.dp), contentAlignment = Alignment.Center) {
                Text(text, style = type.labelLarge, color = if (on) colors.primary else colors.onSurfaceVariant,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
            }
        }
    }
}

@Composable internal fun MonitorPanel(c: MonitorController, meter: DeliveryMeter, balance: DeepSeekBalance,
                                      toggle: (Boolean) -> Unit) {
    val data = c.data
    val now = data?.optLong("at") ?: 0L
    val rows = remember(data) { data?.rows("sessions").orEmpty() }
    val sid = c.selected
    val row = rows.find { it.label("sid") == sid }
    Surface(Modifier.fillMaxSize(), color = colors.surfaceContainerLow) {
        Column(Modifier.safeDrawingPadding().widthIn(max = 640.dp).padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 60.dp)) {
                Icon(painterResource(R.drawable.ic_peak_monitor), null, Modifier.size(24.dp), tint = colors.primary)
                Spacer(Modifier.width(8.dp))
                Title(if (sid != null) "本次会话统计" else "运行监控")
                Spacer(Modifier.weight(1f))
                if (now > 0 && c.notice.isEmpty() && (sid != null || c.tab != 2)) Hint(stamp(now) + " 更新")
                IconButton(onClick = c::back) {
                    Icon(painterResource(R.drawable.ic_sym_close), "关闭", Modifier.size(23.dp))
                }
            }
            if (sid == null) Tabs(listOf("实时","用量","额度"), c.tab) { c.tab = it }
            key(c.tab, sid) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (c.notice.isNotEmpty() && (sid != null || c.tab != 2)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(if (data == null) c.notice else c.notice + " · " + stamp(now) + " 快照",
                                Modifier.weight(1f), color = colors.onSurfaceVariant, style = type.bodySmall)
                            TextButton(onClick = { c.retry++ }) { Text("重试") }
                        }
                    }
                    when {
                        c.tab == 2 && sid == null -> Account(c, balance, toggle)
                        data == null -> if (c.notice.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
                        sid != null -> {
                            if (row == null) Hint("这条会话暂无同步统计。")
                            else {
                                Title(row.label("title"))
                                Speed(row, meter, now)
                                UsagePanel(c, listOf(row), now, false)
                            }
                            TextButton(onClick = { c.open() }) { Text("查看全部监控") }
                        }
                        c.tab == 0 -> Live(c, rows, now, meter)
                        else -> UsagePanel(c, rows, now, true)
                    }
                }
            }
        }
    }
}

private fun JSONObject.queueAge(): String {
    val count = optInt("queued")
    return if (count <= 0 || isNull("oldestSec")) "$count 条" else "$count 条 · 最早已等 " + clock(optLong("oldestSec"))
}

private fun JSONObject.workspaceIssue(): String? = when (optString("workspace")) {
    "timeout" -> "项目目录读取超时，其他项目可继续使用"
    "denied" -> "未获项目目录读取权限，请在 Mac 核对授权"
    "missing" -> "找不到项目目录，请检查磁盘连接"
    else -> null
}

private fun JSONObject.status() = when (label("state")) {
    "running" -> "进行中"
    "tool" -> "执行工具"
    "question" -> "待回复"
    "permission" -> "待授权"
    "offline" -> "未连接"
    else -> if (latest()?.optBoolean("aborted") == true) "已中断" else "空闲"
}

@Composable private fun Live(c: MonitorController, rows: List<JSONObject>, now: Long, meter: DeliveryMeter) {
    val active = rows.filter { it.busy() }
    val queued = rows.filter { it.optInt("queued") > 0 }.sortedByDescending { it.optLong("oldestSec") }
    val wait = active.count { it.waiting() }
    val recent = rows.filter { it.latest() != null }.maxByOrNull { it.latest()!!.optLong("last") }
    val target = active.filterNot { it.waiting() }.maxByOrNull { it.latest()?.optLong("last") ?: 0 } ?: recent
    if (target != null) Speed(target, meter, now) { c.selected = target.label("sid") }
    Title("当前任务")
    Tabs(listOf("全部 " + active.size, "运行中 " + (active.size - wait), "待处理 $wait"), c.filter) { c.filter = it }
    val visible = active.filter { c.filter == 0 || (c.filter == 2) == it.waiting() }
    if (visible.isEmpty()) Hint(if (active.isEmpty()) "已同步会话中暂无进行中的任务" else "当前分类下没有任务")
    for (row in visible) Block({ c.selected = row.label("sid") }) {
        val t = row.latest()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(row.label("title"), Modifier.weight(1f), fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            val tint = if (row.waiting()) colors.tertiary else colors.primary
            Text(row.status(), Modifier.background(tint.copy(alpha = .1f), RoundedCornerShape(12.dp))
                .padding(horizontal = 10.dp, vertical = 5.dp), style = type.labelMedium, color = tint)
        }
        if (t != null && t.isNull("end")) Split(describe(t), clock(now-t.optLong("start")))
        Hint(if (row.waiting()) "请在会话中处理" else if (t != null && t.isNull("end"))
            "本轮输出 " + count(t.optLong("output")) + " tokens" else "等待本轮统计")
    }
    if (queued.isNotEmpty()) {
        Title("等待执行")
        for (row in queued) Block({ c.selected = row.label("sid") }) {
            val issue = row.workspaceIssue()
            val stalled = row.optLong("oldestSec") >= 15 && !row.busy()
            Split(row.label("title"), row.queueAge(), if (stalled) colors.error else colors.primary)
            if (issue != null) Hint(issue)
            else if (stalled) Hint("执行尚未确认，请进入会话核对")
        }
    }
    if (c.data?.has("mac") == true || c.data?.has("hub") == true || rows.any { it.has("process") }) Block {
        Title("连接与设备")
        val mac = c.data?.optJSONObject("mac")
        if (mac?.has("agent") == true) {
            Split("Mac 索引", if (mac.optString("agent") == "online") "在线" else "离线")
            val codex = when (mac.optString("codex")) {
                "ok" -> "响应正常"
                "timeout" -> "响应超时"
                "unavailable" -> "暂不可用"
                else -> "未检测"
            }
            Split("Codex 服务", codex, if (codex in listOf("响应超时", "暂不可用")) colors.error else colors.onSurface)
        }
        for ((key, name) in listOf("mac" to "Mac", "hub" to "Hub")) {
            val node = c.data?.optJSONObject(key) ?: continue
            Split(name, "负载 " + node.optDouble("load") + " / " + node.optInt("cores") + " 核  ·  可用 " + node.optLong("disk") + " GiB")
        }
        val processes = rows.mapNotNull { it.optJSONObject("process") }
        if (processes.isNotEmpty()) {
            val total = processes.sumOf { it.optInt("count") }
            Split("Mac 会话进程", "$total 个 · CPU " + decimal(processes.sumOf { it.optDouble("cpu") }) + "%")
            val duplicates = processes.count { it.optInt("count") > 1 }
            if (duplicates > 0) Hint("$duplicates 条会话有多个连接进程")
        }
    }
}

private fun describe(t: JSONObject) = listOf(t.label("model"), effort(t.label("effort")),
    when (t.label("mode")) { "fast" -> "⚡快速"; "standard" -> "标准"; else -> "" })
    .filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "等待模型信息" }

@Composable private fun Speed(row: JSONObject, meter: DeliveryMeter, now: Long, action: (() -> Unit)? = null) {
    val t = row.latest()
    val values = t?.speeds().orEmpty()
    val lag = meter.lag(row.label("sid"), System.currentTimeMillis())
    if (action != null && values.isEmpty() && lag == null) return
    Block(action) {
        if (action != null) Split(row.label("title"), row.status(), colors.primary)
        values.lastOrNull()?.let { speed ->
            Hint(if (t?.isNull("end") == true && row.busy()) "本轮速度 · 估算" else "最近一轮 · 估算")
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(decimal(speed), style = type.headlineLarge,
                    fontWeight = FontWeight.SemiBold, color = colors.primary)
                Hint("tok/s")
            }
        }
        if (values.size > 1) Chart(values, false)
        if (t != null) {
            if (action == null) {
                Split(describe(t), row.status(), colors.primary)
                val end = if (!t.isNull("end")) t.optLong("end") else if (row.busy()) now else 0L
                Split("本轮总耗时", clock(end-t.optLong("start")))
                Split("已记录工具用时", decimal(t.optDouble("tools"))+" 秒")
                if (row.waiting() && !row.isNull("since"))
                    Split("等待你操作", clock(now-row.optLong("since")/1000))
                Split("本轮输出", count(t.optLong("output"))+" tokens")
            }
            if (!t.isNull("first")) Split("首个 Token", count(t.optLong("first")) + " ms")
        }
        if (action == null && !row.isNull("queued")) Split("排队消息", row.queueAge())
        if (action == null) row.workspaceIssue()?.let { Hint(it) }
        if (lag != null) Split("Hub 至手机", "≈ $lag ms")
        if (action == null) row.optJSONObject("process")?.let { process ->
            Split("Mac 会话进程", "CPU " + decimal(process.optDouble("cpu")) +
                "% · RSS " + (process.optLong("rssKiB") / 1024) + " MiB")
        }
    }
}

@Composable private fun Chart(values: List<Double>, bars: Boolean) {
    val tint = colors.primary
    Canvas(Modifier.fillMaxWidth().height(76.dp)) {
        val top = values.max().coerceAtLeast(1.0)
        val points = values.mapIndexed { i, v ->
            Offset(if (bars) size.width*(i+.5f)/values.size else size.width*i/values.lastIndex,
                size.height - (size.height-6.dp.toPx())*(v/top).toFloat())
        }
        if (bars) {
            points.forEachIndexed { i, p ->
                if (values[i] > 0) drawLine(if (i == values.lastIndex) tint else tint.copy(alpha = .43f),
                    Offset(p.x,size.height), p, size.width/values.size*.63f)
            }
        } else {
            val line = Path().apply { points.forEachIndexed { i, p -> if (i == 0) moveTo(p.x,p.y) else lineTo(p.x,p.y) } }
            drawPath(line, tint, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            line.lineTo(size.width, size.height)
            line.lineTo(0f, size.height)
            drawPath(line, Brush.verticalGradient(listOf(tint.copy(alpha = .23f), Color.Transparent)))
            drawCircle(tint, 3.dp.toPx(), points.last())
        }
    }
}

@Composable private fun UsagePanel(c: MonitorController, rows: List<JSONObject>, now: Long, all: Boolean) {
    val periods = listOf(1,7,30)
    Tabs(listOf("今天","近 7 天","近 30 天"), periods.indexOf(c.days)) { c.days = periods[it] }
    val usage = remember(rows,c.days,now) { Usage(rows, c.days, now) }
    val v = usage.sum
    Block {
        Hint("总用量 · tokens")
        Text(count(v.total), style = type.headlineMedium, fontWeight = FontWeight.Bold)
        if (c.days > 1 && v.total > 0) {
            Chart(usage.daily.values.map { it.toDouble() }, true)
            Split(usage.daily.keys.first().takeLast(5), "今天")
        }
        Split("输入", count(v.input))
        if (v.input > 0) {
            val ratio = v.cached.toFloat()/v.input
            LinearProgressIndicator(progress = { ratio }, modifier = Modifier.fillMaxWidth())
            Hint("其中缓存命中 " + count(v.cached) + "  ·  " + decimal(ratio*100.0) + "%")
        }
        Split("输出", count(v.output))
        Hint("其中推理 " + count(v.reasoning))
        Split("模型响应", count(v.replies) + " 次")
        Hint("按北京时间统计已同步会话中有记录的输入与输出。缓存和推理已包含在内。")
        if (rows.any { !it.has("report") || it.report().length() == 0 || it.report().optBoolean("partial") })
            Hint("部分会话缺少完整记录，实际用量可能更高。")
    }
    if (all && v.total > 0) {
        for ((title, items) in listOf("按项目" to usage.projects, "按模型" to usage.models, "按会话" to usage.sessions)) {
            Block {
                Title(title)
                items.entries.sortedByDescending { it.value }.forEach { (key, value) ->
                    val session = if (items === usage.sessions) rows.find { it.label("sid") == key } else null
                    Row(if (session != null) Modifier.fillMaxWidth().clickable { c.selected = key }.heightIn(min = 44.dp)
                        else Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(session?.label("title") ?: key, Modifier.weight(1f).padding(end = 8.dp),
                            maxLines = 1, overflow = TextOverflow.Ellipsis, style = type.bodyMedium)
                        Text(count(value), style = type.bodyMedium, color = colors.primary)
                        if (session != null) Icon(painterResource(R.drawable.ic_sym_chevron_right), "详情", Modifier.size(18.dp))
                    }
                    if (items === usage.projects) {
                        val share = value.toDouble()/v.total
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            LinearProgressIndicator(progress = { share.toFloat() }, modifier = Modifier.weight(1f))
                            Spacer(Modifier.width(10.dp))
                            Hint(decimal(share*100) + "%")
                        }
                    }
                }
            }
        }
    }
    if (usage.comparison.isNotEmpty()) Block {
        Title("快速与标准 · 近 7 天")
        for ((name, pair) in usage.comparison) {
            Title(name)
            if (pair.first.size >= 3 && pair.second.size >= 3 && median(pair.second) > 0) {
                val delta = 100*(median(pair.first)/median(pair.second)-1)
                Split("快速相对标准", (if (delta > 0) "+" else "") + decimal(delta) + "%", colors.primary)
            }
            for ((label, list) in listOf("快速" to pair.first, "标准" to pair.second)) {
                Split(label + " · " + list.size + " 轮", decimal(median(list)) + " tok/s")
                val samples = usage.firstToken[name to if (label == "快速") "fast" else "standard"]
                if (!samples.isNullOrEmpty()) Hint("首个 Token 等待中位数 " + decimal(median(samples)/1000) + " 秒")
            }
        }
        Hint("按已完成轮次的估算速度取中位数，每个会话最多取最近 100 轮。")
    }
}

@Composable private fun Account(c: MonitorController, balance: DeepSeekBalance, toggle: (Boolean) -> Unit) {
    val now = System.currentTimeMillis()/1000
    val windows = quotaWindows(c.quota, now)
    SubscriptionCard(subscriptionPlan(c.quota, now), subscriptionPeriod(c.quota, now), false)
    Block {
        if (windows.isEmpty()) Hint("暂无有效额度数据")
        for (w in windows) {
            val tint = if (w.free < 15) colors.error else colors.primary
            Split(w.label + "剩余", decimal(w.free) + "%", tint)
            LinearProgressIndicator(progress = { w.free.toFloat()/100 }, modifier = Modifier.fillMaxWidth(), color = tint)
            if (w.reset > 0) Hint(stamp(w.reset,"M 月 d 日 HH:mm") + " 重置")
            if (w.minutes == 10080 && w.reset > 0) {
                val predicted = c.forecast
                if (predicted != null) Hint("预计重置前剩余 " + decimal(predicted) + "%")
            }
        }
    }
    Block { BalanceRow(balance) }
    Block {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Title("应用内提醒")
            Spacer(Modifier.weight(1f))
            Switch(c.reminders, toggle)
        }
        Hint("周额度低于 15%、订阅剩余 3 天以内、DeepSeek 余额偏低、连接异常或任务进度异常时，在前台提醒。")
        Hint("统计直接读取用量记录，不调用模型。")
    }
}
