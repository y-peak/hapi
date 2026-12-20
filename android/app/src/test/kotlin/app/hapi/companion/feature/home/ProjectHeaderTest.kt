package app.hapi.companion.feature.home

import android.app.Application
import androidx.compose.runtime.*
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
                androidx.compose.foundation.layout.Column {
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
}
