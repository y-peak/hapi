package app.hapi.companion.feature.chat

import android.app.Application
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import app.hapi.companion.ui.theme.HapiTheme
import app.hapi.protocol.catalog.PermissionModes
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "zh-rCN-w360dp-h740dp")
class PeakPermissionsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun onlyPermissionsInLightTheme() = checkPanel(false)
    @Test fun onlyPermissionsInDarkTheme() = checkPanel(true)

    private fun checkPanel(dark: Boolean) {
        var picked = ""
        compose.setContent {
            HapiTheme(darkTheme = dark, dynamicColor = false) {
                SessionConfigSheetContent(
                    config = SessionConfigUi(
                        flavor = "codex", active = true, controlledByUser = false,
                        permissionMode = "read-only", permissionModes = PermissionModes.forFlavor("codex"),
                        model = "gpt-5", modelOptions = emptyList(), modelOptionsLoading = false,
                        effort = "high", effortOptions = emptyList(), fastModeAvailable = true,
                    ),
                    contextUsage = ContextUsageIndicator("90k", "258k", 35, 65),
                    onSetPermissionMode = { picked = it.wireId }, onSetModel = {}, onSetEffort = {},
                )
            }
        }
        compose.onNodeWithText("权限模式").assertIsDisplayed()
        compose.onNodeWithText("快速模式").assertDoesNotExist()
        compose.onNodeWithText("上下文").assertDoesNotExist()
        compose.onNodeWithText("完全访问").assertIsDisplayed()
        compose.onNodeWithText("默认").performClick()
        assertEquals("default", picked)
    }
}
