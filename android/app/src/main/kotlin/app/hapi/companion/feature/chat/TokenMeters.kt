package app.hapi.companion.feature.chat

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
) {
    var windows by remember(fetch) { mutableStateOf(emptyList<QuotaWindow>()) }
    var loading by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    var panel by remember { mutableStateOf("") }
    LaunchedEffect(fetch, foreground, reload) {
        if (fetch == null || !foreground) return@LaunchedEffect
        while (true) {
            loading = true
            windows = try {
                val raw = fetch()
                quotaWindows(raw, System.currentTimeMillis() / 1000)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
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
    val quota = windows.firstOrNull()?.free
    val colors = MaterialTheme.colorScheme
    val contextTint = meterColor(context, false)
    val quotaTint = meterColor(quota, true)
    Box {
        Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Meter(false, contextTint, context, free?.let { ContextUsage.formatTokenCount(it.toDouble()) },
                "对话上下文" + (free?.let { "，剩余 $it 个 token" } ?: "，暂无数据")) { panel = "context" }
            Box(Modifier.width(1.dp).height(13.dp).background(colors.outlineVariant))
            Meter(true, quotaTint, quota, quota?.let(::percent),
                "账号额度" + (quota?.let { "，剩余 " + percent(it) } ?: "，暂无数据")) { panel = "quota" }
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
                                Hint(if (windows.size > 1) "顶部显示剩余比例最低的额度。" else "按账号周期计算，显示剩余比例。")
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
private fun Meter(account: Boolean, tint: Color, free: Double?, text: String?, label: String, click: () -> Unit) {
    Row(Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = click)
        .semantics { contentDescription = label }.heightIn(min = 48.dp).widthIn(min = 48.dp)
        .padding(horizontal = 6.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(17.dp)) {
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
        Text(text ?: "—", Modifier.padding(start = 4.dp), color = tint,
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}
