package app.hapi.companion.ui.theme

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class NaturalThemeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun nightAppliesToConversationAndShellEvenWithLightSystem() {
        val hour = mutableFloatStateOf(3f)
        var shell = Color.White
        var chat = Color.White
        var codeIsDark = false
        compose.setContent {
            CompositionLocalProvider(LocalDaylight provides Daylight(hour.floatValue, .35f)) {
                HapiTheme(natural = true, darkTheme = false) {
                    val background = MaterialTheme.colorScheme.background
                    NeutralChatSurfaces {
                        val conversation = MaterialTheme.colorScheme.surface
                        val dark = MaterialTheme.hapi.isDark
                        SideEffect { shell = background; chat = conversation; codeIsDark = dark }
                    }
                }
            }
        }
        for (time in listOf(3f, 12f, 21f, 23.99f, 0f, 3f)) {
            compose.runOnIdle { hour.floatValue = time }
            compose.runOnIdle {
                val night = time != 12f
                assertEquals(night, codeIsDark)
                for (canvas in listOf(shell, chat)) {
                    assertTrue("hour $time, $canvas", if (night) canvas.luminance() < .05f else canvas.luminance() > .75f)
                }
            }
        }
    }

    @Test fun lightAndDarkOverridesWin() {
        val dark = androidx.compose.runtime.mutableStateOf(false)
        var surface = Color.White
        compose.setContent {
            CompositionLocalProvider(LocalDaylight provides Daylight(if (!dark.value) 3f else 12f, .2f)) {
                HapiTheme(darkTheme = dark.value) {
                    val color = MaterialTheme.colorScheme.surface
                    SideEffect { surface = color }
                }
            }
        }
        compose.runOnIdle { assertTrue(surface.luminance() > .75f); dark.value = true }
        compose.runOnIdle { assertTrue(surface.luminance() < .05f) }
    }
}
