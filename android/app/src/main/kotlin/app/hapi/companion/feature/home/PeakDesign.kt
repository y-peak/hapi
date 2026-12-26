package app.hapi.companion.feature.home

import app.hapi.companion.ui.components.AgentFlavorIcon
import app.hapi.companion.ui.components.PeakLandscape
import app.hapi.companion.ui.components.titleSky
import app.hapi.companion.ui.theme.LocalDaylight
import app.hapi.companion.ui.theme.LocalNightAmount
import app.hapi.companion.ui.theme.readableOn
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun PeakHeader(status: String, online: Boolean, updateLabel: String?, monitorEnabled: Boolean = false, update: () -> Unit) {
    val monitor = app.hapi.companion.feature.monitor.LocalMonitor.current.takeIf { monitorEnabled }
    val backdrop = LocalDaylight.current.sky.titleSky(LocalNightAmount.current)
    val dark = backdrop.luminance() < .179f
    val ink = (if (dark) Color.White else Color(0xFF23355A)).readableOn(backdrop)
    Box(Modifier.fillMaxWidth().padding(horizontal = PeakListTokens.pageInset, vertical = 4.dp).clip(RoundedCornerShape(PeakListTokens.heroRadius))
        .then(if (monitor != null) Modifier.clickable(onClickLabel = "查看运行监控") { monitor.open() } else Modifier)) {
        PeakLandscape(Modifier.matchParentSize(), reserveEnd = updateLabel != null)
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Peak Remote", color = ink, fontWeight = FontWeight.Bold,
                    fontSize = 18.sp, lineHeight = 22.sp, letterSpacing = 0.sp)
                Row(Modifier.padding(top=2.dp),verticalAlignment=Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).background(if(online) Color(0xFF20BF91) else Color(0xFFF59054),CircleShape))
                    Text(status,Modifier.padding(start=7.dp),color=ink,style=MaterialTheme.typography.labelMedium)
                }
            }
            if (monitor != null && updateLabel == null) {
                Box(Modifier.size(34.dp).background(if (dark) Color(0xA6293256) else Color(0xCEFFFFFF), CircleShape),
                    contentAlignment = Alignment.Center) {
                    Icon(painterResource(app.hapi.companion.R.drawable.ic_peak_monitor), "运行监控", Modifier.size(21.dp), tint = ink)
                }
            }
            if (updateLabel != null) TextButton(onClick=update,colors=ButtonDefaults.textButtonColors(containerColor=if (dark) Color(0xCC252841) else Color(0xE6FFFFFF),contentColor=ink)) {
                Box(Modifier.size(7.dp).background(if (dark) Color(0xFF8FFAE1) else Color(0xFF6655DD), CircleShape))
                Spacer(Modifier.width(5.dp))
                Text(updateLabel,style=MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
internal fun FeedTabs(feed: PeakFeed, selected: FeedTab, select: (FeedTab) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val labelStyle = MaterialTheme.typography.labelLarge.copy(letterSpacing = 0.sp)
    val countStyle = MaterialTheme.typography.labelMedium.copy(letterSpacing = 0.sp)
    BoxWithConstraints(
        Modifier.padding(horizontal = PeakListTokens.pageInset, vertical = 6.dp).fillMaxWidth()
            .background(colors.surfaceContainer, RoundedCornerShape(15.dp)),
    ) {
        // Keep digits together and give all three tabs the same layout at high font scales.
        val unitWidth = maxWidth / 3.18f
        val density = LocalDensity.current
        val labelWidth = with(density) { labelStyle.fontSize.toDp() }
        val digits = feed.count(FeedTab.All).toString().length
        val countWidth = with(density) { countStyle.fontSize.toDp() } * (.64f * digits)
        val stacked = unitWidth * 1.18f < labelWidth * 4 + countWidth + 16.dp ||
            unitWidth < labelWidth * 3 + countWidth + 16.dp
        Row(Modifier.fillMaxWidth().selectableGroup()) {
            FeedTab.entries.forEach { tab ->
                val chosen = tab == selected
                val ink = if (chosen) colors.primary else colors.onSurfaceVariant
                val all = tab == FeedTab.All
                val label = if (all && unitWidth * 1.18f < labelWidth * 4 + 8.dp) "全部" else tab.label
                Box(
                    Modifier.weight(if (all) 1.18f else 1f)
                        .selectable(chosen, role = Role.Tab, onClick = { select(tab) })
                        .padding(3.dp).heightIn(min = 42.dp)
                        .background(if (chosen) colors.surface else Color.Transparent, RoundedCornerShape(PeakListTokens.actionRadius)),
                    contentAlignment = Alignment.Center,
                ) {
                    val cell = if (stacked) Modifier.fillMaxWidth() else Modifier
                    val title: @Composable () -> Unit = {
                        Text(label, cell, style = labelStyle, maxLines = 1, color = ink, textAlign = TextAlign.Center,
                            fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal)
                    }
                    val count: @Composable () -> Unit = {
                        Text(feed.count(tab).toString(), cell, style = countStyle, maxLines = 1,
                            color = ink, textAlign = TextAlign.Center)
                    }
                    if (stacked) {
                        Column(Modifier.padding(vertical = 3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            title()
                            count()
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                            title()
                            count()
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun MacRow(item: MacThread, online: Boolean, busy: Boolean, failed: Boolean,
                    restore: () -> Unit, remove: () -> Unit, open: () -> Unit, manage: () -> Unit = {},
                    restoring: Boolean = false, justRestored: Boolean = false, badge: TurnBadge? = null,
                    revealedThread: MutableState<String?> = remember { mutableStateOf(null) }) {
    val colors = MaterialTheme.colorScheme
    val width = with(LocalDensity.current) { 78.dp.toPx() }
    val revealed = revealedThread.value == item.id
    var drag by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    val slide by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (dragging) drag else if (revealed) -width else 0f,
        animationSpec = if (dragging) androidx.compose.animation.core.snap() else androidx.compose.animation.core.tween(180),
        label = "delete",
    )
    val x = if (dragging) drag else slide
    val canRemove = !busy && !failed
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(PeakListTokens.rowRadius)).semantics {
        if (canRemove) customActions = listOf(CustomAccessibilityAction("删除") { remove(); true })
    }) {
        if (x < 0f) Box(Modifier.matchParentSize().background(colors.error), contentAlignment = Alignment.CenterEnd) {
            Box(Modifier.width(78.dp).fillMaxHeight().clickable(enabled = canRemove) {
                revealedThread.value = null
                remove()
            }, contentAlignment = Alignment.Center) { Text("删除", color = colors.onError) }
        }
        Row(Modifier.offset { IntOffset(x.roundToInt(), 0) }.fillMaxWidth().heightIn(min = PeakListTokens.rowMin)
            .background(colors.surface)
            .draggable(rememberDraggableState { delta -> drag = (drag + delta).coerceIn(-width, 0f) },
                Orientation.Horizontal, enabled = canRemove,
                onDragStarted = {
                    drag = slide
                    dragging = true
                    if (!revealed) revealedThread.value = null
                },
                onDragStopped = { speed ->
                    val show = if (kotlin.math.abs(speed) > 600f) speed < 0 else drag < -width * .4f
                    revealedThread.value = item.id.takeIf { show && canRemove }
                    dragging = false
                })
            .combinedClickable(
                enabled = !busy,
                onLongClickLabel = "管理会话",
                onLongClick = { revealedThread.value = null; manage() },
                onClick = {
                    when {
                        revealedThread.value != null -> revealedThread.value = null
                        item.frozen && online -> restore()
                        item.sid.isBlank() -> manage()
                        else -> open()
                    }
                },
            ).padding(horizontal = 14.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            AgentFlavorIcon("codex", Modifier.size(PeakListTokens.icon))
            val stacked = LocalDensity.current.fontScale > 1.2f ||
                androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 340
            val showBelow = stacked && item.active && !restoring && !justRestored
            Column(Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 3.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    item.title,
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontSize = PeakListTokens.titleSize, lineHeight = PeakListTokens.titleLeading, letterSpacing = 0.sp, lineBreak = LineBreak.Heading,
                    ),
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                if (showBelow && badge != null) TurnLabel(badge)
            }
            if (restoring || (justRestored && item.active)) {
                RestoreStatus(done = !restoring)
            } else if (!showBelow && item.active && badge != null) {
                TurnLabel(badge)
            } else if (!item.active) FilledTonalButton(onClick = restore, enabled = online && !busy && !revealed,
                contentPadding = PaddingValues(horizontal = 12.dp), shape = RoundedCornerShape(PeakListTokens.actionRadius)) {
                Text(if (item.frozen) "重新连接" else "恢复", fontSize = 13.sp, maxLines = 1)
            }
        }
    }
}
