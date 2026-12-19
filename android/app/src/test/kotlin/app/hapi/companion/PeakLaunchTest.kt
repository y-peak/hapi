package app.hapi.companion

import android.app.Application
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import app.hapi.companion.ui.theme.HapiTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PeakLaunchTest {
    @get:Rule val compose = createComposeRule()

    private fun open(cold: Boolean, ready: Boolean) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            HapiTheme(dynamicColor = false) {
                PeakLaunch(cold) {
                    val signal = LocalFirstScreen.current
                    if (ready) SideEffect { signal?.complete(Unit) }
                    Text("Session list")
                }
            }
        }
    }

    @Test fun coldWindowRevealsPreparedList() {
        open(true, true)
        compose.onNodeWithTag("peak-launch").assertExists()
        compose.mainClock.advanceTimeBy(900)
        compose.onNodeWithTag("peak-launch").assertDoesNotExist()
        compose.onNodeWithText("Session list").assertExists()
    }

    @Test fun noIntroOnWarmReturn() {
        open(false, false)
        compose.onNodeWithTag("peak-launch").assertDoesNotExist()
        compose.onNodeWithText("Session list").assertExists()
    }

    @Test fun offlineDoesNotTrapTheUserBehindAnAnimation() {
        open(true, false)
        compose.mainClock.advanceTimeBy(820)
        compose.onNodeWithTag("peak-launch").assertExists()
        compose.mainClock.advanceTimeBy(1100)
        compose.onNodeWithTag("peak-launch").assertDoesNotExist()
    }
}
