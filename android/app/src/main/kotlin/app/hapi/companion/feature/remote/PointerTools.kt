package app.hapi.companion.feature.remote

import androidx.compose.foundation.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.draw.rotate
import app.hapi.companion.R
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

internal class PointerState {
    var trackpad by mutableStateOf(false)
    var keyboard by mutableStateOf(false)
    var text by mutableStateOf("")
    var cursor by mutableStateOf(Offset(.5f, .5f))
    fun move(delta: Offset, width: Float, height: Float) {
        if (width <= 0 || height <= 0) return
        cursor = Offset((cursor.x + delta.x / width).coerceIn(0f, 1f),
            (cursor.y + delta.y / height).coerceIn(0f, 1f))
    }
}

private val virtualKeys = listOf(
    "←" to "left", "↑" to "arrowUp", "↓" to "arrowDown", "→" to "right",
    "退格" to "backspace", "Tab" to "tab", "回车" to "enter", "Esc" to "escape",
    "行首" to "lineStart", "行尾" to "lineEnd", "撤销" to "undo", "保存" to "save",
)

@Composable
internal fun PointerTools(link: RemoteLink, pointer: PointerState) {
    val colors = MaterialTheme.colorScheme
    val compact = LocalConfiguration.current.screenHeightDp < 480
    Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp), shape = RoundedCornerShape(18.dp),
        color = colors.surfaceContainerLow) {
        Column(Modifier.padding(horizontal = 6.dp, vertical = 3.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for ((label, icon) in listOf("触摸板" to R.drawable.ic_remote_pad, "键盘" to R.drawable.ic_remote_keyboard)) {
                    val pad = icon == R.drawable.ic_remote_pad
                    val selected = if (pad) pointer.trackpad else pointer.keyboard
                    TextButton(
                        onClick = { if (pad) pointer.trackpad = !selected else pointer.keyboard = !selected },
                        colors = ButtonDefaults.textButtonColors(
                            containerColor = if (selected) colors.primaryContainer else Color.Transparent,
                            contentColor = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant),
                        modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 4.dp),
                    ) {
                        Icon(painterResource(icon), null, Modifier.size(20.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(label, maxLines = 1)
                    }
                }
                for ((label, kind) in listOf("上滚" to "up", "下滚" to "down")) {
                    IconButton({ link.command(Control(kind, label)) }, enabled = !link.busy) {
                        Icon(painterResource(R.drawable.ic_sym_arrow_upward), label,
                            Modifier.size(21.dp).rotate(if (kind == "up") 0f else 180f))
                    }
                }
            }
            if (pointer.keyboard && !compact) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    OutlinedTextField(pointer.text, {
                        if (it.length <= 2000 && it.none(Char::isISOControl)) pointer.text = it
                    }, modifier = Modifier.weight(1f), singleLine = true,
                        shape = RoundedCornerShape(14.dp), placeholder = { Text("输入到 Mac，不回车", style = MaterialTheme.typography.bodySmall) })
                    TextButton(onClick = {
                        val text = pointer.text
                        link.command(Control("type", "输入文字", text), onSuccess = {
                            if (pointer.text == text) pointer.text = ""
                        })
                    }, enabled = !link.busy && pointer.text.isNotEmpty()) { Text("输入") }
                }
            }
            if (pointer.trackpad || pointer.keyboard) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (pointer.trackpad) {
                        for ((label, kind) in listOf("单击" to "click", "双击" to "doubleClick", "右键" to "rightClick")) {
                            TextButton({
                                link.command(Control(kind, label, point = pointer.cursor.x to pointer.cursor.y))
                            }, enabled = !link.busy, contentPadding = PaddingValues(horizontal = 8.dp)) { Text(label) }
                        }
                    }
                    if (pointer.keyboard) for ((label, kind) in virtualKeys) {
                        Button({ link.command(Control(kind, label)) }, enabled = !link.busy,
                            shape = RoundedCornerShape(10.dp), colors = ButtonDefaults.buttonColors(
                                containerColor = colors.surface, contentColor = colors.onSurface),
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            modifier = Modifier.widthIn(min = if (compact) 44.dp else 48.dp)) { Text(label) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PointerMarker(pointer: PointerState, ratio: Float) {
    Canvas(Modifier.fillMaxSize()) {
        val w = minOf(size.width, size.height * ratio)
        val target = center + Offset((pointer.cursor.x - .5f) * w, (pointer.cursor.y - .5f) * w / ratio)
        drawCircle(Color.Black, 9.dp.toPx(), target, style = Stroke(4.dp.toPx()))
        drawCircle(Color.White, 9.dp.toPx(), target, style = Stroke(2.dp.toPx()))
        drawCircle(Color(0xff4295ff), 2.dp.toPx(), target)
    }
}
