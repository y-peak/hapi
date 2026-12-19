package app.hapi.companion.feature.chat

import androidx.compose.foundation.Canvas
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
    else -> fallback
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PeakControls(config: SessionConfigUi, permissions: () -> Unit, load: () -> Unit, model: (String?) -> Unit, effort: (String?) -> Unit) {
    var panel by remember { mutableStateOf("") }
    LaunchedEffect(config.active, config.model) { load() }
    val models = config.modelOptions.orEmpty()
    val levels = config.effortOptions.orEmpty()
    val current = normalizedCurrentModel(config)
    val selected = levels.indexOfFirst { it.value == normalizedCurrentEffort(config) }
    val labels = levels.map { effortLabel(it.value, it.label) }
    val colors = MaterialTheme.colorScheme
    val mode = config.permissionMode ?: "default"
    val access = when (mode) {
        "yolo" -> "完全访问"
        "read-only" -> "只读"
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
        Spacer(Modifier.width(6.dp))
        Box(Modifier.weight(1f).height(48.dp).clickable { load(); panel = "model" },
            contentAlignment = Alignment.CenterEnd) {
            val label = models.find { it.value == current }?.label?.removeSuffix(" · default") ?: current ?: "默认模型"
            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = style, color = colors.onSurface)
        }
        if (levels.isNotEmpty()) {
            val level = labels.getOrNull(selected) ?: config.effort ?: "默认"
            Box(Modifier.height(48.dp).widthIn(min = 36.dp, max = 50.dp)
                .clickable { panel = "effort" }.semantics { contentDescription = "推理强度 $level" }
                .padding(start = 5.dp), contentAlignment = Alignment.CenterStart) {
                Text(level, style = style, maxLines = 1, color = colors.onSurface.copy(alpha = .58f))
            }
        }
    }
    if (panel == "") return
    ModalBottomSheet(onDismissRequest = { panel = "" }) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp).padding(bottom = 24.dp)) {
            if (panel == "model") {
                Text("选择模型", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(16.dp))
                if (config.modelOptionsLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                else if (models.isEmpty()) Text("未获取到模型，请检查连接后重试")
                androidx.compose.foundation.lazy.LazyColumn {
                    items(models.size) { index ->
                        val option = models[index]
                        val chosen = option.value == current
                        Surface(selected = chosen, onClick = { model(option.value); panel = "" },
                            color = if (chosen) colors.primaryContainer else colors.surface,
                            shape = RoundedCornerShape(14.dp)) {
                            Row(Modifier.fillMaxWidth().padding(16.dp)) {
                                Text(option.label.replace(" · default", "  ·  默认"), Modifier.weight(1f))
                                if (chosen) Text("✓", color = colors.primary)
                            }
                        }
                    }
                }
            } else if (levels.isNotEmpty()) {
                var pos by remember(selected, levels) { mutableFloatStateOf(selected.coerceAtLeast(0).toFloat()) }
                Text("推理强度", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text("拖动滑块或点选档位，松开即应用", Modifier.padding(vertical = 8.dp), color = colors.onSurfaceVariant)
                if (levels.size > 1) Slider(value = pos, onValueChange = { pos = it },
                    onValueChangeFinished = { effort(levels[pos.roundToInt()].value) },
                    steps = levels.size - 2, valueRange = 0f..levels.lastIndex.toFloat(),
                    modifier = Modifier.semantics { contentDescription = "推理强度"; stateDescription = labels[pos.roundToInt()] })
                Row(Modifier.fillMaxWidth()) {
                    levels.forEachIndexed { i, option ->
                        Surface(selected = pos.roundToInt() == i, onClick = { pos = i.toFloat(); effort(option.value) },
                            modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp),
                            color = if (pos.roundToInt() == i) colors.primaryContainer else colors.surface) {
                            Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                                Text(labels[i], style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }
        }
    }
}
