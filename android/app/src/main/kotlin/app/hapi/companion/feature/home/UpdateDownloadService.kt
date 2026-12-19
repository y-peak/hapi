package app.hapi.companion.feature.home

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import app.hapi.companion.HapiApp
import app.hapi.companion.MainActivity
import app.hapi.companion.R
import app.hapi.companion.fcm.NotificationChannels
import kotlinx.coroutines.*

internal object UpdateNotifications {
    const val PROGRESS = 720
    const val RESULT = 721

    fun build(context: Context, transfer: Transfer): Notification {
        val intent = if (transfer is Transfer.Ready) transfer.target.installIntent(context)
            else Intent.makeMainActivity(ComponentName(context, MainActivity::class.java))
        val open = PendingIntent.getActivity(context, PROGRESS, intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val builder = NotificationCompat.Builder(context, NotificationChannels.UPDATES)
            .setSmallIcon(R.drawable.ic_stat_hapi)
            .setOnlyAlertOnce(true).setSilent(true).setShowWhen(false)
            .setContentIntent(open)
        when (transfer) {
            is Transfer.Downloading -> {
                val verifying = transfer.percent >= 100
                builder.setOngoing(true)
                    .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                    .setContentTitle(if (verifying) "正在校验安装包" else "正在下载更新")
                    .setContentText(if (verifying) null else "${transfer.percent}%")
                    .setProgress(100, transfer.percent, verifying)
            }
            is Transfer.Ready -> builder.setAutoCancel(true).setContentTitle("更新已下载").setContentText("点按安装")
            is Transfer.Failed -> builder.setAutoCancel(true).setContentTitle("更新下载失败").setContentText("点按返回应用重试")
        }
        return builder.build()
    }

    fun post(context: Context, transfer: Transfer) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (!manager.areNotificationsEnabled()) return
        try {
            manager.notify(if (transfer is Transfer.Downloading) PROGRESS else RESULT, build(context, transfer))
        } catch (_: SecurityException) {
            // Notification access may change while the transfer is running.
        }
    }
}

class UpdateDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var running: UpdateTarget? = null

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (running != null) return START_NOT_STICKY
        val transfer = peakUpdates.state.value as? Transfer.Downloading
        if (transfer == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        val target = transfer.target
        running = target
        try {
            startForeground(UpdateNotifications.PROGRESS, UpdateNotifications.build(this, transfer))
            getSystemService(NotificationManager::class.java)?.cancel(UpdateNotifications.RESULT)
        } catch (_: RuntimeException) {
            fail()
            return START_NOT_STICKY
        }
        scope.launch {
            val app = application as HapiApp
            try {
                val api = checkNotNull(app.appGraph.activeHubGraph.value).session.api
                withContext(Dispatchers.IO) {
                    var lastPost = 0L
                    var lastPercent = -1
                    target.fetch(app) { temp ->
                        api.peakDownload(temp, target.code) { percent ->
                            ensureActive()
                            if (lastPercent != percent) {
                                lastPercent = percent
                                peakUpdates.progress(target, percent)
                                val now = SystemClock.elapsedRealtime()
                                if (percent == 100 || now - lastPost >= 400) {
                                    UpdateNotifications.post(app, Transfer.Downloading(target, percent))
                                    lastPost = now
                                }
                            }
                        }
                    }
                }
                peakUpdates.ready(app, target)
                complete(Transfer.Ready(target))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                fail()
            }
        }
        return START_NOT_STICKY
    }

    private fun fail() {
        val target = running ?: return
        peakUpdates.failed(this, target)
        complete(Transfer.Failed(target))
    }

    private fun complete(result: Transfer) {
        running = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        UpdateNotifications.post(this, result)
        stopSelf()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        scope.cancel()
        fail()
    }

    override fun onDestroy() {
        scope.cancel()
        running?.let { peakUpdates.failed(this, it) }
        super.onDestroy()
    }
}
