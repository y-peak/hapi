package app.hapi.companion.feature.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.compose.foundation.clickable
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.hapi.protocol.catalog.PermissionMode
import kotlin.math.roundToInt
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import app.hapi.companion.R
import app.hapi.companion.ui.theme.hapi

@Composable
internal fun PeakTuneIcon(label: String) {
    val ink = MaterialTheme.colorScheme.primary
    Canvas(Modifier.size(22.dp).semantics { contentDescription = label }) {
        listOf(.69f, .31f, .58f).forEachIndexed { i, ratio ->
            val y = size.height * (.18f + i * .32f)
            drawLine(ink, Offset(2.dp.toPx(), y), Offset(size.width - 2.dp.toPx(), y), 1.5.dp.toPx(), StrokeCap.Round)
            drawCircle(ink, 2.7.dp.toPx(), Offset(size.width * ratio, y))
        }
    }
}

@Composable
internal fun PeakPermissions(config: SessionConfigUi, choose: (PermissionMode) -> Unit) {
    config.permissionModes.chunked(2).forEach { pair ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            pair.forEach { mode ->
                val selected = (config.permissionMode ?: "default") == mode.wireId
                val colors = MaterialTheme.colorScheme
                val danger = mode.wireId == "yolo"
                Surface(
                    selected = selected, onClick = { choose(mode) },
                    modifier = Modifier.weight(1f), shape = RoundedCornerShape(16.dp),
                    color = when {
                        !selected -> colors.surfaceVariant.copy(alpha = .45f)
                        danger -> colors.errorContainer
                        else -> colors.primaryContainer
                    },
                ) {
                    val title = when (mode.wireId) {
                        "default" -> "默认"
                        "read-only", "readOnly" -> "只读"
                        "auto", "autoReview" -> "自动"
                        "yolo" -> "完全访问"
                        else -> mode.label
                    }
                    Text(if (selected) "✓  $title" else title, Modifier.padding(16.dp),
                        color = if (danger) colors.error else colors.onSurface,
                        style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
    if (config.permissionMode == "yolo") {
        Text("完全访问可能无需确认就修改文件或执行命令。", color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall)
    }
}

private fun effortLabel(value: String?, fallback: String) = when (value) {
    null, "default" -> "默认"
    "none" -> "关闭"
    "minimal" -> "极低"
    "low" -> "低"
    "medium" -> "中"
    "high" -> "高"
    "xhigh" -> "极高"
    "max" -> "最大"
    "ultra" -> "超强"
    "persistent" -> "持续"
    else -> fallback
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PeakControls(card: IntRect, config: SessionConfigUi, permissions: () -> Unit, load: () -> Unit, model: (String?) -> Unit, effort: (String?) -> Unit, tier: (String) -> Unit) {
    var panel by remember { mutableStateOf("") }
    // This Popup owns a separate focusable Android window.
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) {
        panel = ""
    }
    LaunchedEffect(config.active, config.model) { load() }
    val models = config.modelOptions.orEmpty()
    val levels = config.effortOptions.orEmpty().filter { it.value != null }
    val current = normalizedCurrentModel(config)
    val selected = levels.indexOfFirst { it.value == normalizedCurrentEffort(config) }
    val labels = levels.map { effortLabel(it.value, it.label) }
    val colors = MaterialTheme.colorScheme
    val mode = if (config.permissionLoading) config.composerLabel?.permissionMode else config.permissionMode ?: "default"
    val access = when (mode) {
        null -> "权限"
        "yolo" -> "完全访问"
        "read-only", "readOnly" -> "只读"
        "autoReview", "auto" -> "自动"
        "default" -> "默认权限"
        else -> config.permissionModes.find { it.wireId == mode }?.label ?: mode
    }
    val style = MaterialTheme.typography.bodyMedium
    val dark = MaterialTheme.hapi.isDark
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.height(48.dp).widthIn(max = 80.dp).clickable(onClick = permissions),
            contentAlignment = Alignment.CenterStart) {
            Text(access, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (mode != "yolo") colors.onSurfaceVariant
                    else if (dark) Color(0xFFFF722E) else Color(0xFFB94109))
        }
        val modelName = config.composerLabel?.name ?: models.find { it.value == current }?.label?.removeSuffix(" · default") ?: current ?: "默认模型"
        val fast = config.fastModeAvailable && SessionConfigSections.isFastServiceTier(config.serviceTier)
        val showBolt = config.composerLabel?.fast ?: fast
        val effortText = SessionConfigSections.normalizeCodexReasoningEffort(config.composerLabel?.effort)
            ?.let { effortLabel(it, it) } ?: labels.getOrNull(selected) ?: "默认"
        val blue = if (dark) Color(0xFF90CBFF) else Color(0xFF0064C7)
        // The bolt already has an inset. Keep the extra space for the model on narrow screens.
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            Row(Modifier.height(48.dp).clickable { load(); panel = "level" }
                .padding(start = if (showBolt) 0.dp else 10.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (showBolt) {
                    Icon(painterResource(R.drawable.ic_sym_bolt), "快速模式已开启",
                        modifier = Modifier.size(18.dp), tint = blue)
                }
                Text(modelName, Modifier.weight(1f, fill = false), maxLines = 1,
                    overflow = TextOverflow.Ellipsis, style = style, color = colors.onSurface)
                Text(effortText, Modifier.padding(start = if (showBolt) 3.dp else 5.dp),
                    style = style, color = colors.onSurface.copy(alpha = .58f))
            }
            if (panel.isNotEmpty() && card != IntRect.Zero) {
                ModelPopover(card, dark, panel, onDismiss = { panel = "" }) {
                    if (panel == "model") {
                        DropdownMenuItem(text = { Text("返回推理强度", color = blue) }, onClick = { panel = "level" })
                        if (config.modelOptionsLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                        else if (models.isEmpty()) Text("暂时无法获取模型", Modifier.padding(16.dp))
                        models.forEach { option ->
                            DropdownMenuItem(text = {
                                Text(option.label.replace(" · default", " · 默认"),
                                    color = if (option.value == current) blue else colors.onSurface)
                            }, onClick = { model(option.value); panel = "level" },
                                trailingIcon = { if (option.value == current) Icon(painterResource(R.drawable.ic_sym_check), null, tint = blue) })
                        }
                    } else {
                        var pos by remember(current, selected, levels) { mutableFloatStateOf(selected.toFloat()) }
                        val level = labels.getOrNull(pos.roundToInt()) ?: "默认"
                        Box(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                            if (config.fastModeAvailable) IconButton(
                                onClick = { tier(if (fast) "standard" else "fast") }, modifier = Modifier.align(Alignment.TopStart)
                            ) {
                                Icon(painterResource(R.drawable.ic_sym_bolt), if (fast) "关闭快速模式" else "开启快速模式",
                                    tint = if (fast) blue else colors.onSurfaceVariant)
                            }
                            Column(Modifier.align(Alignment.TopCenter).widthIn(max = 180.dp)
                                .clickable { load(); panel = "model" }.padding(top = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(level, color = blue, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
                                Text("$modelName ›", color = colors.onSurfaceVariant, style = style,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            IconButton(onClick = { pos = -1f; effort(null) }, modifier = Modifier.align(Alignment.TopEnd)) {
                                Icon(painterResource(R.drawable.ic_sym_refresh), "恢复默认推理强度", tint = colors.onSurfaceVariant)
                            }
                        }
                        if (levels.size > 1) {
                            val last = levels.lastIndex
                            Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(48.dp)) {
                                Canvas(Modifier.fillMaxSize()) {
                                    val h = 26.dp.toPx()
                                    val r = h / 2
                                    val start = Offset(0f, center.y - r)
                                    val corner = CornerRadius(r, r)
                                    val step = (size.width - h) / last
                                    drawRoundRect(colors.onSurface.copy(alpha = .13f), start, Size(size.width, h), corner)
                                    if (pos >= 0) drawRoundRect(Color(0xFF0986FA), start, Size(h + step * pos, h), corner)
                                    repeat(levels.size) { i ->
                                        drawCircle(colors.onSurface.copy(alpha = .32f), 2.4.dp.toPx(), Offset(r + step * i, center.y))
                                    }
                                    if (pos >= 0) drawCircle(Color.White, 15.dp.toPx(), Offset(r + step * pos, center.y))
                                }
                                Slider(value = pos.coerceAtLeast(0f), onValueChange = { pos = it },
                                    onValueChangeFinished = {
                                        pos = pos.coerceAtLeast(0f)
                                        effort(levels[pos.roundToInt()].value)
                                    },
                                    colors = SliderDefaults.colors(
                                        thumbColor = Color.Transparent, activeTrackColor = Color.Transparent,
                                        inactiveTrackColor = Color.Transparent, activeTickColor = Color.Transparent,
                                        inactiveTickColor = Color.Transparent,
                                    ),
                                    steps = last - 1, valueRange = 0f..last.toFloat(),
                                    modifier = Modifier.fillMaxSize().semantics {
                                        contentDescription = "推理强度"; stateDescription = level
                                    })
                            }
                        } else if (levels.isNotEmpty()) {
                            TextButton(onClick = { effort(levels.first().value) }) { Text(labels.first()) }
                        }
                    }
                }
            }
        }
    }
}

internal data class ModelPosition(val card: IntRect, val gap: Int, val top: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize,
    ): IntOffset {
        // Align to the whole card. The model label alone moves with the permission text.
        val end = if (layoutDirection == LayoutDirection.Ltr) card.right - popupContentSize.width else card.left
        val x = end.coerceIn(gap, (windowSize.width - popupContentSize.width - gap).coerceAtLeast(gap))
        return IntOffset(x, (card.top - gap - popupContentSize.height).coerceAtLeast(top))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelPopover(card: IntRect, dark: Boolean, panel: String, onDismiss: () -> Unit, body: @Composable () -> Unit) {
    val density = LocalDensity.current
    val gap = with(density) { 10.dp.roundToPx() }
    val top = WindowInsets.statusBars.getTop(density) + gap
    val room = with(density) { (card.top - top - gap).toDp() }
    val width = with(density) { card.width.toDp() }
    val fill = if (dark) Color(0xFF2B2B2B) else MaterialTheme.colorScheme.surface
    val scroll = key(panel) { rememberScrollState() }
    if (room < 132.dp) {
        ModalBottomSheet(onDismissRequest = onDismiss, containerColor = fill) {
            Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(12.dp)) { body() }
        }
        return
    }
    Popup(popupPositionProvider = ModelPosition(card, gap, top), onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true)) {
        Surface(modifier = Modifier.width(minOf(width, 284.dp)).heightIn(max = minOf(room, 350.dp)),
            color = fill, shape = RoundedCornerShape(22.dp), shadowElevation = 4.dp,
            border = androidx.compose.foundation.BorderStroke(.7.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = .55f))) {
            Column(Modifier.verticalScroll(scroll).padding(vertical = 8.dp)) { body() }
        }
    }
}
