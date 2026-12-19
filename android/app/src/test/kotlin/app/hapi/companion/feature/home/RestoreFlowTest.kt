package app.hapi.companion.feature.home

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import app.hapi.companion.ui.theme.HapiTheme
import app.hapi.data.api.HapiApi
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "zh-rCN-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RestoreFlowTest {
    @get:Rule val compose = createComposeRule()
    private val tid = "00000000-1111-2222-3333-444444444444"

    @Test fun suppressOnlyEarlyEchoOfExactThread() {
        val old = MacThread(tid, "同名", "old", false)
        val visible = mapOf("old" to tid, "echo" to tid, "other" to "other-thread", "no-id" to null)
        assertEquals(setOf("echo"), restoringCopies(old, visible))
        assertEquals(emptySet(), restoringCopies(null, visible))
    }

    @Test fun restoreFinishesInListAndOpensOnlyOnTap() = exercise(true)
    @Test fun localTabStaysSelectedAfterSync() = exercise(true, local = true)
    @Test fun failureReturnsToRestoreButton() = exercise(false)

    private fun exercise(success: Boolean, local: Boolean = false) {
        val release = CountDownLatch(1)
        val visible = mutableStateOf<Map<String, String?>>(emptyMap())
        var opened = ""
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val json = when (request.url.encodedPath) {
                "/api/peak/status" -> {
                    val binding = if (success && release.count == 0L) ""","sid":"hub","active":true""" else ""
                    """{"online":true,"threads":[{"id":"$tid","title":"小说大纲"$binding}]}"""
                }
                "/api/peak/restore/$tid" -> {
                    check(release.await(8, TimeUnit.SECONDS))
                    if (success) """{"ok":true,"sid":"hub"}""" else """{"ok":false,"error":"测试失败"}"""
                }
                else -> error("Unexpected request")
            }
            Response.Builder().request(request).code(200).message("OK").protocol(Protocol.HTTP_1_1)
                .body(json.toResponseBody()).build()
        }.build()
        val api = HapiApi("https://fixture.invalid", client)
        compose.setContent {
            HapiTheme {
                Column {
                    val panel = PeakPanel(api, { opened = it }, {}, visible.value, "", false) {}
                    panel.feed.ordered.forEach { panel.card(it) }
                }
            }
        }
        try {
            compose.waitUntil(4000) { compose.onAllNodesWithText("恢复").fetchSemanticsNodes().isNotEmpty() }
            if (local) compose.onNodeWithText("仅本地").performClick()
            compose.onNodeWithText("恢复").performClick()
            if (success) compose.runOnIdle { visible.value = mapOf("hub" to tid) }
            compose.onNodeWithText("同步中").assertIsDisplayed()
            compose.onNodeWithText("全部会话").assertIsDisplayed()
            compose.onNode(hasText("全部会话") and hasText("1")).assertExists()
            compose.onNodeWithText("恢复").assertDoesNotExist()
        } finally {
            release.countDown()
        }
        compose.waitUntil(4000) { compose.onAllNodesWithText("同步中").fetchSemanticsNodes().isEmpty() }
        assertEquals("", opened)
        if (local) {
            compose.onNodeWithText("仅本地").assertIsSelected()
            compose.onNodeWithText("小说大纲").assertDoesNotExist()
            compose.onNodeWithText("已同步").performClick()
        }
        if (success) {
            compose.onNodeWithText("恢复").assertDoesNotExist()
            compose.onNodeWithText("小说大纲").performClick()
            assertEquals("hub", opened)
        } else compose.onNodeWithText("恢复").assertIsEnabled()
    }
}
