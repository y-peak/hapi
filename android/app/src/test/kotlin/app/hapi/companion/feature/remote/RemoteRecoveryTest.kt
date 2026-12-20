package app.hapi.companion.feature.remote

import android.app.Application
import android.view.WindowManager
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import app.hapi.companion.ui.theme.HapiTheme
import app.hapi.data.api.HapiApi
import okhttp3.*
import okio.buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "zh-rCN-w360dp-h800dp-xhdpi")
class RemoteRecoveryTest {
    @get:Rule val compose = createComposeRule()
    private var visible by mutableStateOf(true)
    private val joins = AtomicInteger()
    private val reads = AtomicInteger()
    private val offlineChecks = AtomicInteger()
    private val leaves = AtomicInteger()
    private val calls = AtomicInteger()
    @Volatile private var share = "a"
    @Volatile private var expired = false
    @Volatile private var flags = 0

    @Volatile private var offline = false
    @Volatile private var cause = ""
    @Volatile private var mainThreadRead = false
    @Volatile private var uiThread: Thread? = null

    private fun render() {
        val api = HapiApi("https://hub.invalid", OkHttpClient.Builder().addInterceptor {
            val req = it.request()
            val buffer = okio.Buffer()
            req.body?.writeTo(buffer)
            val op = if (req.body != null) JSONObject(buffer.readUtf8()).getString("op") else ""
            if (op == "status" && offline) offlineChecks.incrementAndGet()
            val reply = when (op) {
                "status" -> """{"ok":true,"online":${!offline},"share":"$share","reason":"$cause","remaining":300}"""
                "join" -> { joins.incrementAndGet(); """{"ok":true}""" }
                "read" -> {
                    reads.incrementAndGet()
                    if (expired) {
                        expired = false
                        """{"ok":false,"error":"连接已过期，请重新连接"}"""
                    } else """{"ok":true,"control":true}"""
                }
                "leave" -> { leaves.incrementAndGet(); """{"ok":true}""" }
                "command" -> { calls.incrementAndGet(); """{"ok":true}""" }
                else -> """{"online":true,"threads":[]}"""
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("ok")
                .body(object : ResponseBody() {
                    private val data = object : okio.ForwardingSource(okio.Buffer().writeUtf8(reply)) {
                        override fun read(sink: okio.Buffer, byteCount: Long): Long {
                            if (Thread.currentThread() === uiThread) mainThreadRead = true
                            return super.read(sink, byteCount)
                        }
                    }.buffer()
                    override fun source() = data
                    override fun contentType() = null
                    override fun contentLength() = -1L
                }).build()
        }.build())
        val storage = RemoteDrafts()
        compose.setContent {
            HapiTheme(darkTheme = false) {
                if (visible) {
                    uiThread = Thread.currentThread()
                    RemotePage(api, storage)
                    val root = LocalView.current
                    SideEffect { flags = (root.rootView.layoutParams as? WindowManager.LayoutParams)?.flags ?: 0 }
                }
            }
        }
        compose.onNodeWithText("8 位连接码").assertDoesNotExist()
        compose.waitUntil(5000) { reads.get() >= 1 }
    }

    @Test fun largeResponsesNeverReadOnUiThread() {
        render()
        compose.waitUntil(3000) { reads.get() > 1 }
        assertFalse(mainThreadRead)
    }

    @Test fun stoppedHostReturnsToConnectInsteadOfRetryingFor45Seconds() {
        render()
        offline = true
        expired = true
        compose.waitUntil(5000) { offlineChecks.get() > 0 }
        compose.waitUntil(5000) {
            // Advance the Compose coroutine's retry delay independently of the host CPU.
            compose.mainClock.advanceTimeBy(250)
            compose.onAllNodesWithText("Mac 共享已停止，请重新开启").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(2, offlineChecks.get())
        compose.onNodeWithText("连接").assertExists()
        assertEquals(1, joins.get())
        assertEquals(0, calls.get())
    }

    @Test fun permissionFailureExplainsRecoveryAndClearsOnReconnect() {
        render()
        compose.onNodeWithText("结束", substring = true).assertExists()
        cause = "permission"
        offline = true
        expired = true
        compose.waitUntil(5000) {
            compose.onAllNodesWithText("Mac 需要录屏权限").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(1, offlineChecks.get())
        compose.onNodeWithText("屏幕与系统音频录制", substring = true).assertExists()
        compose.onNodeWithText("结束", substring = true).assertDoesNotExist()
        offline = false
        compose.onNodeWithText("连接").performClick()
        compose.waitUntil(5000) { joins.get() == 2 }
        compose.onNodeWithText("屏幕与系统音频录制", substring = true).assertDoesNotExist()
        assertEquals(0, calls.get())
    }

    @Test fun pageCanBeCaptured() {
        render()
        compose.waitForIdle()
        assertEquals(0, flags and WindowManager.LayoutParams.FLAG_SECURE)
    }

    @Test fun restartPageRejoinsSameShareButNotAfterDisconnect() {
        render()
        compose.runOnIdle { visible = false }
        compose.waitUntil(5000) { leaves.get() > 0 }
        compose.runOnIdle { visible = true }
        compose.waitUntil(5000) { compose.onAllNodesWithText("断开").fetchSemanticsNodes().isNotEmpty() && joins.get() == 2 }
        compose.onNodeWithText("断开").performClick()
        compose.runOnIdle { visible = false }
        compose.runOnIdle { visible = true }
        compose.waitForIdle()
        assertEquals(2, joins.get())
        assertEquals(0, calls.get())
    }

    @Test fun expiredLeaseRejoinsAndNeverReplaysCommands() {
        expired = true
        render()
        compose.waitUntil(3000) { reads.get() >= 2 }
        assertEquals(2, joins.get())
        assertEquals(0, calls.get())
    }

    @Test fun changedShareRequiresFreshConnection() {
        render()
        compose.runOnIdle { visible = false }
        compose.waitUntil(5000) { leaves.get() > 0 }
        share = "b"
        compose.runOnIdle { visible = true }
        compose.waitUntil(3000) { compose.onAllNodesWithText("Mac 已重新共享，请点连接").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, joins.get())
    }
}
