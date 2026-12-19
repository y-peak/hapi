package app.hapi.companion.feature.home

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import app.hapi.companion.BuildConfig
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class UpdateTarget(val code: Int, val sha256: String) {
    fun apk(context: Context) = File(context.cacheDir, "peak-updates/peak-$code.apk")

    fun installIntent(context: Context) = Intent(context, UpdateInstallActivity::class.java)
        .putExtra("version", code).putExtra("digest", sha256)

    @Suppress("DEPRECATION")
    fun verify(context: Context, file: File) {
        check(code > BuildConfig.VERSION_CODE && file.length() in 1..80_000_000L)
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        check(digest.digest().joinToString("") { "%02x".format(it) } == sha256)
        val pm = context.packageManager
        val pkg = checkNotNull(pm.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNATURES))
        check(pkg.packageName == context.packageName && pkg.versionCode == code)
        val old = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
        check(!old.signatures.isNullOrEmpty() && old.signatures.contentEquals(pkg.signatures))
    }

    suspend fun fetch(context: Context, download: suspend (File) -> Unit) {
        val file = apk(context)
        if (file.isFile && runCatching { verify(context, file) }.isSuccess) return
        val dir = checkNotNull(file.parentFile)
        check(dir.isDirectory || dir.mkdirs())
        val temp = File.createTempFile("incoming-$code-", ".apk", dir)
        try {
            download(temp)
            verify(context, temp)
            check(temp.renameTo(file))
        } finally {
            temp.delete()
        }
    }
}

internal sealed interface Transfer {
    val target: UpdateTarget
    data class Downloading(override val target: UpdateTarget, val percent: Int = 0) : Transfer
    data class Ready(override val target: UpdateTarget) : Transfer
    data class Failed(override val target: UpdateTarget) : Transfer
}

// The service owns the work. A screen only decides whether to show the progress dialog.
internal val peakUpdates = UpdateStore()

internal class UpdateStore {
    private val current = MutableStateFlow<Transfer?>(null)
    val state = current.asStateFlow()
    private fun prefs(context: Context) = context.getSharedPreferences("peak-update", Context.MODE_PRIVATE)

    fun restore(context: Context) {
        if (current.value != null) return
        val saved = prefs(context)
        val code = saved.getInt("version", 0)
        val hash = saved.getString("digest", null) ?: return
        if (code > BuildConfig.VERSION_CODE) current.value = Transfer.Ready(UpdateTarget(code, hash))
        else saved.edit().clear().apply()
    }

    fun start(context: Context, target: UpdateTarget) {
        if (target.code <= BuildConfig.VERSION_CODE || current.value is Transfer.Downloading ||
            current.value == Transfer.Ready(target)) return
        current.value = Transfer.Downloading(target)
        try {
            ContextCompat.startForegroundService(context, Intent(context, UpdateDownloadService::class.java))
        } catch (_: RuntimeException) {
            failed(context, target)
        }
    }

    fun progress(target: UpdateTarget, percent: Int) {
        val active = current.value as? Transfer.Downloading ?: return
        if (active.target == target) current.value = active.copy(percent = percent.coerceIn(0, 100))
    }

    fun ready(context: Context, target: UpdateTarget) {
        prefs(context).edit().putInt("version", target.code).putString("digest", target.sha256).apply()
        current.value = Transfer.Ready(target)
    }

    fun failed(context: Context, target: UpdateTarget) {
        if (current.value?.target != target) return
        prefs(context).edit().clear().apply()
        current.value = Transfer.Failed(target)
    }
}

internal fun shouldOfferUpdate(
    target: UpdateTarget, transfer: Transfer?, manual: Boolean, deferredUntil: Long, now: Long,
): Boolean {
    if (target.code <= BuildConfig.VERSION_CODE || transfer is Transfer.Downloading) return false
    if (transfer is Transfer.Ready && transfer.target.code >= target.code) return false
    if (transfer is Transfer.Failed && transfer.target == target) return manual
    return manual || now >= deferredUntil
}

/** Private notification target. No installer is launched by the background service. */
class UpdateInstallActivity : ComponentActivity() {
    private val permission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (packageManager.canRequestPackageInstalls()) install() else finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (target() == null) return finish()
        getSystemService(NotificationManager::class.java)?.cancel(UpdateNotifications.RESULT)
        if (packageManager.canRequestPackageInstalls()) install()
        else if (savedInstanceState == null) {
            try {
                permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            } catch (_: RuntimeException) {
                unavailable()
            }
        }
    }

    private fun target(): UpdateTarget? {
        val ready = peakUpdates.state.value as? Transfer.Ready ?: return null
        return ready.target.takeIf {
            it.code == intent.getIntExtra("version", 0) && it.sha256 == intent.getStringExtra("digest")
        }
    }

    private fun install() {
        val update = target() ?: return finish()
        lifecycleScope.launch {
            val file = update.apk(this@UpdateInstallActivity)
            try {
                withContext(Dispatchers.IO) { update.verify(this@UpdateInstallActivity, file) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                peakUpdates.failed(this@UpdateInstallActivity, update)
                Toast.makeText(applicationContext, "安装包已失效，请重新检查更新", Toast.LENGTH_LONG).show()
                finish()
                return@launch
            }
            if (target() != update) return@launch finish()
            try {
                val uri = FileProvider.getUriForFile(this@UpdateInstallActivity, "$packageName.attachments", file)
                startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                finish()
            } catch (_: RuntimeException) {
                unavailable()
            }
        }
    }

    private fun unavailable() {
        Toast.makeText(this, "无法打开安装程序，请稍后点「继续安装」", Toast.LENGTH_LONG).show()
        finish()
    }
}
