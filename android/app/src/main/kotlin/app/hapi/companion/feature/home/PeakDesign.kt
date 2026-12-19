package app.hapi.companion.feature.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.hapi.companion.R

@Composable
private fun accent() = if (MaterialTheme.colorScheme.surface.luminance() < .45f)
    Color(0xFF79DFCD) else Color(0xFF00695F)

@Composable
internal fun PeakHeader(status: String, online: Boolean, update: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(horizontal=16.dp, vertical=4.dp).clip(RoundedCornerShape(20.dp))
        .background(Brush.horizontalGradient(listOf(Color(0xFF102C3B),Color(0xFF135358))))) {
        Canvas(Modifier.matchParentSize()) {
            val w=size.width
            val h=size.height
            fun ridge(color: Color, vararg points: Pair<Float,Float>) {
                val path=Path().apply {
                    moveTo(0f,h)
                    points.forEach { (x,y) -> lineTo(x*w,y*h) }
                    lineTo(w,h)
                    close()
                }
                drawPath(path,color)
            }
            drawCircle(Color(0xFFFFDCA1),9.dp.toPx(),Offset(.60f*w,.36f*h))
            ridge(Color(0xFF34777A),.28f to 1f,.48f to .38f,.53f to .48f,.64f to .27f,.81f to .76f,1f to .38f)
            ridge(Color(0xFF1C5A60),.30f to 1f,.48f to .63f,.57f to .75f,.68f to .47f,.88f to .94f,1f to .63f)
            ridge(Color(0xFF103D47),.39f to 1f,.63f to .79f,.70f to .88f,.82f to .64f,1f to .94f)
        }
        Row(Modifier.fillMaxWidth().padding(start=18.dp,end=12.dp,top=12.dp,bottom=12.dp),
            verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Peak Remote",color=Color.White,fontWeight=FontWeight.SemiBold, fontSize=18.sp)
                Row(Modifier.padding(top=4.dp),verticalAlignment=Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).background(if(online) Color(0xFF76EDC3) else Color(0xFFFFD49A),CircleShape))
                    Text(status,Modifier.padding(start=7.dp),color=Color(0xFFDEF6F2),style=MaterialTheme.typography.labelMedium)
                }
            }
            TextButton(onClick=update,colors=ButtonDefaults.textButtonColors(containerColor=Color(0xCC10323C),contentColor=Color.White)) {
                Icon(painterResource(R.drawable.ic_sym_refresh),null,Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text("检查更新",style=MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
internal fun FeedTabs(feed: PeakFeed, selected: FeedTab, select: (FeedTab)->Unit) {
    val colors=MaterialTheme.colorScheme
    Row(Modifier.padding(horizontal=16.dp,vertical=8.dp).fillMaxWidth()
        .background(colors.surfaceContainerLow,RoundedCornerShape(16.dp)).padding(4.dp).selectableGroup()) {
        FeedTab.entries.forEach { tab ->
            val chosen=tab==selected
            Row(Modifier.weight(if(tab==FeedTab.All) 1.18f else 1f).heightIn(min=44.dp)
                .clip(RoundedCornerShape(12.dp)).background(if(chosen) colors.surface else Color.Transparent)
                .selectable(chosen,role=Role.Tab,onClick={select(tab)}),
                horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically) {
                Text(tab.label,style=MaterialTheme.typography.labelLarge,
                    fontWeight=if(chosen) FontWeight.Bold else FontWeight.Normal,
                    color=if(chosen) accent() else colors.onSurfaceVariant)
                Text(feed.count(tab).toString(),Modifier.padding(start=5.dp),style=MaterialTheme.typography.labelMedium,
                    color=if(chosen) accent() else colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun MacRow(item: MacThread, native: Boolean, online: Boolean, busy: Boolean, failed: Boolean,
                    restore: ()->Unit, release: ()->Unit, remove: ()->Unit, open: ()->Unit) {
    val colors=MaterialTheme.colorScheme
    val local=item.sid.isBlank()
    Column(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=if(native) 0.dp else 6.dp)) {
        if(!native) Row(Modifier.padding(top=16.dp),verticalAlignment=Alignment.CenterVertically) {
            Box(Modifier.size(38.dp).background(accent().copy(alpha=.10f),RoundedCornerShape(12.dp)),contentAlignment=Alignment.Center) {
                Icon(painterResource(R.drawable.ic_sym_chat_bubble),null,Modifier.size(21.dp),tint=accent())
            }
            Text(item.title,Modifier.padding(start=12.dp),style=MaterialTheme.typography.titleMedium,
                maxLines=3,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.SemiBold)
        }
        Row(Modifier.fillMaxWidth().padding(vertical=4.dp),verticalAlignment=Alignment.CenterVertically) {
            Text(when { local -> "仅本地"; item.active -> "已同步"; else -> "已断开" },
                Modifier.weight(1f),style=MaterialTheme.typography.labelMedium,
                color=if(item.active) accent() else colors.onSurfaceVariant)
            if(!local) {
                if (item.active) TextButton(enabled=online && !busy,onClick=release) { Text("释放") }
                TextButton(enabled=!busy && !failed,onClick=remove) { Text("移除同步",color=colors.onSurfaceVariant) }
                if(!native) TextButton(enabled=!busy,onClick=open) { Text("查看") }
            }
            if(!item.active) Button(enabled=online && !busy,onClick=restore,
                colors=ButtonDefaults.buttonColors(containerColor=Color(0xFF086C64),contentColor=Color.White),
                shape=RoundedCornerShape(12.dp)) { Text("恢复") }
        }
        if(local) Text(if(online) "点「恢复」后，才会同步对话内容。" else "Mac 上线后即可恢复。",
            Modifier.padding(bottom=10.dp),style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
    }
}
