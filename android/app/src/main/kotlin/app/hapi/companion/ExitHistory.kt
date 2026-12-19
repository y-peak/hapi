package app.hapi.companion

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Read only this package's system records, only when the user opens diagnostics. */
internal object ExitHistory {
    private const val FILE = "last-peak-failure.txt"

    private fun timestamp(time: Long) =
        SimpleDateFormat("MM-dd HH:mm:ss", Locale.ROOT).format(Date(time))

    @RequiresApi(30)
    internal fun reason(code: Int): String = when (code) {
        ApplicationExitInfo.REASON_CRASH -> "应用崩溃"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "原生崩溃"
        ApplicationExitInfo.REASON_ANR -> "应用无响应"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "系统内存不足"
        ApplicationExitInfo.REASON_SIGNALED -> "系统信号终止"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "用户请求停止"
        ApplicationExitInfo.REASON_USER_STOPPED -> "用户已停止"
        ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "版本更新"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "权限变更"
        ApplicationExitInfo.REASON_EXIT_SELF -> "进程主动退出"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "初始化失败"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "资源占用过高"
        ApplicationExitInfo.REASON_FREEZER -> "后台冻结异常"
        else -> "其他原因（$code）"
    }

    /** Never include messages, file names, Intent extras or account data. */
    internal fun summary(error: Throwable): String = buildString {
        appendLine("${BuildConfig.VERSION_NAME} · ${timestamp(System.currentTimeMillis())}")
        val causes = generateSequence(error) { it.cause }.take(6).toList()
        appendLine(causes.joinToString(" → ") { it.javaClass.simpleName })
        for (frame in causes.last().stackTrace.take(12)) {
            appendLine("${frame.className}.${frame.methodName}:${frame.lineNumber}")
        }
    }.take(2048)

    fun install(context: Context) {
        val original = Thread.getDefaultUncaughtExceptionHandler() ?: return
        val app = context.applicationContext
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                if (error !is VirtualMachineError) {
                    File(app.noBackupFilesDir, FILE).writeText(summary(error))
                }
            } catch (_: Throwable) {
                // Never replace the original exception, even on storage failure.
            } finally {
                original.uncaughtException(thread, error)
            }
        }
    }

    /** Called off the UI thread. A missing record does not imply no crash. */
    fun read(context: Context): String = buildString {
        appendLine("系统退出记录")
        if (Build.VERSION.SDK_INT >= 30) {
            val exits = runCatching {
                context.getSystemService(ActivityManager::class.java)
                    ?.getHistoricalProcessExitReasons(context.packageName, 0, 6)
            }.getOrNull()
            if (exits.isNullOrEmpty()) appendLine("暂无可用记录")
            else for (exit in exits) appendLine("${timestamp(exit.timestamp)}   ${reason(exit.reason)}")
        } else appendLine("此系统版本不支持查询")
        val recent = runCatching {
            val file = File(context.noBackupFilesDir, FILE)
            if (file.isFile && file.length() <= 8192L) file.readText() else null
        }.getOrNull()
        if (!recent.isNullOrBlank()) append("\n最近一次应用异常\n$recent")
    }.trim()
}
