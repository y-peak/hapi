package app.hapi.companion.feature.remote

import android.Manifest
import android.webkit.WebView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.hapi.companion.HapiApp
import app.hapi.companion.R
import app.hapi.companion.fcm.TaskSyncService
import app.hapi.companion.feature.chat.composer.*
import app.hapi.companion.feature.home.PeakHeader
import app.hapi.companion.feature.home.TurnLabel
import app.hapi.companion.feature.home.turnBadge
import app.hapi.companion.feature.sessions.SessionRowUi
import app.hapi.data.api.HapiApi

internal class RemoteDrafts {
    val recent = RecentShare()
    var target by mutableStateOf<Destination?>(null)
    var drafts by mutableStateOf(mapOf<String, String>())
}

@Composable
internal fun RemotePage(
    api: HapiApi,
    storage: RemoteDrafts = remember(api) { RemoteDrafts() },
    rows: List<SessionRowUi> = emptyList(),
    onOpenSession: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val link = remember(api, storage) { RemoteLink(api, scope, storage.recent) }
    val mic = remember(api) { DictationController(HapiDictationApi(api), MediaRecorderDictation(context), scope) }
    val voice by mic.state.collectAsState()
    val idle = voice is DictationState.Idle
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var fullscreen by remember { mutableStateOf(false) }
    var touch by remember { mutableStateOf(false) }
    var target by storage::target
    var controlMode by remember { mutableStateOf(false) }
    var drafts by storage::drafts
    val slot = if (controlMode) "desktop" else target?.sid ?: "choose"
    val draft = drafts[slot].orEmpty()
    var voiceSlot by remember { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it && voiceSlot == slot && idle && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) mic.toggle() else link.notice = "请允许麦克风权限后再试"
    }
    DisposableEffect(lifecycle, link) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) link.resume()
            if (event == Lifecycle.Event.ON_STOP) {
                voiceSlot = ""
                mic.cancel()
                link.pause()
                fullscreen = false
                touch = false
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            mic.cancel()
            link.pause()
        }
    }
    LaunchedEffect(link) { link.refreshTargets() }
    LaunchedEffect(link.control) { if (!link.control) touch = false }
    LaunchedEffect(link.connected) { if (!link.connected) fullscreen = false }
    LaunchedEffect(mic) {
        mic.events.collect { event ->
            when (event) {
                is DictationEvent.Transcribed -> {
                    drafts = drafts + (voiceSlot to listOf(drafts[voiceSlot].orEmpty(), event.text)
                        .filter { it.isNotBlank() }.joinToString(" "))
                    link.notice = "请核对文字后再确认"
                }
                DictationEvent.NoProvider -> link.notice = "当前 Hub 未配置语音识别，请使用文字输入"
                is DictationEvent.Error -> link.notice = "语音识别未完成，请重试或输入文字"
            }
        }
    }
    val page = rememberPreviewPeer(link)
    val pointer = remember(touch, link.offerKey, link.control) { PointerState() }
    val pad = pointer.takeIf { touch && link.control && it.trackpad }
    if (fullscreen && link.connected) {
        Dialog(onDismissRequest = { fullscreen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Column(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding().imePadding()) {
                Screen(link, touch, pad, page, Modifier.fillMaxWidth().weight(1f))
                if (touch && link.control) PointerTools(link, pointer)
                Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(link.notice.ifBlank { link.status }, Modifier.weight(1f).padding(start = 12.dp), maxLines = 1,
                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface)
                    if (link.control) TextButton(onClick = { touch = !touch }) { Text(if (touch) "关闭点按" else "开启点按") }
                    TextButton(onClick = { fullscreen = false }) { Text("退出全屏") }
                }
            }
        }
    }
    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!link.connected) {
            PeakHeader(link.status, link.joining, null) {}
            Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp), shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("连接 Mac 主屏幕", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    val hint = when (link.stopReason) {
                        "permission", "capture" -> "在 Mac「屏幕与系统音频录制」中允许 Peak Desktop，然后重开应用。"
                        "accessibility" -> "在 Mac 辅助功能中允许 Peak Desktop 操作电脑。"
                        "locked", "sleep" -> "解锁 Mac 后重新共享。"
                        "offline" -> "请确认 Mac 已联网并开启共享。"
                        else -> "在 Mac 的 Peak Desktop 点「开始共享」。"
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(hint, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Button(onClick = { focus.clearFocus(); if (link.joining) link.disconnect() else link.connect() }) {
                            Text(if (link.joining) "取消" else "连接")
                        }
                    }
                }
            }
        } else {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(link.status, style = MaterialTheme.typography.titleSmall)
                    link.endsAt?.let {
                        Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                TextButton(onClick = { fullscreen = true }, enabled = link.frame != null && idle) { Text("全屏") }
                TextButton(onClick = { link.disconnect(); mic.cancel() }) { Text("断开") }
            }
            Screen(link, touch, pad, if (fullscreen) null else page, Modifier.padding(horizontal = 12.dp).fillMaxWidth().aspectRatio(1.48f).clip(RoundedCornerShape(18.dp)))
            Row(Modifier.padding(horizontal = 16.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                var showStats by remember(link.offerKey) { mutableStateOf(false) }
                val transport = when {
                    !link.direct && link.route == "hub" -> "H.264 中转"
                    !link.direct -> "Hub 预览"
                    link.route == "turn" -> "H.264 中继"
                    link.route == "p2p" -> "H.264 直连"
                    else -> "H.264 视频"
                }
                val frame = link.frame
                Column(Modifier.weight(1f).clickable(enabled = frame != null,
                    onClickLabel = if (showStats) "收起画面详情" else "画面详情") { showStats = !showStats }
                    .heightIn(min = 48.dp).padding(vertical = 6.dp), verticalArrangement = Arrangement.Center) {
                    val color = MaterialTheme.colorScheme.onSurfaceVariant
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (pad == null) "$transport · 双指缩放" else "滑动画面移动光标",
                            style = MaterialTheme.typography.labelMedium, color = color)
                        if (frame != null) Icon(painterResource(R.drawable.ic_sym_info),
                            if (showStats) "收起画面详情" else "画面详情",
                            Modifier.padding(start = 5.dp).size(16.dp), tint = color)
                    }
                    if (showStats && frame != null) {
                        val stats = link.videoStats
                        val metrics = buildList {
                            add("${frame.width} × ${frame.height}")
                            stats.fps?.let { add("$it 帧/秒") }
                            stats.rttMs?.let { add("视频往返 $it ms") }
                            stats.decodeMs?.let { add("本地解码绘制 $it ms") }
                        }
                        Text(metrics.joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = color)
                    }
                }
                if (link.control) {
                    Text("远程点按", style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.width(8.dp))
                    Switch(touch, { touch = it })
                }
            }
            if (touch && link.control && !fullscreen) PointerTools(link, pointer)
        }
        MediaTools(link, idle)
        Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp), shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val editable = idle && !link.sending && !link.busy
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!controlMode, { controlMode = false; link.notice = "" }, { Text("发给 Codex") }, enabled = editable)
                    FilterChip(controlMode, { controlMode = true; link.notice = "" }, { Text("控制 Mac") }, enabled = editable)
                }
                if (controlMode) {
                    if (!link.control) Text("连接主屏幕并开启操作权限后可用",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (link.control && draft.isBlank()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Codex", "浏览器", "切换应用", "向上滚动", "向下滚动", "刷新", "保存", "按 Esc", "回车").forEach { label ->
                            AssistChip(onClick = { drafts = drafts + (slot to label) }, label = { Text(label) },
                                enabled = editable && link.control && draft.isBlank())
                        }
                    }
                } else {
                    val selected = rows.firstOrNull { it.id == target?.sid }
                    var outcome by remember(selected?.id, selected?.summary?.contentRevision) { mutableStateOf<String?>(null) }
                    LaunchedEffect(selected?.id, selected?.summary?.contentRevision, selected?.summary?.thinking) {
                        if (selected != null && selected.summary.active && !selected.summary.thinking) {
                            try { outcome = link.taskStatus(selected.id) }
                            catch (e: kotlinx.coroutines.CancellationException) { throw e }
                            catch (_: Exception) { outcome = null }
                        }
                    }
                    if (selected != null) {
                        val candidates = selected.summary.pendingRequests.map { it.id }
                            .filter { app.hapi.companion.feature.sessions.isAsyncQuestion(it) }
                        var confirmed by remember(selected.id, candidates, selected.summary.thinking) {
                            mutableStateOf(emptySet<String>())
                        }
                        LaunchedEffect(selected.id, candidates, selected.summary.thinking) {
                            if (candidates.isNotEmpty() && selected.summary.thinking) {
                                confirmed = link.confirmedQuestions(selected.id)
                            }
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            selected.turnBadge(outcome, confirmed)?.let { TurnLabel(it) }
                            Spacer(Modifier.weight(1f))
                            if (onOpenSession != null) {
                                TextButton({ onOpenSession(selected.id) }, enabled = editable && !link.speaking) {
                                    Text("查看会话")
                                    Icon(painterResource(R.drawable.ic_sym_chevron_right), null, Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                    var menu by remember { mutableStateOf(false) }
                    LaunchedEffect(menu) { if (menu) link.refreshTargets() }
                    Box {
                        OutlinedButton(onClick = { menu = true }, enabled = editable, modifier = Modifier.fillMaxWidth()) {
                            Text(target?.title ?: "选择已连接的会话", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Icon(painterResource(R.drawable.ic_sym_expand_more), "选择会话", Modifier.size(20.dp))
                        }
                        DropdownMenu(menu, onDismissRequest = { menu = false }) {
                            if (link.targets.isEmpty()) DropdownMenuItem(text = { Text("请先在会话页恢复连接") }, onClick = { menu = false })
                            link.targets.forEach { row ->
                                DropdownMenuItem(text = { Text(row.title, maxLines = 2) },
                                    onClick = { target = row; menu = false; link.notice = "" })
                            }
                        }
                    }
                }
                val ready = if (controlMode) link.control else target != null
                val step = if (controlMode) nextAction(draft) else null
                val parsed = step?.first
                if (idle) {
                    OutlinedTextField(draft, { drafts = drafts + (slot to it) }, Modifier.fillMaxWidth(),
                        enabled = editable && (ready || draft.isNotEmpty()), minLines = 2, maxLines = 5,
                        placeholder = { Text(if (controlMode) "说出操作指令" else "描述要开发的功能…") }, shape = RoundedCornerShape(16.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = {
                            focus.clearFocus()
                            voiceSlot = slot
                            permission.launch(Manifest.permission.RECORD_AUDIO)
                        }, enabled = ready && editable && !link.speaking) {
                            Icon(painterResource(R.drawable.ic_sym_mic), "语音输入")
                        }
                        if (draft.isNotEmpty()) TextButton(onClick = { drafts = drafts - slot }, enabled = editable) { Text("清空") }
                        Spacer(Modifier.weight(1f))
                        Button(enabled = editable && ready && draft.isNotBlank() && (!controlMode || parsed != null),
                            onClick = {
                                focus.clearFocus()
                                if (parsed != null) link.command(parsed, onSuccess = {
                                    if (drafts[slot] == draft) {
                                        val next = step.second
                                        drafts = if (next.isBlank()) drafts - slot else drafts + (slot to next)
                                    }
                                })
                                else if (!controlMode) target?.let { destination ->
                                    link.send(destination, draft) {
                                        drafts = drafts - slot
                                        val graph = (context.applicationContext as? HapiApp)?.appGraph
                                        graph?.activeHubGraph?.value?.takeIf { it.session.api === api }?.let {
                                            TaskSyncService.watch(context, it, setOf(destination.sid))
                                        }
                                    }
                                }
                            }) {
                            Text(if (controlMode) parsed?.let { "确认 · " + it.label } ?: "确认操作"
                                else if (link.sending) "提交中…" else "确认发送")
                        }
                    }
                } else VoicePanel(voice, mic::recordingLevel, mic::cancel, mic::confirm)
                val hint = if (controlMode && draft.isNotBlank() && parsed == null) "没有识别到支持的操作，请修改指令。开发需求请发给 Codex。" else link.notice
                if (hint.isNotBlank()) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun Screen(link: RemoteLink, touch: Boolean, pad: PointerState?, page: WebView?, modifier: Modifier) {
    val snapshot = link.frame
    val ratio = snapshot?.let { it.width.toFloat() / it.height } ?: 1f
    var zoom by remember(ratio, link.window, pad) { mutableFloatStateOf(1f) }
    var offset by remember(ratio, link.window, pad) { mutableStateOf(Offset.Zero) }
    val current by rememberUpdatedState(snapshot)
    Box(modifier.clipToBounds().background(Color(0xff10141f)), contentAlignment = Alignment.Center) {
        val transformed = Modifier.fillMaxSize().graphicsLayer {
            scaleX = zoom
            scaleY = zoom
            translationX = offset.x
            translationY = offset.y
        }
        snapshot?.image?.let { Image(it, null, transformed) }
        if (page != null) VideoSurface(page, transformed.graphicsLayer { alpha = if (snapshot != null && snapshot.image == null) 1f else .01f })
        if (snapshot != null && pad != null) PointerMarker(pad, ratio)
        if (snapshot == null) CircularProgressIndicator(Modifier.size(28.dp))
        else Box(Modifier.matchParentSize().semantics {
            contentDescription = if (link.window.isEmpty()) "Mac 主屏幕" else "Mac 窗口"
        }.pointerInput(ratio, pad) {
            if (pad != null) detectDragGestures { change, delta ->
                change.consume()
                val width = minOf(size.width.toFloat(), size.height * ratio)
                pad.move(delta, width, width / ratio)
            } else detectTransformGestures { _, pan, scale, _ ->
                zoom = (zoom * scale).coerceIn(1f, 5f)
                val w = minOf(size.width.toFloat(), size.height * ratio) * zoom
                val dx = ((w - size.width) / 2).coerceAtLeast(0f)
                val dy = ((w / ratio - size.height) / 2).coerceAtLeast(0f)
                offset = Offset((offset.x + pan.x).coerceIn(-dx, dx), (offset.y + pan.y).coerceIn(-dy, dy))
            }
        }.pointerInput(touch, ratio, pad) {
            fun sendPoint(p: Offset, kind: String, label: String) {
                if (!touch) return
                val point = pad?.let { it.cursor.x to it.cursor.y }
                    ?: screenPoint(p.x, p.y, size.width.toFloat(), size.height.toFloat(), ratio, zoom, offset.x, offset.y)
                    ?: return
                link.command(Control(kind, label, point = point), current)
            }
            detectTapGestures(onLongPress = { sendPoint(it, "rightClick", "右键") },
                onTap = { sendPoint(it, "click", "点按") })
        })
    }
}
