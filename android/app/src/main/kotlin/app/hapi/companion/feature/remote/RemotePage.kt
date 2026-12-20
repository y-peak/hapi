package app.hapi.companion.feature.remote

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.hapi.companion.R
import app.hapi.companion.feature.chat.composer.*
import app.hapi.companion.feature.home.PeakHeader
import app.hapi.data.api.HapiApi

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

// Kept in memory for this Hub while changing tabs. Frames, microphone and pairing secrets never leave the page.
internal class RemoteDrafts {
    var target by mutableStateOf<Destination?>(null)
    var drafts by mutableStateOf(mapOf<String, String>())
}

@Composable
internal fun RemotePage(api: HapiApi, storage: RemoteDrafts = remember(api) { RemoteDrafts() }) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val link = remember(api) { RemoteLink(api, scope) }
    val mic = remember(api) { DictationController(HapiDictationApi(api), MediaRecorderDictation(context), scope) }
    val voice by mic.state.collectAsState()
    val idle = voice is DictationState.Idle
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var pin by remember { mutableStateOf("") }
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
        val window = context.activity()?.window
        val secure = WindowManager.LayoutParams.FLAG_SECURE
        val restore = window != null && window.attributes.flags and secure == 0
        window?.addFlags(secure)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                voiceSlot = ""
                mic.cancel()
                link.disconnect()
                pin = ""
                fullscreen = false
                touch = false
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            mic.cancel()
            link.disconnect()
            if (restore) window?.clearFlags(secure)
        }
    }
    LaunchedEffect(link) { link.refreshTargets() }
    LaunchedEffect(link.control) { if (!link.control) touch = false }
    LaunchedEffect(link.connected) { if (link.connected) pin = "" else fullscreen = false }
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
    if (fullscreen && link.connected) {
        Dialog(onDismissRequest = { fullscreen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false, securePolicy = SecureFlagPolicy.SecureOn)) {
            Column(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
                Screen(link, touch, Modifier.fillMaxWidth().weight(1f))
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
                    Text("在 Mac 打开 Peak Desktop，点击「开始共享」。如需点按和语音控制电脑，先勾选「允许手机操作电脑」。",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(pin, { pin = it.filter { c -> c in '0'..'9' }.take(8) },
                            Modifier.weight(1f), label = { Text("8 位连接码") }, singleLine = true, enabled = !link.joining,
                            visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                            shape = RoundedCornerShape(16.dp))
                        Button(onClick = { focus.clearFocus(); link.connect(pin) }, enabled = pin.length == 8 && !link.joining) {
                            Text(if (link.joining) "连接中" else "连接")
                        }
                    }
                }
            }
        } else {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(link.status, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                TextButton(onClick = { fullscreen = true }, enabled = link.frame != null && idle) { Text("全屏") }
                TextButton(onClick = { link.disconnect(); mic.cancel(); pin = "" }) { Text("断开") }
            }
            Screen(link, touch, Modifier.padding(horizontal = 12.dp).fillMaxWidth().aspectRatio(1.48f).clip(RoundedCornerShape(18.dp)))
            Row(Modifier.padding(horizontal = 16.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("双指缩放 · 拖动查看", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (link.control) {
                    Text("远程点按", style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.width(8.dp))
                    Switch(touch, { touch = it })
                }
            }
        }
        Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp), shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val editable = idle && !link.sending && !link.busy
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!controlMode, { controlMode = false; link.notice = "" }, { Text("发给 Codex") }, enabled = editable)
                    FilterChip(controlMode, { controlMode = true; link.notice = "" }, { Text("控制 Mac") }, enabled = editable)
                }
                if (controlMode) {
                    Text(if (link.control) "可说「切换到浏览器」「向下滚动」「输入…」「按回车」。输入文字不会自动回车。"
                        else "需要连接 Mac，并在电脑上开启操作权限。", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Codex", "浏览器", "切换应用", "向上滚动", "向下滚动", "刷新", "保存", "按 Esc", "回车").forEach { label ->
                            AssistChip(onClick = { drafts = drafts + (slot to label) }, label = { Text(label) },
                                enabled = editable && link.control && draft.isBlank())
                        }
                    }
                } else {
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
                val parsed = if (controlMode) parseControl(draft) else null
                if (idle) {
                    OutlinedTextField(draft, { drafts = drafts + (slot to it) }, Modifier.fillMaxWidth(),
                        enabled = editable && (ready || draft.isNotEmpty()), minLines = 2, maxLines = 5,
                        placeholder = { Text(if (controlMode) "说出操作指令" else "描述要开发的功能…") }, shape = RoundedCornerShape(16.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = {
                            focus.clearFocus()
                            voiceSlot = slot
                            permission.launch(Manifest.permission.RECORD_AUDIO)
                        }, enabled = ready && editable) {
                            Icon(painterResource(R.drawable.ic_sym_mic), "语音输入")
                        }
                        if (draft.isNotEmpty()) TextButton(onClick = { drafts = drafts - slot }, enabled = editable) { Text("清空") }
                        Spacer(Modifier.weight(1f))
                        Button(enabled = editable && ready && draft.isNotBlank() && (!controlMode || parsed != null),
                            onClick = {
                                focus.clearFocus()
                                if (parsed != null) link.command(parsed, onSuccess = { if (drafts[slot] == draft) drafts = drafts - slot })
                                else if (!controlMode) target?.let { link.send(it, draft) { drafts = drafts - slot } }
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
private fun Screen(link: RemoteLink, touch: Boolean, modifier: Modifier) {
    val snapshot = link.frame
    Box(modifier.background(Color(0xff10141f)), contentAlignment = Alignment.Center) {
        if (snapshot == null) CircularProgressIndicator(Modifier.size(28.dp))
        else {
            var zoom by remember { mutableFloatStateOf(1f) }
            var offset by remember { mutableStateOf(Offset.Zero) }
            val current by rememberUpdatedState(snapshot)
            val ratio = snapshot.image.width.toFloat() / snapshot.image.height
            Box(Modifier.fillMaxSize().clipToBounds()
                .pointerInput(ratio) {
                    detectTransformGestures { _, pan, scale, _ ->
                        zoom = (zoom * scale).coerceIn(1f, 5f)
                        val w = minOf(size.width.toFloat(), size.height * ratio) * zoom
                        val dx = ((w - size.width) / 2).coerceAtLeast(0f)
                        val dy = ((w / ratio - size.height) / 2).coerceAtLeast(0f)
                        offset = Offset((offset.x + pan.x).coerceIn(-dx, dx), (offset.y + pan.y).coerceIn(-dy, dy))
                    }
                }.pointerInput(touch, ratio) {
                    detectTapGestures { p ->
                        if (touch) screenPoint(p.x, p.y, size.width.toFloat(), size.height.toFloat(), ratio, zoom, offset.x, offset.y)
                            ?.let { link.command(Control("click", "点按", point = it), current) }
                    }
                }) {
                Image(snapshot.image, "Mac 主屏幕", Modifier.fillMaxSize().graphicsLayer {
                    scaleX = zoom
                    scaleY = zoom
                    translationX = offset.x
                    translationY = offset.y
                })
            }
        }
    }
}
