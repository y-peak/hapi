package app.hapi.companion.feature.home

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import app.hapi.companion.ui.components.drawStarField
import kotlin.test.assertTrue
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import app.hapi.companion.ui.markdown.LocalMarkdownLinkHandler
import app.hapi.companion.ui.markdown.Markdown
import app.hapi.companion.ui.markdown.MarkdownLinkHandler
import app.hapi.companion.ui.theme.HapiTheme
import app.hapi.protocol.markdown.HrefDecision
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "zh-rCN-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PeakInteractionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun starsMoveWithoutCrossingTheTitle() {
        fun sky(seconds: Float): Set<Int> {
            val image = ImageBitmap(660, 152)
            CanvasDrawScope().draw(Density(2f), LayoutDirection.Ltr, Canvas(image), Size(660f, 152f)) {
                drawStarField(seconds, opacity = 1f, compact = false)
            }
            val pixels = image.toPixelMap()
            return buildSet {
                for (y in 0 until 152) for (x in 0 until 660) {
                    if (pixels[x, y].alpha > .05f) add(y * 660 + x)
                }
            }
        }
        val first = sky(0f)
        val second = sky(6f) // Same twinkle phase, different positions.
        assertTrue(first.isNotEmpty() && second.isNotEmpty())
        assertTrue((first + second).all { it % 660 > 200 })
        assertTrue(first.intersect(second).size < first.size / 2)
    }

    @Test fun approvalIsReadableInLightAndDarkThemes() {
        compose.setContent {
            Column {
                HapiTheme(darkTheme = false) { TurnLabel(TurnBadge.Approval) }
                HapiTheme(darkTheme = true) { TurnLabel(TurnBadge.Approval) }
            }
        }
        val badges = compose.onAllNodesWithText("待授权")
        badges.assertCountEquals(2)
        badges[0].assertIsDisplayed()
        badges[1].assertIsDisplayed()
    }

    @Test fun foldedProjectsPrioritizePendingRepliesAndOmitReadStates() {
        val rows = TurnBadge.entries.map { MacThread(it.name, it.label, it.name, true) }
        val feed = HomeFeed(PeakFeed(rows, emptyList(), emptyMap(), rows.size, 0), FeedTab.All, "",
            {}, emptySet(), false, emptyList(), { TurnBadge.valueOf(it.id) }) {}
        assertEquals(TurnBadge.Approval, feed.collapsedBadge(rows.reversed()))
        val rest = rows.filterNot { it.id == TurnBadge.Approval.name }
        assertEquals(TurnBadge.Waiting, feed.collapsedBadge(rest))
        assertEquals(TurnBadge.Running, feed.collapsedBadge(rest.filterNot { it.id == TurnBadge.Waiting.name }))
        assertEquals(null, feed.collapsedBadge(rows.filter { it.id == TurnBadge.New.name }))
    }

    @Test fun hubMenuKeepsActionsAlignedAndDismissesBeforeNavigation() {
        val events = mutableListOf<String>()
        compose.setContent {
            HapiTheme(darkTheme = true) {
                Column(Modifier.width(260.dp)) {
                    HubMenuItems("https://a.test", listOf("https://a.test", "https://b.test"),
                        { events += it }, { events += "pair" }, { events += "settings" },
                        { events += "logout" }, { events += "dismiss" })
                }
            }
        }
        compose.onNodeWithText("a.test").assertIsSelected().performClick()
        compose.onNodeWithText("b.test").assertIsNotSelected().performClick()
        val labels = listOf("配对另一个 Hub", "设置", "退出登录")
        val leftEdges = labels.map { compose.onNodeWithText(it, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.left }
        assertEquals(1, leftEdges.distinct().size)
        labels.forEach { compose.onNodeWithText(it).performClick() }
        assertEquals(listOf("dismiss", "dismiss", "https://b.test", "dismiss", "pair",
            "dismiss", "settings", "dismiss", "logout"), events)
    }

    @Test fun swipeRevealsOnlyOneActionAndClosingDoesNotOpenOrRemove() {
        val events = mutableListOf<String>()
        compose.setContent {
            HapiTheme {
                val revealed = remember { mutableStateOf<String?>(null) }
                Column {
                    listOf("一", "二").forEach { title ->
                        MacRow(MacThread(title, title, "s$title", true), true, false, false,
                            {}, { events += "remove" }, { events += title }, revealedThread = revealed)
                    }
                }
            }
        }
        compose.onNodeWithText("一").performTouchInput { swipeLeft() }
        compose.onNodeWithText("删除").assertIsDisplayed()
        compose.onNodeWithText("二").performTouchInput { swipeLeft() }
        compose.onAllNodesWithText("删除").assertCountEquals(1)
        compose.onNodeWithText("二").performTouchInput { swipeRight() }
        compose.onNodeWithText("删除").assertDoesNotExist()
        compose.onNodeWithText("一").performClick()
        assertEquals(listOf("一"), events)
    }

    @Test fun updateStripSeparatesVerifyingFromReady() {
        val state = mutableStateOf(42 to false)
        var minimized = 0
        compose.setContent {
            HapiTheme { UpdateStrip(state.value.first, state.value.second) { minimized++ } }
        }
        compose.onNodeWithText("42%").performClick()
        assertEquals(1, minimized)
        compose.runOnIdle { state.value = 100 to false }
        compose.onNodeWithText("正在校验").assertIsDisplayed()
        compose.onNodeWithText("100%").assertDoesNotExist()
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertExists()
        compose.runOnIdle { state.value = 100 to true }
        compose.onNodeWithText("校验通过").assertIsDisplayed()
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertDoesNotExist()
    }

    @Test fun onlyStandaloneWorkspaceLinksUseTheFileCard() {
        val opened = mutableListOf<String>()
        val handler = object : MarkdownLinkHandler {
            override fun onFilePath(path: String, line: Int?) { opened += path }
            override fun onSessionReference(sessionId: String) = error("Unexpected session")
            override fun onUrl(url: String, decision: HrefDecision) = error("Unexpected URL")
        }
        compose.setContent {
            HapiTheme {
                CompositionLocalProvider(LocalMarkdownLinkHandler provides handler) {
                    Markdown("**[设计稿](localdocs/design.html)**\n\n参见 [其他](other.html)\n\n" +
                        "[外部](https://example.test/demo.html)\n\n[绝对路径](/tmp/demo.html)", answer = true)
                }
            }
        }
        compose.onAllNodesWithText("HTML · 文件").assertCountEquals(1)
        compose.onNodeWithText("设计稿").performClick()
        assertEquals(listOf("localdocs/design.html"), opened)
    }
}
