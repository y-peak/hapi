package app.hapi.companion.feature.home

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import app.hapi.companion.R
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

private val updateBackground = Brush.linearGradient(listOf(Color(0xFF272B54), Color(0xFF42477C), Color(0xFF414D80)))

@Composable
internal fun RowScope.UpdateDock() {
    val center = LocalUpdateCenter.current ?: return
    DisposableEffect(center) {
        center.dockVisible = true
        onDispose { center.dockVisible = false }
    }
    if (!center.showProgress) return
    val transfer by peakUpdates.state.collectAsState()
    val active = transfer
    if (active !is Transfer.Downloading && active !is Transfer.Ready) return
    UpdateStrip((active as? Transfer.Downloading)?.percent ?: 100, active is Transfer.Ready,
        Modifier.weight(1f)) { center.showProgress = false }
}

@Composable
internal fun UpdateStrip(percent: Int, ready: Boolean, modifier: Modifier = Modifier, minimize: () -> Unit) {
    val verifying = percent >= 100 && !ready
    Row(modifier.heightIn(min = 54.dp).clip(RoundedCornerShape(18.dp))
        .background(updateBackground).clickable(enabled = !ready, onClickLabel = "收起进度", onClick = minimize)
        .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(34.dp).background(if (ready) mint else mint.copy(alpha = .10f), CircleShape),
            contentAlignment = Alignment.Center) {
            UpdateIcon(verifying, ready)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val title = when {
                    ready -> "校验通过"
                    verifying -> "正在校验"
                    else -> "正在下载"
                }
                Text(title, Modifier.weight(1f), color = Color.White, style = MaterialTheme.typography.labelLarge)
                if (!ready && !verifying) Text("${percent.coerceAtLeast(0)}%", color = mint,
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"))
            }
            if (!ready) SweepProgress(percent.coerceIn(0, 100) / 100f, verifying, height = 6.dp)
        }
    }
}

@Composable
private fun UpdateIcon(verifying: Boolean, ready: Boolean) {
    when {
        ready -> Icon(painterResource(R.drawable.ic_sym_check), null, Modifier.size(24.dp), tint = Color(0xFF212F53))
        verifying -> {
            val scan by rememberInfiniteTransition(label = "verification").animateFloat(
                0f, 1f, infiniteRepeatable(tween(850), RepeatMode.Reverse), label = "shield scanner")
            Icon(painterResource(R.drawable.ic_peak_shield), null, Modifier.size(22.dp).drawWithContent {
                drawContent()
                val y = size.height * (.29f + .39f * scan)
                val inset = size.width * (.28f + .08f * scan)
                drawLine(mint, Offset(inset, y), Offset(size.width - inset, y), 1.6.dp.toPx(), StrokeCap.Round)
            }, tint = mint)
        }
        else -> Icon(painterResource(R.drawable.ic_peak_download), null, Modifier.size(24.dp), tint = mint)
    }
}

@Composable
internal fun UpdateProgress(percent: Int, onMinimize: () -> Unit = {}) {
    val verifying = percent >= 100
    Dialog(onDismissRequest = onMinimize, properties = DialogProperties(
        dismissOnBackPress = true, dismissOnClickOutside = true,
    )) {
        Column(
            Modifier.widthIn(max = 344.dp).fillMaxWidth()
                .clip(RoundedCornerShape(26.dp))
                .background(updateBackground)
                .padding(horizontal = 22.dp, vertical = 21.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(36.dp).background(mint.copy(alpha = .10f), CircleShape),
                    contentAlignment = Alignment.Center) {
                    UpdateIcon(verifying, ready = false)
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
private fun SweepProgress(fraction: Float, verifying: Boolean, height: Dp = 12.dp) {
    val transition = rememberInfiniteTransition(label = "download")
    val phase by transition.animateFloat(
        0f, 1f, infiniteRepeatable(tween(1350, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "reflected light",
    )
    val track = Brush.horizontalGradient(listOf(Color(0xFFFFAED9), Color(0xFFBCA6FF), Color(0xFF7DCBFF), mint))
    val semantics = if (verifying) Modifier.progressSemantics() else Modifier.progressSemantics(fraction)
    Canvas(Modifier.fillMaxWidth().height(height).clip(CircleShape).then(semantics)) {
        drawRect(Color.White.copy(alpha = .14f))
        if (verifying) {
            val segment = Size(size.width * .4f, size.height)
            translate(left = size.width * .6f * phase) {
                drawRoundRect(track, size = segment, cornerRadius = CornerRadius(segment.minDimension / 2f))
            }
        } else {
            drawSweep(fraction, phase, track)
        }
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
