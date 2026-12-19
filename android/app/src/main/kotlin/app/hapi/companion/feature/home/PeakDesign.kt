package app.hapi.companion.feature.home

import app.hapi.companion.ui.components.PeakLandscape
import app.hapi.companion.ui.components.titleSky
import app.hapi.companion.ui.theme.LocalDaylight
import app.hapi.companion.ui.theme.LocalNightAmount
import app.hapi.companion.ui.theme.readableOn
import app.hapi.companion.ui.theme.sky
import app.hapi.companion.ui.theme.TintTile
import app.hapi.companion.ui.theme.Wash
import androidx.compose.foundation.combinedClickable
import app.hapi.companion.ui.components.ActionGlyph
import app.hapi.companion.ui.components.ActionIcon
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.hapi.companion.R

@Composable
internal fun PeakHeader(status: String, online: Boolean, updateLabel: String?, update: () -> Unit) {
    val backdrop = LocalDaylight.current.sky().titleSky(LocalNightAmount.current)
    val dark = backdrop.luminance() < .179f
    val ink = (if (dark) Color.White else Color(0xFF23355A)).readableOn(backdrop)
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clip(RoundedCornerShape(23.dp))) {
        PeakLandscape(Modifier.matchParentSize(), reserveEnd = updateLabel != null)
        Row(Modifier.fillMaxWidth().padding(start=18.dp,end=12.dp,top=18.dp,bottom=18.dp),
            verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Peak Remote",color=ink,fontWeight=FontWeight.Bold, fontSize=19.sp)
                Row(Modifier.padding(top=4.dp),verticalAlignment=Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).background(if(online) Color(0xFF20BF91) else Color(0xFFF59054),CircleShape))
                    Text(status,Modifier.padding(start=7.dp),color=ink,style=MaterialTheme.typography.labelMedium)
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
internal fun FeedTabs(feed: PeakFeed, selected: FeedTab, select: (FeedTab)->Unit) {
    val colors=MaterialTheme.colorScheme
    Row(Modifier.padding(horizontal=16.dp,vertical=8.dp).fillMaxWidth()
        .background(colors.surfaceContainer,RoundedCornerShape(17.dp)).padding(4.dp).selectableGroup()) {
        FeedTab.entries.forEach { tab ->
            val chosen=tab==selected
            Row(Modifier.weight(if(tab==FeedTab.All) 1.18f else 1f).heightIn(min=44.dp)
                .clip(RoundedCornerShape(12.dp)).background(if(chosen) colors.surface else Color.Transparent)
                .selectable(chosen,role=Role.Tab,onClick={select(tab)}),
                horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically) {
                Text(tab.label,style=MaterialTheme.typography.labelLarge,
                    fontWeight=if(chosen) FontWeight.Bold else FontWeight.Normal,
                    color=if(chosen) colors.primary else colors.onSurfaceVariant)
                Text(feed.count(tab).toString(),Modifier.padding(start=5.dp),style=MaterialTheme.typography.labelMedium,
                    color=if(chosen) colors.primary else colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun MacRow(item: MacThread, online: Boolean, busy: Boolean, failed: Boolean,
                    restore: () -> Unit, remove: () -> Unit, open: () -> Unit, manage: () -> Unit = {},
                    restoring: Boolean = false, justRestored: Boolean = false, badge: TurnBadge? = null) {
    val colors = MaterialTheme.colorScheme
    val width = with(LocalDensity.current) { 78.dp.toPx() }
    var revealed by remember(item.id, item.sid) { mutableStateOf(false) }
    var drag by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    val slide by androidx.compose.animation.core.animateFloatAsState(
        if (revealed) -width else 0f, label = "delete")
    val x = if (dragging) drag else slide
    val canRemove = !busy && !failed
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).semantics {
        if (canRemove) customActions = listOf(CustomAccessibilityAction("删除") { remove(); true })
    }) {
        if (x < 0f) Box(Modifier.matchParentSize().background(colors.error), contentAlignment = Alignment.CenterEnd) {
            Box(Modifier.width(78.dp).fillMaxHeight().clickable(enabled = canRemove) {
                revealed = false
                remove()
            }, contentAlignment = Alignment.Center) { Text("删除", color = colors.onError) }
        }
        Row(Modifier.offset { IntOffset(x.roundToInt(), 0) }.fillMaxWidth().heightIn(min = 72.dp)
            .background(colors.surface)
            .draggable(rememberDraggableState { delta -> drag = (drag + delta).coerceIn(-width, 0f) },
                Orientation.Horizontal, enabled = canRemove,
                onDragStarted = { drag = slide; dragging = true },
                onDragStopped = { speed ->
                    revealed = if (kotlin.math.abs(speed) > 600f) speed < 0 else drag < -width * .4f
                    dragging = false
                })
            .combinedClickable(
                enabled = !busy,
                onLongClickLabel = "管理会话",
                onLongClick = { revealed = false; manage() },
                onClick = { if (revealed) revealed = false else if (item.sid.isBlank()) manage() else open() },
            ).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            val wash = when {
                item.section?.pinned == true -> Wash.Rose
                item.active -> Wash.Iris
                item.sid.isBlank() -> Wash.Sky
                else -> Wash.Mint
            }
            TintTile(wash) {
                if (item.section?.pinned == true) ActionIcon(ActionGlyph.Pin)
                else Icon(painterResource(R.drawable.ic_sym_chat_bubble), null, Modifier.size(20.dp))
            }
            val stacked = LocalDensity.current.fontScale > 1.2f ||
                androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 365
            val showBelow = stacked && item.active && !restoring && !justRestored
            Column(Modifier.weight(1f).padding(horizontal = 10.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(item.title, style = MaterialTheme.typography.titleSmall,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (showBelow && badge != null) TurnLabel(badge)
            }
            if (restoring || (justRestored && item.active)) {
                RestoreStatus(done = !restoring)
            } else if (!showBelow && item.active && badge != null) {
                TurnLabel(badge)
            } else if (!item.active) FilledTonalButton(onClick = restore, enabled = online && !busy && !revealed,
                contentPadding = PaddingValues(horizontal = 14.dp), shape = RoundedCornerShape(14.dp)) {
                Text("恢复")
            }
        }
    }
}
