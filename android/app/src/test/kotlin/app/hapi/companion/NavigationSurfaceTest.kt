package app.hapi.companion

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.hapi.companion.ui.theme.Daylight
import app.hapi.companion.ui.theme.HapiTheme
import app.hapi.companion.ui.theme.LocalDaylight
import app.hapi.companion.ui.theme.NeutralChatSurfaces
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "notnight")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NavigationSurfaceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun naturalNightOnLightSystemNeverExposesTheWindow() =
        checkNavigation(hour = 3.6f, window = Color.White)

    @Test fun daylightOnBlackWindowNeverFlashesDark() =
        checkNavigation(hour = 12f, window = Color.Black)

    @Test fun oledNeverExposesALightWindow() =
        checkNavigation(hour = 12f, window = Color.White, oled = true)

    private fun checkNavigation(hour: Float, window: Color, oled: Boolean = false) {
        compose.mainClock.autoAdvance = false
        lateinit var root: View
        lateinit var nav: NavHostController
        lateinit var chat: NavHostController
        var homeColor = 0
        var chatColor = 0
        compose.setContent {
            root = LocalView.current
            nav = rememberNavController()
            // Place a contrasting window behind the same hosts used by both navigation levels.
            Box(Modifier.fillMaxSize().background(window)) {
                CompositionLocalProvider(LocalDaylight provides Daylight(hour, .4f)) {
                    HapiTheme(natural = !oled, darkTheme = oled, oled = oled, dynamicColor = false) {
                        homeColor = MaterialTheme.colorScheme.background.toArgb()
                        PeakNavHost(nav, "home") {
                            composable("home") {
                                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
                            }
                            composable("chat") {
                                NeutralChatSurfaces {
                                    chatColor = MaterialTheme.colorScheme.background.toArgb()
                                    chat = rememberNavController()
                                    PeakNavHost(chat, "thread") {
                                        composable("thread") {
                                            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
                                        }
                                        composable("inspector") { /* Waiting for inspection data. */ }
                                    }
                                }
                            }
                            composable("loading") { /* Waiting for a Hub binding. */ }
                        }
                    }
                }
            }
        }
        val bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        fun pixel() = compose.runOnIdle {
            bitmap.eraseColor(window.toArgb())
            val canvas = Canvas(bitmap)
            canvas.translate(-root.width / 2f, -root.height / 2f)
            root.draw(canvas)
            bitmap.getPixel(0, 0)
        }
        compose.mainClock.advanceTimeBy(800)
        assertTrue(homeColor != window.toArgb())
        assertEquals(homeColor, pixel())

        fun checkFrames(name: String, change: () -> Unit) {
            compose.runOnIdle(change)
            val pixels = List(48) {
                compose.mainClock.advanceTimeByFrame()
                pixel()
            }
            val unexpected = pixels.filter { it != homeColor && it != chatColor }
                .maxByOrNull { android.graphics.Color.red(it) }
            assertTrue(
                "$name exposed #${unexpected?.toUInt()?.toString(16)} between " +
                    "#${homeColor.toUInt().toString(16)} and #${chatColor.toUInt().toString(16)}",
                unexpected == null,
            )
        }
        checkFrames("open chat") { nav.navigate("chat") }
        assertEquals(chatColor, pixel())
        checkFrames("open inspector") { chat.navigate("inspector") }
        assertEquals(chatColor, pixel())
        checkFrames("close inspector") { chat.popBackStack() }
        checkFrames("return to list") { nav.popBackStack() }
        assertEquals(homeColor, pixel())
        checkFrames("loading") { nav.navigate("loading") }
        assertEquals(homeColor, pixel())
    }
}
