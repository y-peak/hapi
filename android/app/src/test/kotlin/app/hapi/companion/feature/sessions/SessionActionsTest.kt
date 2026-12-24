package app.hapi.companion.feature.sessions

import android.app.Application
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import app.hapi.companion.feature.home.UpdateStrip
import app.hapi.companion.ui.theme.HapiTheme
import com.github.takahirom.roborazzi.captureRoboImage
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "zh-rCN-w378dp-h820dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SessionActionsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun light() = checkOverlay(false)
    @Test fun dark() = checkOverlay(true)

    private fun checkOverlay(dark: Boolean) {
        var opened = -1
        var created = 0
        val updating = mutableStateOf(false)
        compose.setContent {
            HapiTheme(darkTheme = dark, dynamicColor = false) {
                Surface {
                    Box(Modifier.size(320.dp, 320.dp).testTag("viewport")) {
                        LazyColumn(Modifier.fillMaxSize().testTag("list"),
                            contentPadding = PaddingValues(bottom = sessionActionsClearance)) {
                            items(20) { index ->
                                Row(Modifier.fillMaxWidth().height(64.dp).clickable { opened = index }
                                    .padding(horizontal = 20.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Text("会话 $index")
                                    Text("状态 $index")
                                }
                            }
                        }
                        SessionActions({ created++ }) {
                            if (updating.value) UpdateStrip(48, false, Modifier.weight(1f)) { updating.value = false }
                        }
                    }
                }
            }
        }
        val viewport = compose.onNodeWithTag("viewport")
        val fab = compose.onNodeWithContentDescription("新建会话")
        val initial = fab.getUnclippedBoundsInRoot()
        viewport.captureRoboImage("build/outputs/roborazzi/fab-$dark.png")
        viewport.performTouchInput { click(Offset(centerX, height * .9f)) }
        assertEquals(4, opened)
        fab.performTouchInput { click() }
        assertEquals(1, created)
        compose.runOnIdle { updating.value = true }
        assertEquals(initial, fab.getUnclippedBoundsInRoot())
        viewport.captureRoboImage("build/outputs/roborazzi/fab-update-$dark.png")
        viewport.performTouchInput { click(Offset(centerX, height * .9f)) }
        compose.runOnIdle { assertTrue(!updating.value) }
        viewport.performTouchInput { swipeUp(startY = height * .9f, endY = height * .1f) }
        compose.onNodeWithText("会话 0").assertIsNotDisplayed()
        compose.onNodeWithTag("list").performScrollToIndex(19)
        assertTrue(compose.onNodeWithText("会话 19").getUnclippedBoundsInRoot().bottom < initial.top)
        assertEquals(initial, fab.getUnclippedBoundsInRoot())
    }
}
