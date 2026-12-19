package app.hapi.companion.feature.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
internal fun UpdateProgress(percent: Int) {
    val verifying = percent >= 100
    val colors = MaterialTheme.colorScheme
    val accent = colors.primary
    Dialog(onDismissRequest = {}, properties = DialogProperties(
        dismissOnBackPress = false, dismissOnClickOutside = false, usePlatformDefaultWidth = false,
    )) {
        Surface(
            modifier = Modifier.padding(horizontal = 28.dp).widthIn(max = 320.dp).fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            color = if (colors.surface.luminance() < .45f) colors.surfaceContainerHigh else colors.surface,
        ) {
            Column(Modifier.padding(horizontal = 22.dp, vertical = 20.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (verifying) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = accent)
                    } else {
                        Canvas(Modifier.size(20.dp)) {
                            val u = size.width / 20f
                            fun line(x: Int, y: Int, toX: Int, toY: Int) =
                                drawLine(accent, Offset(x * u, y * u), Offset(toX * u, toY * u),
                                    strokeWidth = 1.75f * u, cap = StrokeCap.Round)
                            line(10, 2, 10, 12)
                            line(6, 8, 10, 12)
                            line(14, 8, 10, 12)
                            line(3, 14, 3, 17)
                            line(3, 17, 17, 17)
                            line(17, 17, 17, 14)
                        }
                    }
                    Text(if (verifying) "正在校验" else "正在下载",
                        Modifier.weight(1f).padding(horizontal = 10.dp),
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                    if (!verifying) Text("$percent%", color = accent,
                        style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(14.dp))
                LinearProgressIndicator(
                    progress = { percent.coerceIn(0, 100) / 100f },
                    modifier = Modifier.fillMaxWidth().height(5.dp),
                    color = accent, trackColor = accent.copy(alpha = .12f),
                    strokeCap = StrokeCap.Round, gapSize = 0.dp, drawStopIndicator = {},
                )
            }
        }
    }
}
