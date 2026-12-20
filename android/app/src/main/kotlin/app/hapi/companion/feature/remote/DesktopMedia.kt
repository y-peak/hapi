package app.hapi.companion.feature.remote

import android.Manifest
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.shape.RoundedCornerShape
import app.hapi.companion.R
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.media.*
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject
import java.util.UUID

private const val CHUNK = 98304
private const val LIMIT = CHUNK * 128

private suspend fun upload(ctx: Context, link: RemoteLink, gen: Int, uri: Uri, progress: (Int) -> Unit) {
    val (name, bytes) = withContext(Dispatchers.IO) {
        val cr = ctx.contentResolver
        val name = cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: "file.bin"
        val data = requireNotNull(cr.openInputStream(uri)).use { input ->
            val result = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(32768)
            while (true) {
                ensureActive()
                val n = input.read(buffer)
                if (n <= 0) break
                require(result.size() + n <= LIMIT)
                result.write(buffer, 0, n)
            }
            result.toByteArray()
        }
        require(data.isNotEmpty())
        name to data
    }
    val id = UUID.randomUUID().toString().replace("-", "")
    val count = (bytes.size + CHUNK - 1) / CHUNK
    repeat(count) { i ->
        val encoded = withContext(Dispatchers.Default) {
            Base64.encodeToString(bytes, i * CHUNK, minOf(CHUNK, bytes.size - i * CHUNK), Base64.NO_WRAP)
        }
        link.auxiliary(JSONObject().put("op", "file").put("id", id).put("name", name)
            .put("index", i).put("count", count).put("put", encoded), gen)
        progress((i + 1) * 100 / count)
    }
}

private suspend fun receive(ctx: Context, link: RemoteLink, gen: Int, info: JSONObject, save: Boolean, progress: (Int) -> Unit) {
    val count = info.getInt("count")
    require(count in 1..128)
    fun request() = JSONObject().put("op", "file").put("get", info.getString("id"))
    if (save && Build.VERSION.SDK_INT >= 29) {
        val resolver = ctx.contentResolver
        val entry = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, info.getString("name").substringAfterLast('/'))
            put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/Peak Remote")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, entry))
        try {
            requireNotNull(resolver.openOutputStream(uri)).use { out ->
                repeat(count) { i ->
                    val data = link.auxiliary(request().put("index", i), gen).getString("data")
                    require(data.length <= 131072)
                    withContext(Dispatchers.IO) { out.write(Base64.decode(data, Base64.DEFAULT)) }
                    progress((i + 1) * 100 / count)
                }
            }
            check(resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) == 1)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    } else require(!save)
    link.auxiliary(request().put("done", true), gen)
}

@SuppressLint("MissingPermission")
private suspend fun audio(link: RemoteLink, gen: Int, listen: Boolean, mic: Boolean) {
    var record: AudioRecord? = null
    var player: AudioTrack? = null
    try {
        val rate = 16000
        val pcm = AudioFormat.ENCODING_PCM_16BIT
        if (mic) {
            val mono = AudioFormat.CHANNEL_IN_MONO
            record = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, rate, mono, pcm,
                maxOf(16000, AudioRecord.getMinBufferSize(rate, mono, pcm)))
            record.startRecording()
        }
        if (listen) {
            val mono = AudioFormat.CHANNEL_OUT_MONO
            player = AudioTrack.Builder().setAudioFormat(AudioFormat.Builder().setSampleRate(rate)
                .setEncoding(pcm).setChannelMask(mono).build())
                .setBufferSizeInBytes(maxOf(16000, AudioTrack.getMinBufferSize(rate, mono, pcm))).build()
            player.play()
        }
        val buffer = ByteArray(16000)
        while (currentCoroutineContext().isActive) {
            val body = JSONObject().put("op", "audio").put("listen", listen)
            if (record != null) {
                val n = record.read(buffer, 0, buffer.size, AudioRecord.READ_NON_BLOCKING)
                check(n >= 0)
                if (n > 0) body.put("mic", Base64.encodeToString(buffer, 0, n, Base64.NO_WRAP))
            }
            val packets = link.auxiliary(body, gen).optJSONArray("speaker")
            if (player != null && packets != null) repeat(packets.length()) {
                val bytes = Base64.decode(packets.getString(it), Base64.DEFAULT)
                player.write(bytes, 0, bytes.size, AudioTrack.WRITE_NON_BLOCKING)
            }
            delay(65)
        }
    } finally {
        record?.release()
        player?.release()
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun MediaTools(link: RemoteLink, idle: Boolean) {
    val context = LocalContext.current
    val gen = link.generation
    val scope = rememberCoroutineScope()
    var picker by remember { mutableStateOf(false) }
    var progress by remember(gen) { mutableIntStateOf(-1) }
    var document by remember { mutableStateOf<Uri?>(null) }
    val select = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { document = it }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it && link.canMic && idle) link.speaking = true
        else link.notice = "无线麦需授权并保持连接"
    }
    val listen = link.listening
    val mic = link.speaking
    LaunchedEffect(gen, listen, mic) {
        if (!listen && !mic) return@LaunchedEffect
        try { audio(link, gen, listen, mic) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) {
            link.speaking = false
            link.listening = false
            link.notice = "音频连接中断，已关闭"
        }
    }
    fun transfer(success: String, block: suspend ((Int) -> Unit) -> Unit) {
        if (progress >= 0) return
        progress = 0
        scope.launch {
            try {
                block { progress = it }
                link.notice = success
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { link.notice = "传输未完成，请检查连接、文件大小和待接收文件" }
            finally { progress = -1 }
        }
    }
    if (!link.connected) return
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Row(Modifier.fillMaxWidth().padding(4.dp)) {
                Box(Modifier.weight(1f)) {
                    MediaButton("窗口", R.drawable.ic_remote_desktop, true, link.window.isNotEmpty()) { picker = true }
                    DropdownMenu(picker, { picker = false }) {
                        DropdownMenuItem(text = { Text("主屏幕") }, onClick = { link.chooseWindow(""); picker = false })
                        link.windows.forEach { (id, title) ->
                            DropdownMenuItem(text = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                onClick = { link.chooseWindow(id); picker = false })
                        }
                    }
                }
                Box(Modifier.weight(1f)) {
                    MediaButton("电脑声音", R.drawable.ic_remote_speaker, link.audioAccess, listen) { link.listening = !listen }
                }
                Box(Modifier.weight(1f)) {
                    MediaButton("无线麦", R.drawable.ic_sym_mic, link.canMic && idle, mic) {
                        if (mic) link.speaking = false else permission.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }
                Box(Modifier.weight(1f)) {
                    MediaButton("文件", R.drawable.ic_sym_attach_file, link.fileAccess && link.control && progress < 0) {
                        select.launch(arrayOf("*/*"))
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        val hint = when {
            mic -> "正在传送麦克风声音，点击「无线麦」停止"
            link.audioAccess && link.control && !link.canMic -> "无线麦需要在 Mac 安装 BlackHole 2ch"
            !link.fileAccess || !link.audioAccess -> "文件与声音需在 Mac 开始共享前分别勾选"
            else -> "每个文件最多 12 MiB，双方确认接收"
        }
        Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (progress >= 0) {
            LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
        } else {
            document?.let { uri ->
                Row {
                    TextButton(onClick = {
                        transfer("文件已上传，请在 Mac 接收") {
                            upload(context, link, gen, uri, it)
                            document = null
                        }
                    }, enabled = link.fileAccess && link.control) { Text("确认发送所选文件到 Mac") }
                    TextButton(onClick = { document = null }) { Text("取消") }
                }
            }
            link.incoming?.let { info ->
                Text(info.optString("name"), maxLines = 2)
                Row {
                    TextButton(onClick = { transfer("已保存到下载目录的 Peak Remote") { receive(context, link, gen, info, true, it) } },
                        enabled = Build.VERSION.SDK_INT >= 29) { Text("接收文件") }
                    TextButton(onClick = { transfer("已拒绝") { receive(context, link, gen, info, false, it) } }) { Text("拒绝") }
                }
            }
        }
    }
}

@Composable
private fun MediaButton(title: String, icon: Int, enabled: Boolean, active: Boolean = false, action: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = action, enabled = enabled, shape = RoundedCornerShape(14.dp),
        color = if (active) colors.primaryContainer else androidx.compose.ui.graphics.Color.Transparent,
        contentColor = when {
            !enabled -> colors.onSurface.copy(alpha = .46f)
            active -> colors.onPrimaryContainer
            else -> colors.onSurfaceVariant
        }) {
        Column(Modifier.fillMaxWidth().padding(vertical = 7.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Icon(painterResource(icon), null, Modifier.size(22.dp))
            Text(title, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
