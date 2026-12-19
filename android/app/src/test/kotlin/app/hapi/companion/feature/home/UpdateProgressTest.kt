package app.hapi.companion.feature.home

import android.app.Application
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.test.assertTrue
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

    @Test fun sweepNeverPaintsOutsideTheFilledCapsule() {
        for (fraction in listOf(0f, .05f, .5f, .98f, 1f)) {
            for (phase in listOf(0f, .5f, 1f)) {
                val bitmap = ImageBitmap(300, 24)
                CanvasDrawScope().draw(Density(2f), LayoutDirection.Ltr, Canvas(bitmap), Size(300f, 24f)) {
                    drawSweep(fraction, phase, SolidColor(Color.Blue))
                }
                val pixels = bitmap.toPixelMap()
                val end = (300 * fraction).toInt()
                for (y in 0..23) {
                    for (x in end until 300) assertTrue(pixels[x, y].alpha == 0f)
                }
                if (end == 0) continue
                for (x in listOf(0, end - 1)) {
                    for (y in listOf(0, 23)) {
                        assertTrue(pixels[x, y].alpha < .01f, "corner at $x,$y, fraction $fraction, phase $phase")
                    }
                }
                assertTrue(pixels[end / 2, 12].alpha > .99f)
                if (phase == 1f) assertTrue(pixels[end - 2, 12].red > .75f)
            }
        }
    }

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
