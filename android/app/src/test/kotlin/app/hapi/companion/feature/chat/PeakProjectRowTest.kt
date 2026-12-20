package app.hapi.companion.feature.chat

import android.app.Application
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import app.hapi.companion.ui.theme.HapiTheme
import app.hapi.companion.ProjectRow
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "zh-rCN-w360dp-h740dp")
class PeakProjectRowTest {
    @get:Rule val compose = createComposeRule()

    @Test fun lightProject() = checkProject(false)
    @Test fun darkSelectedProject() = checkProject(true)

    private fun checkProject(selected: Boolean) {
        var clicks = 0
        val path = "/Volumes/工作区/Apps/Example"
        compose.setContent {
            HapiTheme(darkTheme = selected, dynamicColor = false) {
                ProjectRow("Example", path, selected) { clicks++ }
            }
        }
        compose.onNodeWithText(path).assertDoesNotExist()
        compose.onNodeWithContentDescription("展开项目路径").performClick()
        compose.onNodeWithText(path).assertIsDisplayed()
        compose.onNodeWithContentDescription("收起项目路径").performClick()
        compose.onNodeWithText(path).assertDoesNotExist()
        assertEquals(0, clicks)
        compose.onNodeWithText("Example").performClick()
        assertEquals(1, clicks)
    }
}
