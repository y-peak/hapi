package app.hapi.companion

import android.app.Application
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ChatBackSurfaceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var nav: NavHostController
    private val dispatcher get() = compose.activity.onBackPressedDispatcher
    private var pops = 0
    private lateinit var threadNav: NavHostController
    private var voice by mutableStateOf(false)

    private fun open() {
        compose.setContent {
            nav = rememberNavController()
            val current by nav.currentBackStackEntryAsState()
            NavHost(nav, startDestination = "home") {
                composable("home") { BasicText("Inbox") }
                composable("chat") { entry ->
                    ChatBackSurface(current === entry, { pops++; nav.popBackStack() }) {
                        threadNav = rememberNavController()
                        NavHost(threadNav, startDestination = "thread") {
                            composable("details") { BasicText("Details") }
                            composable("thread") {
                                BackHandler(enabled = voice) { voice = false }
                                var draft by remember { mutableStateOf("Unsent") }
                                Box(Modifier.fillMaxSize().testTag("conversation")) {
                                    BasicTextField(draft, { draft = it })
                                }
                            }
                        }
                    }
                }
            }
        }
        compose.runOnIdle { nav.navigate("chat") }
        compose.waitForIdle()
    }

    private fun drag(edge: Int) {
        fun bounds() = compose.onNodeWithTag("conversation").fetchSemanticsNode().boundsInRoot
        val before = bounds()
        val draft = compose.onNodeWithText("Unsent").fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { dispatcher.dispatchOnBackStarted(BackEventCompat(0f, 0f, 0f, edge)) }
        compose.runOnIdle { dispatcher.dispatchOnBackProgressed(BackEventCompat(200f, 0f, 1f, edge)) }
        compose.mainClock.advanceTimeBy(450)
        assertEquals("Page must not shrink or slide while held", before, bounds())
        assertEquals("Draft must stay stationary", draft, compose.onNodeWithText("Unsent").fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithText("Inbox").assertDoesNotExist()
        compose.onNodeWithText("Unsent").assertExists()
        assertEquals(0, pops)
    }

    @Test fun fullDragThenCancelKeepsChatAndNextCommitPopsOnce() {
        open()
        drag(BackEventCompat.EDGE_LEFT)
        compose.runOnIdle { dispatcher.dispatchOnBackCancelled() }
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithText("Unsent").assertExists()
        drag(BackEventCompat.EDGE_RIGHT)
        compose.runOnIdle { dispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals(1, pops)
        compose.onNodeWithText("Inbox").assertExists()
    }

    @Test fun innerDetailsCloseBeforeConversation() {
        open()
        compose.runOnIdle { threadNav.navigate("details") }
        compose.onNodeWithText("Details").assertExists()
        compose.runOnIdle { dispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.onNodeWithText("Unsent").assertExists()
        assertEquals(0, pops)
    }

    @Test fun innerVoiceHandlerWinsThenButtonBackWorksWithoutDrag() {
        voice = true
        open()
        compose.runOnIdle { dispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals(false, voice)
        assertEquals(0, pops)
        compose.runOnIdle { dispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals(1, pops)
    }
}
