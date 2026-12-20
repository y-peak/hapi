package app.hapi.companion.feature.home

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import app.hapi.companion.ui.theme.HapiTheme
import app.hapi.companion.feature.sessions.SessionRowUi
import app.hapi.protocol.wire.SessionSummary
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

    @Test fun homeRetainsChosenTabUntilNewHubLifetime() {
        val selection = mutableStateOf(HomeTabSelection())
        val home = mutableStateOf(true)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).code(200).message("OK").protocol(Protocol.HTTP_1_1)
                .body("""{"online":true,"threads":[]}""".toResponseBody()).build()
        }.build()
        val api = HapiApi("https://fixture.invalid", client)
        compose.setContent {
            HapiTheme {
                if (home.value) Column {
                    PeakPanel(api, {}, {}, emptyMap(), "", false, selection = selection.value) {}
                }
            }
        }
        compose.onNodeWithText("全部", substring = true).assertIsSelected()
        for (label in listOf("已同步", "仅本地")) {
            compose.onNodeWithText(label).performClick()
            compose.runOnIdle { home.value = false }
            compose.onNodeWithText(label).assertDoesNotExist()
            compose.runOnIdle { home.value = true }
            compose.onNodeWithText(label).assertIsSelected()
        }
        compose.runOnIdle { selection.value = HomeTabSelection() }
        compose.onNodeWithText("全部", substring = true).assertIsSelected()
    }

    @Test fun suppressOnlyEarlyEchoOfExactThread() {
        val old = MacThread(tid, "同名", "old", false)
        val visible = mapOf("old" to tid, "echo" to tid, "other" to "other-thread", "no-id" to null)
        assertEquals(setOf("echo"), restoringCopies(old, visible))
        assertEquals(emptySet(), restoringCopies(null, visible))
    }

    @Test fun sameCardTracksCompletionAndReadReceiptWithoutLosingItsOpenAction() {
        val running = SessionSummary(id = "hub", active = true, thinking = true, contentRevision = 7)
        val row = mutableStateOf(SessionRowUi(running, "同名", null, null, "codex", unread = true))
        var opened = ""
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = if (request.url.encodedPath == "/api/peak/status")
                """{"online":true,"threads":[{"id":"$tid","title":"同名","sid":"hub","active":true}]}"""
            else """{"states":{"hub":{"status":"completed"}}}"""
            Response.Builder().request(request).code(200).message("OK").protocol(Protocol.HTTP_1_1)
                .body(body.toResponseBody()).build()
        }.build()
        val api = HapiApi("https://fixture.invalid", client)
        compose.setContent {
            HapiTheme {
                Column {
                    val panel = PeakPanel(api, { opened = it }, {}, mapOf("hub" to tid), "", false,
                        sessions = mapOf("hub" to row.value)) {}
                    panel.feed.ordered.forEach { panel.card(it) }
                }
            }
        }
        compose.waitUntil(4000) { compose.onAllNodesWithText("进行中").fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { row.value = row.value.copy(summary = running.copy(thinking = false)) }
        compose.onNodeWithText("已完成").assertIsDisplayed()
        compose.onNodeWithText("同名").performClick()
        assertEquals("hub", opened)
        compose.onNodeWithText("已完成").assertExists()
        compose.runOnIdle { row.value = row.value.copy(unread = false) }
        compose.onNodeWithText("同名").assertIsDisplayed()
        compose.onNodeWithText("已查看").assertDoesNotExist()
        compose.onNodeWithText("已完成").assertDoesNotExist()
        compose.runOnIdle {
            row.value = row.value.copy(summary = row.value.summary.copy(contentRevision = 8), unread = true)
        }
        compose.onNodeWithText("已完成").assertIsDisplayed()
    }

    @Test fun restoreFinishesInListAndOpensOnlyOnTap() = exercise(true)
    @Test fun localTabStaysSelectedAfterSync() = exercise(true, local = true)
    @Test fun failureReturnsToRestoreButton() = exercise(false)

    @Test fun repairRequiresConfirmationAndOpensOnlyTheNewBinding() = exercise(true, repair = true)

    private fun exercise(success: Boolean, local: Boolean = false, repair: Boolean = false) {
        val old = "10000000-1111-2222-3333-444444444444"
        val button = if (repair) "修复连接" else "恢复"
        val release = CountDownLatch(1)
        val visible = mutableStateOf<Map<String, String?>>(emptyMap())
        var opened = ""
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val json = when (request.url.encodedPath) {
                "/api/peak/status" -> {
                    val binding = if (success && release.count == 0L) ""","sid":"hub","active":true"""
                        else if (repair) ""","sid":"$old","active":false,"frozen":true""" else ""
                    """{"online":true,"threads":[{"id":"$tid","title":"小说大纲"$binding}]}"""
                }
                "/api/peak/repair/$tid" -> {
                    check(repair)
                    val buffer = okio.Buffer()
                    request.body!!.writeTo(buffer)
                    check(buffer.readUtf8() == """{"sid":"$old"}""")
                    check(release.await(8, TimeUnit.SECONDS))
                    """{"ok":true,"sid":"hub"}"""
                }
                "/api/peak/restore/$tid" -> {
                    check(!repair)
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
            compose.waitUntil(4000) { compose.onAllNodesWithText(button).fetchSemanticsNodes().isNotEmpty() }
            if (local) compose.onNodeWithText("仅本地").performClick()
            if (repair) {
                compose.onNodeWithText("小说大纲").performClick()
                compose.onNodeWithText("取消").performClick()
                assertEquals("", opened)
            }
            compose.onNodeWithText(button).performClick()
            if (repair) compose.onNodeWithText("重新连接").performClick()
            if (success) compose.runOnIdle { visible.value = mapOf("hub" to tid) }
            compose.onNodeWithText("同步中").assertIsDisplayed()
            compose.onNodeWithText("全部会话").assertIsDisplayed()
            compose.onNode(hasText("全部会话") and hasText("1")).assertExists()
            compose.onNodeWithText(button).assertDoesNotExist()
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
            compose.onNodeWithText(button).assertDoesNotExist()
            compose.onNodeWithText("小说大纲").performClick()
            assertEquals("hub", opened)
        } else compose.onNodeWithText("恢复").assertIsEnabled()
    }
}
