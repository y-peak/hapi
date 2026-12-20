package app.hapi.companion.feature.home

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import app.hapi.companion.R
import app.hapi.companion.feature.sessions.needsApproval
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.hapi.companion.feature.sessions.SessionRowUi
import app.hapi.companion.feature.sessions.hasUnlistedRequest
import app.hapi.companion.feature.sessions.openRequests
import app.hapi.companion.ui.theme.Wash
import kotlin.math.sin

internal enum class TurnBadge(val label: String, val wash: Wash?) {
    Running("进行中", Wash.Sky),
    New("已完成", Wash.Mint),
    Approval("待授权", Wash.Amber),
    Waiting("待回复", Wash.Iris),
    Failed("未完成", Wash.Rose),
    Stopped("已停止", null),
}

/** Use the same revision and read receipt as the transcript, never the
 * last time a title was tapped. A connected runner isn't necessarily busy. */
internal fun SessionRowUi.turnBadge(outcome: String? = null, confirmed: Set<String> = emptySet()): TurnBadge? {
    val open = summary.openRequests(confirmed)
    val error = summary.metadata?.lastModelError
    return when {
        !summary.active -> null
        summary.needsApproval -> TurnBadge.Approval
        open.any { it.id in confirmed } -> TurnBadge.Waiting
        summary.thinking || runningJob != null -> TurnBadge.Running
        outcome == "interrupted" -> TurnBadge.Stopped
        outcome == "failed" || (error != null && !error.recovered && error.acknowledgedAt == null) -> TurnBadge.Failed
        open.isNotEmpty() || summary.hasUnlistedRequest -> TurnBadge.Waiting
        !summary.hasConversationContent && (summary.contentRevision ?: 0) == 0L -> null
        unread -> TurnBadge.New
        else -> null
    }
}

@Composable
internal fun TurnLabel(badge: TurnBadge) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < .45f
    val ink = badge.wash?.let { if (dark) it.glow else it.ink } ?: colors.onSurfaceVariant
    val fill = badge.wash?.let { if (dark) it.night else it.mist } ?: colors.surfaceContainerLow
    val phase = if (badge == TurnBadge.Running) {
        rememberInfiniteTransition(label = "turn").animateFloat(0f, 6.283185f,
            infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "wave")
    } else null
    Row(Modifier.semantics(mergeDescendants = true) {}
        .background(fill, RoundedCornerShape(50)).padding(horizontal = 9.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (badge == TurnBadge.Approval) {
            val glow = rememberInfiniteTransition(label = "approval").animateFloat(
                .68f, 1f, infiniteRepeatable(tween(1100), RepeatMode.Reverse), label = "shield",
            )
            Icon(painterResource(R.drawable.ic_peak_shield), null,
                Modifier.size(16.dp).graphicsLayer { alpha = glow.value }, tint = ink)
        } else Canvas(Modifier.size(14.dp)) {
            val u = size.width / 14f
            when (badge) {
                TurnBadge.Running -> repeat(3) { i ->
                    val h = 3.7f + 1.9f * sin(phase!!.value - i * 1.4f)
                    val x = (3f + i * 4f) * u
                    drawLine(ink, Offset(x, (7f-h)*u), Offset(x, (7f+h)*u), 2.2f*u, StrokeCap.Round)
                }
                TurnBadge.New -> {
                    drawCircle(ink.copy(alpha = .14f), 6.5f*u)
                    drawCircle(ink, 3.5f*u)
                }
                else -> drawCircle(ink, 3f*u)
            }
        }
        Text(badge.label, style = MaterialTheme.typography.labelMedium,
            color = ink, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}
