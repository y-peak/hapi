package app.hapi.companion.feature.chat

import android.app.Application
import android.content.ClipboardManager
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ApplicationProvider
import app.hapi.companion.feature.chat.blocks.AgentTextBlockView
import app.hapi.companion.feature.chat.blocks.UserTextBlockView
import app.hapi.companion.ui.markdown.CodeBlock
import app.hapi.companion.ui.markdown.LocalMarkdownLinkHandler
import app.hapi.companion.ui.markdown.MarkdownLinkHandler
import app.hapi.protocol.markdown.HrefDecision
import app.hapi.companion.ui.theme.HapiTheme
import app.hapi.protocol.chat.AgentTextBlock
import app.hapi.protocol.chat.UserTextBlock
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implements
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.GraphicsMode

// Robolectric cannot allocate the floating magnifier's native Surface. Keep
// Compose gesture recognition, range calculation and clipboard writes real.
@Implements(android.widget.Magnifier::class)
class SelectionMagnifierShadow {
    @Implementation fun show(x: Float, y: Float) = Unit
    @Implementation fun show(x: Float, y: Float, windowX: Float, windowY: Float) = Unit
    @Implementation fun dismiss() = Unit
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [SelectionMagnifierShadow::class], application = Application::class, qualifiers = "zh-rCN-w395dp-h820dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MessageSelectionTest {
    @get:Rule val compose = createComposeRule()
    private var copy: (() -> Unit)? = null
    private val toolbar = object : TextToolbar {
        override var status = TextToolbarStatus.Hidden
        override fun hide() { status = TextToolbarStatus.Hidden; copy = null }
        override fun showMenu(
            rect: Rect, onCopyRequested: (() -> Unit)?, onPasteRequested: (() -> Unit)?,
            onCutRequested: (() -> Unit)?, onSelectAllRequested: (() -> Unit)?,
        ) {
            status = TextToolbarStatus.Shown
            copy = onCopyRequested
        }
    }

    private fun show(content: @Composable () -> Unit) {
        compose.setContent {
            HapiTheme(dynamicColor = false) {
                CompositionLocalProvider(LocalTextToolbar provides toolbar, content = content)
            }
        }
    }

    @Composable private fun Reply(text: String) {
        AgentTextBlockView(AgentTextBlock(id = "a", localId = null, createdAt = 0, invokedAt = null,
            model = null, text = text, meta = null))
    }

    private fun position(line: String, offset: Int): Offset {
        val node = compose.onNodeWithText(line, useUnmergedTree = true)
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return node.fetchSemanticsNode().boundsInRoot.topLeft + layouts.first().getBoundingBox(offset).center
    }

    private fun selectWord(line: String, word: String) {
        val point = position(line, line.indexOf(word) + 1)
        compose.onRoot().performTouchInput { longClick(point) }
        assertEquals(word, copySelection())
    }

    private fun copySelection(): String? {
        compose.waitForIdle()
        compose.runOnIdle {
            assertNotNull("No copy action after long press", copy)
            copy!!.invoke()
        }
        compose.waitForIdle()
        val app = ApplicationProvider.getApplicationContext<Application>()
        return app.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()
    }

    private fun drag(start: Offset, end: Offset) {
        compose.onRoot().performTouchInput {
            down(start)
            advanceEventTime(700)
            moveTo(start, 16L)
            moveTo(end, 90L)
            up()
        }
    }

    @Test fun dragAcrossParagraphsKeepsTheLineBreak() {
        show { Reply("before alpha\n\nbeta after") }
        drag(position("before alpha", 9), position("beta after", 2))
        assertEquals("alpha\nbeta", copySelection())
    }

    @Test fun dragAcrossCodeSkipsLanguageAndButtons() {
        show { Reply("before first\n\n```kotlin\nval id = 7\n```\n\nlast after") }
        drag(position("before first", 9), position("last after", 2))
        assertEquals("first\nval id = 7\nlast", copySelection())
    }

    @Test fun selectPartOfChineseMessage() {
        show { Reply("前文。春风吹过山谷。后文。") }
        drag(position("前文。春风吹过山谷。后文。", 4), position("前文。春风吹过山谷。后文。", 8))
        val selected = requireNotNull(copySelection())
        assertTrue(selected, selected.contains("吹过"))
        assertFalse(selected, selected.contains("前文") || selected.contains("后文"))
    }

    @Test fun linkTapOpensButLongPressOnlyCopiesItsLabel() {
        var opens = 0
        val links = object : MarkdownLinkHandler {
            override fun onFilePath(path: String, line: Int?) = Unit
            override fun onSessionReference(sessionId: String) = Unit
            override fun onUrl(url: String, decision: HrefDecision) { opens++ }
        }
        show {
            CompositionLocalProvider(LocalMarkdownLinkHandler provides links) {
                Reply("open [example](https://example.com) now")
            }
        }
        val point = position("open example now", 7)
        compose.onRoot().performTouchInput { click(point) }
        compose.waitForIdle()
        assertEquals(1, opens)
        selectWord("open example now", "example")
        assertEquals(1, opens)
    }

    @Test fun selectionCannotAbsorbTheFollowingReply() {
        show {
            LazyColumn {
                item { Reply("before alpha") }
                item { Reply("second reply") }
            }
        }
        drag(position("before alpha", 9), position("second reply", 5))
        assertEquals("alpha", copySelection())
    }

    @Test fun wordInsideATableIsSelectable() {
        show { Reply("| key | value |\n| --- | --- |\n| 1 | only middle here |") }
        selectWord("only middle here", "middle")
    }

    @Test fun assistantCopiesOnlyTheRenderedWord() {
        show { Reply("第一段\n\n只复制 **target** 这个词。\n\n最后一段") }
        selectWord("只复制 target 这个词。", "target")
    }

    @Test fun userBubbleStillCopiesOnlyTheSelection() {
        val line = "请把 middle 复制出来"
        show { UserTextBlockView(UserTextBlock("u", null, 0, null, line, null, null, null, null)) }
        selectWord(line, "middle")
    }

    @Test fun codeFenceSupportsPartialCopy() {
        show { Reply("示例\n\n```kotlin\nval number = 42\n```") }
        selectWord("val number = 42", "number")
    }

    @Test fun standaloneCodeSupportsPartialCopy() {
        show { CodeBlock("val answer = 42", null) }
        selectWord("val answer = 42", "answer")
    }
}
