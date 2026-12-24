package app.hapi.companion.feature.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.rememberTextMeasurer
import app.hapi.companion.R
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.hapi.companion.ui.theme.hapi
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONObject

internal data class QuotaWindow(val free: Double, val minutes: Int, val reset: Long) {
    val label: String get() = when {
        minutes <= 0 -> "当前周期"
        minutes == 10080 -> "每周额度"
        minutes % 1440 == 0 -> "${minutes / 1440} 天额度"
        minutes % 60 == 0 -> "${minutes / 60} 小时额度"
        else -> "$minutes 分钟额度"
    }
}

internal fun quotaWindows(raw: String, now: Long): List<QuotaWindow> {
    val data = JSONObject(raw)
    val windows = data.optJSONArray("windows") ?: return emptyList()
    if (!data.optBoolean("ok") || now - data.optLong("fetched") > 150) return emptyList()
    return (0 until windows.length()).mapNotNull { index ->
        val row = windows.optJSONObject(index) ?: return@mapNotNull null
        val remaining = row.optDouble("remaining")
        val reset = row.optLong("reset")
        if (remaining !in 0.0..100.0 || (reset != 0L && reset <= now)) null
        else QuotaWindow(remaining, row.optInt("minutes"), reset)
    }.sortedBy { it.free }
}

internal data class SubscriptionPeriod(val until: Long, val days: Int) {
    val date: String get() = SimpleDateFormat("yyyy 年 M 月 d 日", Locale.CHINA).format(Date(until * 1000))
}

internal fun subscriptionPlan(raw: String, now: Long): String? {
    val data = JSONObject(raw)
    if (now - data.optLong("fetched") !in -60L..150L) return null
    return (data.opt("subscriptionPlan") as? String)?.trim()?.takeIf { it.length in 1..32 }
}

internal fun subscriptionPeriod(raw: String, now: Long): SubscriptionPeriod? {
    val data = JSONObject(raw)
    if (now - data.optLong("fetched") !in -60L..150L) return null
    val end = data.optLong("subscriptionUntil")
    if (end <= now || end > now + 366L * 86400) return null
    return SubscriptionPeriod(end, ((end - now + 86399) / 86400).toInt())
}

internal fun List<QuotaWindow>.headline() = firstOrNull { it.minutes == 10080 } ?: firstOrNull()

internal fun ContextUsageIndicator.freeTokens(): Long? {
    val limit = windowTokens ?: return null
    val used = usedTokens ?: return null
    return (limit - used).coerceAtLeast(0)
}

private fun percent(value: Double) = when {
    value > 0 && value < 1 -> "<1%"
    value > 99 && value < 100 -> ">99%"
    else -> "${value.roundToInt()}%"
}

private fun count(value: Long) = String.format(Locale.US, "%,d", value)

@Composable
private fun meterColor(remaining: Double?, account: Boolean): Color {
    val dark = MaterialTheme.hapi.isDark
    return when {
        remaining == null -> MaterialTheme.colorScheme.outline
        remaining <= 10 -> MaterialTheme.colorScheme.error
        remaining <= 30 -> if (dark) Color(0xFFFFBD69) else Color(0xFFA25109)
        account -> if (dark) Color(0xFFB8B4FF) else Color(0xFF5754B2)
        else -> if (dark) Color(0xFF69D9C1) else Color(0xFF08786A)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TokenMeters(usage: ContextUsageIndicator?, fetch: (suspend () -> String)?, foreground: Boolean,
    balance: app.hapi.companion.DeepSeekBalance? = null,
    sessionId: String? = null,
) {
    var windows by remember(fetch) { mutableStateOf(emptyList<QuotaWindow>()) }
    var plan by remember(fetch) { mutableStateOf<String?>(null) }
    var period by remember(fetch) { mutableStateOf<SubscriptionPeriod?>(null) }
    var loading by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    var panel by remember { mutableStateOf("") }
    LaunchedEffect(fetch, foreground, reload) {
        if (fetch == null || !foreground) return@LaunchedEffect
        while (true) {
            loading = true
            windows = try {
                val raw = fetch()
                val now = System.currentTimeMillis() / 1000
                plan = subscriptionPlan(raw, now)
                period = subscriptionPeriod(raw, now)
                quotaWindows(raw, now)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                plan = null
                period = null
                emptyList()
            } finally {
                loading = false
            }
            delay(if (windows.isEmpty()) 30_000L else 60_000L)
        }
    }
    val free = usage?.freeTokens()
    val context = if (free != null && usage.windowTokens != null && usage.windowTokens > 0)
        100.0 * free / usage.windowTokens else null
    val headline = windows.headline()
    val colors = MaterialTheme.colorScheme
    val contextTint = meterColor(context, false)
    Box {
        Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Meter(false, contextTint, context, free?.let { ContextUsage.formatTokenCount(it.toDouble()) },
                "对话上下文" + (free?.let { "，剩余 $it 个 token" } ?: "，暂无数据")) { panel = "context" }
            Box(Modifier.width(1.dp).height(13.dp).background(colors.outlineVariant))
            AccountMeter(headline, period, foreground && panel.isEmpty()) { panel = "quota" }
        }
        DropdownMenu(expanded = panel == "context", onDismissRequest = { panel = "" },
            modifier = Modifier.width(278.dp), shape = RoundedCornerShape(22.dp),
            containerColor = colors.surface, shadowElevation = 5.dp) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 19.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("对话上下文", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (context != null) {
                    Readout("剩余 " + count(free!!) + " tokens", context, contextTint)
                    Hint("已用 " + count(usage.usedTokens!!) + "  /  总量 " + count(usage.windowTokens!!))
                    Hint(if (usage.estimated) "按模型窗口估算，压缩后余量会变化。" else "按最近一次上报计算，压缩后余量会变化。")
                } else {
                    Hint(if (usage == null) "等待这段对话的用量数据。" else "已用 ${usage.used} tokens，暂未上报上下文上限。")
                }
            }
        }
        if (panel == "quota") {
            ModalBottomSheet(onDismissRequest = { panel = "" },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = colors.surfaceContainerLow) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)
                    .navigationBarsPadding().padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Codex 账号额度", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    SubscriptionCard(plan, period, loading)
                    Surface(shape = RoundedCornerShape(20.dp), color = colors.surface) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (windows.isEmpty()) {
                                Hint(if (loading) "正在读取 Mac 上的额度…" else "暂时无法读取额度，请确认 Mac 在线。")
                                if (!loading && fetch != null) TextButton(onClick = { reload++ }) { Text("重新读取") }
                            } else {
                                windows.forEach { item ->
                                    Readout(item.label, item.free, meterColor(item.free, true))
                                    if (item.reset > 0) {
                                        val time = SimpleDateFormat("M 月 d 日 HH:mm", Locale.CHINA).format(Date(item.reset * 1000))
                                        Hint("$time 重置 · 手机当地时间")
                                    }
                                }
                                if (windows.size > 1) Hint("顶部显示" + headline?.label + "的剩余比例。")
                            }
                        }
                    }
                    if (balance != null) {
                        Text("长期记忆", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                        Surface(shape = RoundedCornerShape(20.dp), color = colors.surface) {
                            app.hapi.companion.BalanceRow(balance)
                        }
                        Hint("记忆整理使用 DeepSeek API，单独计费。")
                    }
                    val monitor = app.hapi.companion.feature.monitor.LocalMonitor.current
                    if (monitor != null && sessionId != null) {
                        Surface(shape = RoundedCornerShape(20.dp), color = colors.surface) {
                            Column {
                                listOf("本次会话统计" to sessionId, "查看全部监控" to null).forEach { (label, sid) ->
                                    TextButton(onClick = { panel = ""; monitor.open(sid) }, modifier = Modifier.fillMaxWidth()) {
                                        Text(label, Modifier.weight(1f).padding(start = 8.dp))
                                        Icon(painterResource(R.drawable.ic_sym_chevron_right), null, Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun Readout(label: String, free: Double, tint: Color) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(percent(free), color = tint, fontWeight = FontWeight.SemiBold)
    }
    LinearProgressIndicator(progress = { (free / 100).toFloat() }, modifier = Modifier.fillMaxWidth().height(5.dp),
        color = tint, trackColor = tint.copy(alpha = .14f), gapSize = 0.dp, drawStopIndicator = {})
}

@Composable
private fun periodTint(days: Int): Color = when {
    days <= 3 -> MaterialTheme.colorScheme.error
    days <= 7 -> if (MaterialTheme.hapi.isDark) Color(0xFFFFBD69) else Color(0xFFA25109)
    else -> MaterialTheme.colorScheme.primary
}

@Composable
internal fun SubscriptionCard(plan: String?, period: SubscriptionPeriod?, loading: Boolean) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(20.dp), color = colors.surface) {
        Box(Modifier.fillMaxWidth()) {
            val dark = MaterialTheme.hapi.isDark
            val sky = if (dark) Color(0xFF28365C) else Color(0xFFE8EFFF)
            Box(Modifier.matchParentSize().background(Brush.horizontalGradient(listOf(colors.surface, sky))))
            Canvas(Modifier.align(Alignment.BottomEnd).fillMaxWidth(.67f).height(40.dp)) {
                val x = size.width / 220f
                val y = size.height / 72f
                fun ridge(color: Color, vararg points: Int) {
                    val path = Path()
                    path.moveTo(points[0] * x, points[1] * y)
                    for (i in 2 until points.size step 2) path.lineTo(points[i] * x, points[i + 1] * y)
                    path.close()
                    drawPath(path, color)
                }
                val sun = Offset(118*x, 46*y)
                drawCircle(if (dark) Color(0xFFFFF6CF) else Color(0xFFFFCD7D), 5.dp.toPx(), sun)
                if (dark) drawCircle(Color(0xFF273459), 4.6.dp.toPx(), sun - Offset(2.dp.toPx(), 1.dp.toPx()))
                ridge(Color(0x337DA5F5), 0,72, 81,49, 114,61, 158,40, 200,57, 220,46, 220,72)
                ridge(if (dark) Color(0xFF4D609A) else Color(0xFFA7BEF4),
                    92,72, 158,40, 193,63, 220,52, 220,72)
                ridge(Color(0xB3F0F6FF), 136,51, 158,40, 175,51, 158,46, 163,51, 151,47)
                ridge(if (dark) Color(0xFF394978) else Color(0xFF7896DF),
                    120,72, 178,60, 197,67, 220,55, 220,72)
            }
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 26.dp),
                verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(plan?.let { "ChatGPT $it" } ?: "ChatGPT 订阅", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Hint(when {
                        period != null -> "本期截至 " + period.date
                        plan == "Free" -> "当前使用免费套餐"
                        loading && plan == null -> "正在读取订阅信息…"
                        else -> "暂未获取本期截止时间"
                    })
                }
                if (period != null) {
                    val tint = periodTint(period.days)
                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("剩", Modifier.alignByBaseline(), color = tint)
                        Text(period.days.toString(), Modifier.alignByBaseline(), color = tint,
                            style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        Text("天", Modifier.alignByBaseline(), color = tint)
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountMeter(window: QuotaWindow?, period: SubscriptionPeriod?, running: Boolean, open: () -> Unit) {
    val rotate = period != null && window != null
    var days by remember(rotate) { mutableStateOf(false) }
    val opacity = remember { Animatable(1f) }
    LaunchedEffect(rotate, running) {
        opacity.snapTo(1f)
        if (!rotate || !running) return@LaunchedEffect
        while (true) {
            delay(4800)
            opacity.animateTo(0f, tween(90))
            days = !days
            opacity.animateTo(1f, tween(110))
        }
    }
    val showDate = period != null && (days || window == null)
    val quota = window?.free
    val label = (window?.let { it.label + "剩余 " + percent(it.free) } ?: "账号额度暂无数据") +
        (period?.let { "，订阅剩余 " + it.days + " 天" } ?: "")
    val quotaText = quota?.let(::percent)
    val daysText = period?.let { "${it.days}天" }
    Meter(true, if (showDate) periodTint(requireNotNull(period).days) else meterColor(quota, true),
        quota, if (showDate) daysText else quotaText, label,
        alternate = if (showDate) quotaText else daysText,
        calendar = showDate, opacity = { opacity.value }, click = open)
}

@Composable
private fun Meter(account: Boolean, tint: Color, free: Double?, text: String?, label: String,
    alternate: String? = null, calendar: Boolean = false, opacity: () -> Float = { 1f }, click: () -> Unit,
) {
    val style = MaterialTheme.typography.labelMedium.copy(
        fontFeatureSettings = "tnum", fontWeight = FontWeight.SemiBold,
    )
    // Reserve only the wider of the two rotating labels, keeping both icons anchored.
    val labelWidth = if (alternate != null && text != null) {
        val measurer = rememberTextMeasurer()
        val pixels = maxOf(measurer.measure(text, style).size.width, measurer.measure(alternate, style).size.width)
        with(LocalDensity.current) { pixels.toDp() }
    } else 0.dp
    Row(Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = click)
        .semantics { contentDescription = label }.heightIn(min = 48.dp).widthIn(min = 48.dp)
        .graphicsLayer { alpha = opacity() }
        .padding(horizontal = 6.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        if (calendar) Icon(painterResource(R.drawable.ic_calendar), null, Modifier.size(17.dp), tint = tint)
        else Canvas(Modifier.size(17.dp)) {
            val u = size.width / 20
            if (!account) {
                val stroke = Stroke(2.7f * u, cap = StrokeCap.Round)
                drawCircle(tint.copy(alpha = .19f), 8*u, style = stroke)
                if (free != null && free > 0) drawArc(tint, -90f, (3.6 * free).toFloat(), false,
                    Offset(2*u,2*u), Size(16*u,16*u), style = stroke)
                drawCircle(tint, 1.7f*u)
            } else {
                val stroke = Stroke(1.8f*u, cap = StrokeCap.Round)
                drawOval(tint, Offset(2*u, 2*u), Size(16*u, 6*u), style = stroke)
                for (y in listOf(7, 12)) drawArc(tint, 0f, 180f, false,
                    Offset(2*u, y*u), Size(16*u, 6*u), style = stroke)
                for (x in listOf(2,18)) drawLine(tint, Offset(x*u,5*u), Offset(x*u,15*u), 1.8f*u)
            }
        }
        Text(text ?: "—", Modifier.padding(start = 4.dp).widthIn(min = labelWidth),
            color = tint, style = style, maxLines = 1)
    }
}
