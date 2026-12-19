package app.hapi.companion.feature.home

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

private val mint = Color(0xFF8FFAE1)

@Composable
internal fun UpdateProgress(percent: Int) {
    val verifying = percent >= 100
    Dialog(onDismissRequest = {}, properties = DialogProperties(
        dismissOnBackPress = false, dismissOnClickOutside = false, usePlatformDefaultWidth = false,
    )) {
        Column(
            Modifier.padding(horizontal = 24.dp).widthIn(max = 344.dp).fillMaxWidth()
                .clip(RoundedCornerShape(26.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF272B54), Color(0xFF42477C), Color(0xFF414D80))))
                .padding(horizontal = 22.dp, vertical = 21.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(36.dp).background(mint.copy(alpha = .10f), CircleShape),
                    contentAlignment = Alignment.Center) {
                    if (verifying) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = mint)
                    } else {
                        Canvas(Modifier.size(20.dp)) {
                            val u = size.width / 20f
                            fun line(x: Int, y: Int, toX: Int, toY: Int) =
                                drawLine(mint, Offset(x * u, y * u), Offset(toX * u, toY * u),
                                    strokeWidth = 1.75f * u, cap = StrokeCap.Round)
                            line(10, 2, 10, 12)
                            line(6, 8, 10, 12)
                            line(14, 8, 10, 12)
                            line(3, 14, 3, 17)
                            line(3, 17, 17, 17)
                            line(17, 17, 17, 14)
                        }
                    }
                }
                Text(if (verifying) "正在校验" else "正在下载", color = Color.White,
                    modifier = Modifier.weight(1f).padding(horizontal = 11.dp),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                if (!verifying) Text("${percent.coerceAtLeast(0)}%", color = mint,
                    style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(16.dp))
            SweepProgress(percent.coerceIn(0, 100) / 100f, verifying)
        }
    }
}

@Composable
private fun SweepProgress(fraction: Float, verifying: Boolean) {
    val transition = rememberInfiniteTransition(label = "download")
    val phase by transition.animateFloat(
        0f, 1f, infiniteRepeatable(tween(1350, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "reflected light",
    )
    val track = Brush.horizontalGradient(listOf(Color(0xFFFFAED9), Color(0xFFBCA6FF), Color(0xFF7DCBFF), mint))
    val semantics = if (verifying) Modifier.progressSemantics() else Modifier.progressSemantics(fraction)
    Canvas(Modifier.fillMaxWidth().height(12.dp).clip(CircleShape).then(semantics)) {
        drawRect(Color.White.copy(alpha = .14f))
        drawSweep(fraction, phase, track)
    }
}

internal fun DrawScope.drawSweep(fraction: Float, phase: Float, track: Brush) {
    val end = size.width * fraction.coerceIn(0f, 1f)
    if (end <= 0f || size.height <= 0f) return
    val fill = Size(end, size.height)
    val corners = CornerRadius(fill.minDimension / 2f)
    val light = end * phase
    val span = maxOf(end * .22f, 12.dp.toPx())
    // Draw identical capsule geometry. A rectangular clip only constrains
    // the width and leaves a square white cap over the unfilled track.
    drawRoundRect(track, size = fill, cornerRadius = corners)
    val edge = Color.White.copy(alpha = 0f)
    val halo = Color.White.copy(alpha = .35f)
    val shine = Brush.horizontalGradient(
        listOf(edge, halo, Color.White, halo, edge),
        startX = light - span, endX = light + span,
    )
    drawRoundRect(shine, size = fill, cornerRadius = corners)
}
