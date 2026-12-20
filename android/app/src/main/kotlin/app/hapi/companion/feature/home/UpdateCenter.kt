package app.hapi.companion.feature.home

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.hapi.companion.BuildConfig
import app.hapi.companion.MainActivity
import app.hapi.companion.R
import app.hapi.companion.fcm.NotificationChannels
import app.hapi.data.api.HapiApi
import kotlinx.coroutines.*
import org.json.JSONObject

internal data class AvailableUpdate(val target: UpdateTarget, val name: String, val notes: String)

internal fun availableUpdate(data: JSONObject?): AvailableUpdate? {
    val code = data?.optInt("code") ?: return null
    if (code <= BuildConfig.VERSION_CODE) return null
    val hash = data.optString("sha256").lowercase()
    if (hash.length != 64 || hash.any { it !in "0123456789abcdef" }) return null
    return AvailableUpdate(UpdateTarget(code, hash), data.optString("name"), data.optString("notes"))
}

internal fun canAnnounce(update: AvailableUpdate, transfer: Transfer?): Boolean = when (transfer) {
    is Transfer.Downloading -> false
    is Transfer.Ready -> update.target.code > transfer.target.code
    is Transfer.Failed -> update.target != transfer.target
    null -> true
}

internal fun updateButton(latest: AvailableUpdate?, transfer: Transfer?): String? = when {
    transfer is Transfer.Downloading -> if (transfer.percent >= 100) "正在校验" else "下载 ${transfer.percent}%"
    transfer is Transfer.Ready && (latest == null || latest.target.code <= transfer.target.code) -> "继续安装"
    latest == null -> null
    transfer == Transfer.Failed(latest.target) -> "重试更新"
    else -> "有新版本"
}

internal object UpdateNotice {
    const val ACTION = "app.hapi.companion.action.VIEW_UPDATE"
    private const val ID = 722
    var tapped by mutableStateOf(false)

    fun dismiss(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(ID)
    }

    // Independent of the transfer cache. Neither cancelling the dialog nor
    // restarting the process should re-arm a notification for the same build.
    fun announce(context: Context, update: AvailableUpdate, manual: Boolean) {
        val prefs = context.getSharedPreferences("peak-update-notices", Context.MODE_PRIVATE)
        val code = update.target.code
        if (prefs.getInt("announced", 0) >= code) return
        prefs.edit().putInt("announced", code).apply()
        if (manual) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (!manager.areNotificationsEnabled()) return
        val open = PendingIntent.getActivity(context, ID,
            Intent(context, MainActivity::class.java).setAction(ACTION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, NotificationChannels.UPDATES)
            .setSmallIcon(R.drawable.ic_stat_hapi).setSilent(true).setAutoCancel(true)
            .setContentTitle("Peak Remote 有新版本").setContentText("点按查看更新")
            .setContentIntent(open).build()
        try { manager.notify(ID, notification) } catch (_: SecurityException) {
            // The home action remains available without notification access.
        }
    }
}

internal val LocalUpdateCenter = staticCompositionLocalOf<UpdateCenter?> { null }

internal class UpdateCenter(private val context: Context, private val fetchStatus: suspend () -> String) {
    var latest by mutableStateOf<AvailableUpdate?>(null)
        private set
    var offer by mutableStateOf<AvailableUpdate?>(null)
    var dockVisible by mutableStateOf(false)
    var showProgress by mutableStateOf(false)
    var checking by mutableStateOf(false)
        private set
    private var lastStatus: Long? = null
    private var manualCheck = false

    fun observe(data: JSONObject, manual: Boolean = false) {
        lastStatus = SystemClock.elapsedRealtime()
        val update = availableUpdate(data.optJSONObject("update"))
        val previous = latest
        latest = update
        if (update == null) {
            if (previous != null) UpdateNotice.dismiss(context)
            offer = null
            return
        }
        if (offer != null && offer != update) offer = null
        if (previous?.target != update.target && canAnnounce(update, peakUpdates.state.value)) {
            UpdateNotice.announce(context, update, manual || manualCheck || UpdateNotice.tapped)
        }
    }

    fun open() {
        UpdateNotice.dismiss(context)
        val transfer = peakUpdates.state.value
        when {
            transfer is Transfer.Downloading -> showProgress = true
            transfer is Transfer.Ready && (latest?.target?.code ?: 0) <= transfer.target.code ->
                context.startActivity(transfer.target.installIntent(context))
            else -> offer = latest
        }
    }

    suspend fun check(manual: Boolean) {
        if (manual) manualCheck = true
        if (checking) return
        checking = true
        try {
            val data = JSONObject(fetchStatus())
            observe(data, manualCheck)
            if (manualCheck) {
                if (updateButton(latest, peakUpdates.state.value) != null) open()
                else toast("当前已是最新版")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (manualCheck) toast("暂时无法检查更新，请稍后重试")
        } finally {
            manualCheck = false
            checking = false
        }
    }

    // The normal sidebar response already includes the manifest. Only a
    // foreground screen without a recent sidebar response needs a fallback.
    suspend fun watch() {
        delay(2500)
        while (currentCoroutineContext().isActive) {
            val last = lastStatus
            if (last == null || SystemClock.elapsedRealtime() - last >= 300_000L) check(false)
            delay(300_000L)
        }
    }

    fun toast(text: String) = Toast.makeText(context.applicationContext, text, Toast.LENGTH_SHORT).show()
}

@Composable
internal fun UpdateHost(api: HapiApi?, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val center = remember(api, context) { api?.let { UpdateCenter(context, it::peakStatus) } }
    CompositionLocalProvider(LocalUpdateCenter provides center) { content() }
    if (center == null) return
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(center, owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { center.watch() }
    }
    LaunchedEffect(center, UpdateNotice.tapped) {
        if (UpdateNotice.tapped) {
            UpdateNotice.tapped = false
            if (center.latest != null) center.open() else center.check(true)
        }
    }
    UpdateDialogs(center)
}

@Composable
private fun UpdateDialogs(center: UpdateCenter) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val transfer by peakUpdates.state.collectAsState()
    androidx.lifecycle.compose.LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        center.showProgress = false
    }
    if (center.showProgress) {
        when (val active = transfer) {
            null -> Unit
            is Transfer.Downloading -> if (!center.dockVisible) {
                UpdateProgress(active.percent) { center.showProgress = false }
            }
            else -> LaunchedEffect(active) {
                if (active is Transfer.Ready && center.dockVisible) delay(650)
                if (!center.showProgress || active != peakUpdates.state.value) return@LaunchedEffect
                center.showProgress = false
                if (owner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                    when (active) {
                        is Transfer.Ready -> context.startActivity(active.target.installIntent(context))
                        is Transfer.Failed -> {
                            center.toast("下载或校验失败，请重试")
                        }
                        else -> Unit
                    }
                }
            }
        }
    }
    center.offer?.let { update ->
        val retryUpdate = transfer == Transfer.Failed(update.target)
        fun later() {
            center.offer = null
        }
        var expanded by remember { mutableStateOf(false) }
        val notes = update.notes
        AlertDialog(
            onDismissRequest = { later() },
            containerColor = MaterialTheme.colorScheme.surface,
            title = {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    app.hapi.companion.ui.components.PeakMark(Modifier.size(42.dp))
                    Text("发现新版本", style = MaterialTheme.typography.titleLarge,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (retryUpdate) Text("下载或校验失败，请重试", color = MaterialTheme.colorScheme.error)
                    else if (!expanded) Text(notes.substringBefore("。").substringBefore("\n").take(36).ifBlank { "体验最新改进" })
                    TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(0.dp)) {
                        Text(if (expanded) "收起详情" else "更新详情", style = MaterialTheme.typography.labelMedium)
                    }
                    if (expanded) Text(update.name + "\n" + notes, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                Button(onClick = {
                    center.offer = null
                    val target = update.target
                    peakUpdates.start(context, target)
                    center.showProgress = true
                }) { Text(if (retryUpdate) "重试" else "立即更新") }
            },
            dismissButton = { TextButton(onClick = { later() }) { Text("稍后") } },
        )
    }
}
