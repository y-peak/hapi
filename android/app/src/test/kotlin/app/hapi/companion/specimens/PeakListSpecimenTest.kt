package app.hapi.companion.specimens

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import app.hapi.companion.feature.home.FeedTab
import app.hapi.companion.feature.home.FeedTabs
import app.hapi.companion.feature.home.MacRow
import app.hapi.companion.feature.home.MacThread
import app.hapi.companion.feature.home.PeakFeed
import app.hapi.companion.feature.home.PeakHeader
import app.hapi.companion.feature.home.PeakListTokens
import app.hapi.companion.feature.sessions.MacProjectHeader
import app.hapi.companion.ui.theme.Daylight
import app.hapi.companion.ui.theme.HapiTheme
import app.hapi.companion.ui.theme.LocalDaylight
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "zh-rCN-w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PeakListSpecimenTest {
    @get:Rule val compose = createComposeRule()

    @Test fun day() = checkLayout(SpecimenTheme.Light, 1f)

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h675dp-night-xhdpi")
    fun nightLarge() = checkLayout(SpecimenTheme.Dark, 1.4f)

    private fun checkLayout(theme: SpecimenTheme, scale: Float) {
        compose.setContent {
            CompositionLocalProvider(
                LocalDaylight provides Daylight(if (theme.dark) 3f else 12f, .25f),
                LocalDensity provides Density(LocalDensity.current.density, scale),
            ) {
                HapiTheme(darkTheme = theme.dark, dynamicColor = false, natural = true) {
                    Surface(color = MaterialTheme.colorScheme.background) {
                        var expanded by remember { mutableStateOf(true) }
                        Column {
                            PeakHeader("Mac 在线", true, null) {}
                            FeedTabs(PeakFeed(emptyList(), emptyList(), emptyMap(), 1, 1), FeedTab.All) {}
                            Column(Modifier.padding(horizontal = PeakListTokens.pageInset)) {
                                MacProjectHeader("设计评审", 2, expanded) { expanded = !expanded }
                                if (expanded) {
                                    MacRow(MacThread("one", "字体与对齐", "s", true), true, false, false, {}, {}, {})
                                    MacRow(MacThread("two", "第二章 · The Long Way Home", "", false), true, false, false, {}, {}, {})
                                }
                                MacProjectHeader("灵感", 0, true) {}
                            }
                        }
                    }
                }
            }
        }
        compose.onNodeWithText("恢复").assertIsDisplayed()
        compose.captureSpecimen("projects", theme)
        compose.onNodeWithText("设计评审").performClick()
        compose.onNodeWithText("恢复").assertDoesNotExist()
        compose.onNodeWithText("暂无会话").assertIsDisplayed()
        compose.captureSpecimen("collapsed", theme)
        compose.onNodeWithText("设计评审").performClick()
        compose.onNodeWithText("恢复").assertIsDisplayed()
    }
}
