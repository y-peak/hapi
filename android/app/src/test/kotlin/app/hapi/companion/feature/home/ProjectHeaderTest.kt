package app.hapi.companion.feature.home

import android.app.Application
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import app.hapi.companion.feature.sessions.MacProjectHeader
import app.hapi.companion.ui.theme.HapiTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "zh-rCN-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProjectHeaderTest {
    @get:Rule val compose = createComposeRule()

    @Test fun togglesMembersWithoutOpeningAConversation() {
        compose.setContent {
            HapiTheme(dynamicColor = false, darkTheme = false) {
                var expanded by remember { mutableStateOf(true) }
                Column {
                    MacProjectHeader("Peak Remote", 1, expanded) { expanded = !expanded }
                    if (expanded) MacRow(MacThread("tid", "开发", "", false), true, false, false, {}, {}, {})
                    MacProjectHeader("小说", 0, true) { error("Empty header cannot toggle") }
                }
            }
        }
        compose.onNodeWithText("开发").assertIsDisplayed()
        compose.onNodeWithText("Peak Remote").performClick()
        compose.onNodeWithText("开发").assertDoesNotExist()
        compose.onNodeWithText("暂无会话").assertIsDisplayed()
        compose.onNodeWithText("Peak Remote").performClick()
        compose.onNodeWithText("恢复").assertIsDisplayed()
    }

    @Test fun compactRowKeepsRestoreAndTitleAtTheSameHeight() {
        compose.setContent {
            HapiTheme(dynamicColor = false, darkTheme = false) {
                Column {
                    MacRow(MacThread("one", "工作记录", "s", true), true, false, false, {}, {}, {})
                    MacRow(MacThread("two", "服务器与本地环境管理", "", false), true, false, false, {}, {}, {})
                }
            }
        }
        compose.onNodeWithText("工作记录").assertHeightIsEqualTo(56.dp)
        compose.onNodeWithText("服务器与本地环境管理").assertHeightIsEqualTo(56.dp)
        compose.onNodeWithText("恢复").assertIsDisplayed()
    }

    @Test fun largeTypeKeepsThreeDigitCountsOnOneLine() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.6f)) {
                HapiTheme(dynamicColor = false, darkTheme = true) {
                    Column(Modifier.width(344.dp)) {
                        FeedTabs(PeakFeed(emptyList(), emptyList(), emptyMap(), 115, 1), FeedTab.All) {}
                    }
                }
            }
        }
        for (label in listOf("全部会话", "已同步", "仅本地", "116", "115", "1")) {
            val lines = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(label, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(lines) }
            assertEquals(1, lines.single().lineCount)
            val result = lines.single()
            assertFalse(result.hasVisualOverflow, "$label size=${result.size} width=${result.didOverflowWidth} height=${result.didOverflowHeight} bounds=${result.getLineRight(0)} bottom=${result.getLineBottom(0)}")
        }
    }
}
