package app.hapi.companion.feature.chat.preview

import android.app.Application
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import app.hapi.companion.ui.theme.HapiTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import com.github.takahirom.roborazzi.captureRoboImage

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "zh-rCN-w378dp-h820dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PreviewTest {
    @get:Rule val compose = createComposeRule()
    @Test fun linksAndMarkers() {
        val path = "/Users/me/.codex/visualizations/方案 A.html"
        val raw = "已完成\n[打开方案](" + path.replace(" ", "%20") + ")\n\uE200visualize\uE202{\"path\":\"$path\"}\uE201\n下一行"
        val parts = previewParts(raw)
        assertEquals(listOf(path), parts.mapNotNull { it.page?.path })
        assertEquals(listOf("已完成", "下一行"), parts.mapNotNull { it.text })
        assertEquals("a.html", previewParts("a.html").single().page?.path)
        assertEquals(null, previewParts("[地址](https://example.test/view.html)").single().page)
        assertEquals(null, previewParts("```kotlin\n[说明](a.html)\n```").single().page)
        assertEquals(null, localHtml("../a.html"))
        assertEquals(null, localHtml("file://server/x.html"))
    }
    @Test fun inlineDocument() {
        val page = "<!DOCTYPE html><html><body>演示</body></html>"
        assertEquals(page, previewParts("```html\n$page\n```").single().page?.source)
        assertEquals(page, previewParts(page).single().page?.source)
        assertEquals(null, previewParts("```html\n<div>片段</div>\n```").single().page)
    }
    @Test fun missingImageRetriesAndSurvivesScroll() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val loader = coil.ImageLoader.Builder(context)
            .dispatcher(kotlinx.coroutines.Dispatchers.Main.immediate)
            .components {
                add(coil.fetch.Fetcher.Factory<okhttp3.HttpUrl> { _, _, _ ->
                    coil.fetch.Fetcher { throw java.io.IOException("missing") }
                })
            }.build()
        val output = java.io.ByteArrayOutputStream()
        android.graphics.Bitmap.createBitmap(32, 32, android.graphics.Bitmap.Config.ARGB_8888)
            .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output)
        val encoded = java.util.Base64.getEncoder().encodeToString(output.toByteArray())
        val visible = androidx.compose.runtime.mutableStateOf(true)
        val count = java.util.concurrent.atomic.AtomicInteger()
        val media = app.hapi.companion.feature.chat.ChatMedia(loader, { "https://fixture.invalid/a" },
            preview = { _, _, _ ->
                if (count.incrementAndGet() == 1) """{"ok":false}"""
                else """{"ok":true,"body":"$encoded","changed":true}"""
            })
        val block = app.hapi.protocol.chat.GeneratedImageBlock("a", null, 1, null,
            "a".repeat(64), "mock.png", "image/png", null, meta = null)
        compose.setContent {
            HapiTheme {
                androidx.compose.runtime.CompositionLocalProvider(app.hapi.companion.feature.chat.LocalChatMedia provides media) {
                    if (visible.value) app.hapi.companion.feature.chat.blocks.GeneratedImageBlockView(block)
                }
            }
        }
        compose.waitUntil(5000) { compose.onAllNodesWithText("重试").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("重试").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("原文件已更新", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { visible.value = false }
        compose.waitForIdle()
        compose.runOnIdle { visible.value = true }
        compose.onNodeWithContentDescription("mock.png").assertIsDisplayed()
        assertEquals(2, count.get())
        loader.shutdown()
    }

    @Test fun visibleTransferShowsRealProgressThenAnActionablePrivateFailure() {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        compose.setContent {
            HapiTheme(darkTheme = true) {
                PreviewDialog(Page("示例", "demo.html"), { _, _, progress ->
                    progress(23L, 100L)
                    gate.await()
                    """{"ok":false,"reason":"missing"}"""
                }) {}
            }
        }
        compose.waitUntil(5000) { compose.onAllNodesWithText("23%", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/preview-download.png")
        gate.complete(Unit)
        compose.waitUntil(5000) { compose.onAllNodesWithText("原文件", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("重试").assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/preview-missing.png")
    }

    @Test fun isolatedResources() {
        val client = PageClient(Document("<html></html>", mapOf("你好.png" to Asset("image/png", byteArrayOf(42)))))
        val origin = "https://" + client.host
        fun response(uri: String, main: Boolean = false) = client.response(android.net.Uri.parse(uri), main)
        assertEquals(200, response("$origin/index.html", true).statusCode)
        assertEquals(42, response("$origin/%E4%BD%A0%E5%A5%BD.png?v=1").data.read())
        assertEquals(404, response("https://other.invalid/你好.png").statusCode)
        assertEquals(404, response("file:///sdcard/你好.png").statusCode)
        assertEquals(404, response("$origin/index.html").statusCode)
        assertEquals(404, response("$origin/你好.png", true).statusCode)
    }

    @Test fun chatPreservesSourceAndOpensLocalCard() {
        val text = "初稿完成。\n\n[设计稿](/tmp/方案.html)"
        val block = app.hapi.protocol.chat.AgentTextBlock("item", null, 0, null, text = text, meta = null)
        var opened: Page? = null
        val media = app.hapi.companion.feature.chat.ChatMedia(null, { null }, openPage = { opened = it })
        compose.setContent {
            HapiTheme {
                androidx.compose.runtime.CompositionLocalProvider(app.hapi.companion.feature.chat.LocalChatMedia provides media) {
                    app.hapi.companion.feature.chat.blocks.AgentTextBlockView(block)
                }
            }
        }
        compose.onNodeWithText("设计稿").performClick()
        assertEquals("/tmp/方案.html", opened?.path)
        assertEquals(text, block.text)
    }

    @Test fun reloadKeepsExistingPageOnlyForTemporaryFailures() {
        val count = java.util.concurrent.atomic.AtomicInteger()
        compose.setContent {
            HapiTheme {
                PreviewDialog(Page("测试", "index.html"), { _, _, _ ->
                    when (count.incrementAndGet()) {
                        2 -> throw java.io.IOException("offline")
                        3 -> throw app.hapi.data.api.ApiError(403)
                        else -> """{"ok":true,"html":"<html>原稿</html>","assets":[]}"""
                    }
                }) {}
            }
        }
        fun waitFor(text: String) = compose.waitUntil(4000) {
            compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        waitFor("源码")
        compose.onNodeWithText("源码").performClick()
        compose.onNodeWithContentDescription("重新加载").performClick()
        waitFor("刷新失败")
        compose.onNodeWithText("原稿", substring = true).assertExists()
        compose.onNodeWithContentDescription("重新加载").performClick()
        waitFor("请使用 Hub 主账号")
        compose.onNodeWithText("原稿", substring = true).assertDoesNotExist()
    }

    @Test fun fetchAndRenderSource() {
        val doc = kotlinx.coroutines.runBlocking {
            readPage(Page("mock", "index.html")) { _, _, _ ->
                """{"ok":true,"html":"<html>预览</html>","assets":[{"path":"a.js","mime":"application/javascript","body":"YWJj"}]}"""
            }
        }
        assertEquals("abc", doc.assets.getValue("a.js").bytes.decodeToString())
    }

    private fun card(dark: Boolean) {
        var opened = false
        compose.setContent {
            HapiTheme(darkTheme = dark, dynamicColor = false) {
                PreviewCard(Page("运行监控设计稿", path = "监控.html")) { opened = true }
            }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/preview-$dark.png")
        compose.onNodeWithText("运行监控设计稿").performClick()
        assertTrue(opened)
    }
    @Test fun dayCard() = card(false)
    @Test fun nightCard() = card(true)
}
