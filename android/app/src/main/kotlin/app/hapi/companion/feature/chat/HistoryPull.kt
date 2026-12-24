package app.hapi.companion.feature.chat

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.hapi.companion.R
import app.hapi.data.store.ChatHistoryPagingState.Phase
import kotlin.math.abs

/**
 * Only a NEW touch starting at the boundary can pull history. Let LazyColumn
 * handle the entire gesture that reached the boundary, including any fling.
 * Translate content below the pointer observer so the drag never moves its
 * own coordinate system or adds a synthetic row to the reading anchor.
 */
@Composable
internal fun HistoryPull(
    list: LazyListState,
    phase: Phase,
    enabled: Boolean,
    onLoad: () -> Unit,
    content: @Composable (Modifier) -> Unit,
) {
    val atTop by remember(list) { derivedStateOf { !list.canScrollBackward } }
    val busy = phase == Phase.Loading || phase == Phase.Retrying || phase is Phase.AwaitingLayout
    val canPull = enabled && !busy && phase != Phase.Exhausted
    val retry = canPull && atTop && phase == Phase.Failed
    val loading = busy && atTop
    var fraction by remember(list) { mutableFloatStateOf(0f) }
    val currentLoad by rememberUpdatedState(onLoad)
    val offset by animateFloatAsState(
        targetValue = if (loading || retry) 1f else fraction,
        animationSpec = if (fraction > 0f) snap() else tween(160),
        label = "history pull",
    )
    val height = 48.dp
    val action = stringResource(R.string.chat_history_load)
    val loadingLabel = stringResource(R.string.chat_loading_older)
    Box(
        Modifier.fillMaxSize().clipToBounds().pointerInput(list, canPull) {
            if (!canPull) return@pointerInput
            val threshold = 64.dp.toPx()
            val slop = viewConfiguration.touchSlop
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (list.canScrollBackward || list.isScrollInProgress) return@awaitEachGesture
                var pulling = false
                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.singleOrNull() ?: break
                        if (change.id != down.id || change.isConsumed || list.canScrollBackward) break
                        val delta = change.position - down.position
                        if (!change.pressed) {
                            if (pulling && change.changedToUp() && delta.y >= threshold) {
                                change.consume()
                                currentLoad()
                            }
                            break
                        }
                        if (!pulling) {
                            if (delta.getDistance() < slop) continue
                            if (delta.y <= abs(delta.x) || change.uptimeMillis - down.uptimeMillis >=
                                viewConfiguration.longPressTimeoutMillis) break
                            pulling = true
                        }
                        change.consume()
                        fraction = (delta.y / threshold).coerceIn(0f, 1f)
                    }
                } finally {
                    fraction = 0f
                }
            }
        },
    ) {
        val accessibility = if (canPull && atTop) Modifier.semantics {
            customActions = listOf(CustomAccessibilityAction(action) { currentLoad(); true })
        } else Modifier
        content(accessibility.graphicsLayer { translationY = height.toPx() * offset })
        if (loading || retry || fraction > 0f) {
            Box(
                Modifier.fillMaxWidth().height(height).graphicsLayer { translationY = size.height * (offset - 1f) },
                contentAlignment = Alignment.Center,
            ) {
                when {
                    loading -> CircularProgressIndicator(
                        Modifier.size(21.dp).testTag("chat-history-loading").semantics { contentDescription = loadingLabel },
                        strokeWidth = 2.4.dp,
                    )
                    retry -> TextButton(onClick = onLoad) { Text(stringResource(R.string.chat_history_retry)) }
                    else -> CircularProgressIndicator(
                        progress = { fraction }, modifier = Modifier.size(21.dp).testTag("chat-history-pull"),
                        strokeWidth = 2.4.dp,
                    )
                }
            }
        }
    }
}
