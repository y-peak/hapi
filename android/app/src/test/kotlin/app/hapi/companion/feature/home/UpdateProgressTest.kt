package app.hapi.companion.feature.home

import android.app.Application
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import app.hapi.companion.ui.theme.HapiTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "zh-rCN-w395dp-h820dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UpdateProgressTest {
    @get:Rule val compose = createComposeRule()

    @Test fun downloadAndVerificationUseOneStatusLine() {
        val percent = mutableIntStateOf(98)
        compose.setContent { HapiTheme { UpdateProgress(percent.intValue) } }
        compose.onNodeWithText("正在更新").assertDoesNotExist()
        compose.onNodeWithText("正在下载").assertIsDisplayed()
        compose.onNodeWithText("98%").assertIsDisplayed()
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo(.98f, 0f..1f))).assertIsDisplayed()
        compose.runOnIdle { percent.intValue = 100 }
        compose.onNodeWithText("正在下载").assertDoesNotExist()
        compose.onNodeWithText("98%").assertDoesNotExist()
        compose.onNodeWithText("正在校验").assertIsDisplayed()
    }
}
