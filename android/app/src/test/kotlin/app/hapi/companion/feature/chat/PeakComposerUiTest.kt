package app.hapi.companion.feature.chat

import android.app.Application
import app.hapi.companion.feature.chat.attachments.ComposerAttachmentUi
import app.hapi.companion.feature.chat.attachments.ComposerAttachmentStatus
import app.hapi.companion.feature.home.MacRow
import app.hapi.companion.feature.home.MacThread
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import app.hapi.companion.feature.chat.attachments.AttachmentPickerSheet
import app.hapi.companion.feature.chat.composer.ChatComposer
import app.hapi.companion.feature.chat.composer.DictationState
import com.github.takahirom.roborazzi.captureRoboImage
import app.hapi.companion.ui.theme.HapiTheme
import app.hapi.protocol.catalog.CatalogOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-rUS-w378dp-h820dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PeakComposerUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun previewAttachedPhoto() {
        val bytes = java.io.ByteArrayOutputStream().also {
            android.graphics.Bitmap.createBitmap(12, 15, android.graphics.Bitmap.Config.ARGB_8888)
                .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        val item = ComposerAttachmentUi("one", "picture.png", "image/png", bytes.size.toLong(), bytes, ComposerAttachmentStatus.Ready)
        compose.setContent {
            HapiTheme {
                ChatComposer(state = ComposerUiState("", false, false), onTextChange = { _, _, _ -> },
                    onSend = {}, onSendSteer = {}, onAbort = {}, attachments = listOf(item))
            }
        }
        compose.onNodeWithText("picture.png").performClick()
        compose.onNodeWithContentDescription("Close").assertIsDisplayed()
    }

    @Test fun sentPreviewStillOpensAfterReenteringChat() {
        val bytes = java.io.ByteArrayOutputStream().also {
            android.graphics.Bitmap.createBitmap(48, 48, android.graphics.Bitmap.Config.ARGB_8888)
                .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        val image = app.hapi.protocol.chat.ChatAttachment(
            "p", "sent.png", "image/png", bytes.size.toDouble(), "/uploads/sent.png",
            "data:image/png;base64," + java.util.Base64.getEncoder().encodeToString(bytes))
        val visible = androidx.compose.runtime.mutableStateOf(true)
        compose.setContent {
            HapiTheme {
                if (visible.value) app.hapi.companion.feature.chat.blocks.UserTextBlockView(
                    app.hapi.protocol.chat.UserTextBlock("1", "local", 0, null, "message", listOf(image),
                        null, null, null))
            }
        }
        fun awaitPhoto() = compose.waitUntil(5_000) {
            compose.onAllNodesWithContentDescription("sent.png").fetchSemanticsNodes().isNotEmpty()
        }
        awaitPhoto()
        compose.runOnIdle { visible.value = false }
        compose.waitForIdle()
        compose.runOnIdle { visible.value = true }
        awaitPhoto()
        compose.onNodeWithContentDescription("sent.png").performClick()
        compose.onNodeWithContentDescription("Close").assertIsDisplayed()
    }

    @Test fun swipeRevealsDeleteWithoutExecuting() {
        var clicks = 0
        compose.setContent {
            HapiTheme {
                MacRow(MacThread("1", "my thread", "one", true), true, false, false,
                    restore = {}, remove = { clicks++ }, open = {})
            }
        }
        compose.onNodeWithText("恢复").assertDoesNotExist()
        compose.onNodeWithText("my thread").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertEquals(0, clicks)
        compose.onNodeWithText("删除").assertIsDisplayed().performClick()
        assertEquals(1, clicks)
    }

    @Test fun sourceAndToolsShareOneSheet() {
        var picked = ""
        compose.setContent {
            HapiTheme {
                AttachmentPickerSheet(onDismiss = {}, onTakePhoto = { picked = "camera" }, onPickFiles = {},
                    onPickPhotos = {}, onToggleScratch = {}, onSchedule = {})
            }
        }
        compose.onNodeWithText("Photo library").assertIsDisplayed()
        compose.onNodeWithText("Files").assertIsDisplayed()
        compose.onNodeWithText("暂存模式").assertIsDisplayed()
        compose.onNodeWithText("Camera").assertIsDisplayed().performClick()
        assertEquals("camera", picked)
    }

    @Test fun fastIndicatorFollowsTierInLightTheme() = checkFastIndicator(false)

    @Config(qualifiers = "zh-rCN-w360dp-h800dp-xhdpi")
    @Test fun fastIndicatorFollowsTierOnNarrowDarkScreen() = checkFastIndicator(true)

    private fun checkFastIndicator(dark: Boolean) {
        val config = SessionConfigUi(flavor = "codex", active = true, controlledByUser = false,
            permissionMode = "yolo", permissionModes = emptyList(), model = "one",
            modelOptions = listOf(CatalogOption("one", "GPT-6.3-Astra")),
            modelOptionsLoading = false, effort = "xhigh", fastModeAvailable = true,
            effortOptions = listOf("low", "medium", "high", "xhigh").map { CatalogOption(it, it) })
        val current = androidx.compose.runtime.mutableStateOf(config)
        compose.setContent {
            HapiTheme(darkTheme = dark, dynamicColor = false) {
                Box(Modifier.fillMaxWidth().padding(16.dp)) {
                    ChatComposer(state = ComposerUiState("", false, false), onTextChange = { _, _, _ -> },
                        onSend = {}, onSendSteer = {}, onAbort = {}, onAddAttachment = {},
                        dictation = DictationState.Idle,
                        codexControls = { rect ->
                            PeakControls(rect, current.value, {}, {}, {}, {}) {
                                current.value = current.value.copy(serviceTier = it)
                            }
                        })
                }
            }
        }
        val bolt = compose.onNodeWithContentDescription("快速模式已开启", useUnmergedTree = true)
        bolt.assertDoesNotExist()
        compose.runOnIdle { current.value = config.copy(serviceTier = "priority") }
        bolt.assertIsDisplayed()
        val model = compose.onNodeWithText("GPT-6.3-Astra", useUnmergedTree = true)
        val before = model.getUnclippedBoundsInRoot()
        val cache = CodexComposerLabels()
        val id = "gpt-6.3-astra"
        val row = app.hapi.protocol.wire.CodexModelSummary(id, "GPT-6.3-Astra", false, serviceTiers = listOf("fast"))
        cache.resolve("one", id, "xhigh", "priority", true, listOf(row), "yolo")
        val reenter = config.copy(
            permissionMode = null, permissionLoading = true,
            model = id, modelOptions = emptyList(), modelOptionsLoading = true,
            effort = null, effortOptions = null, fastModeAvailable = false,
            composerLabel = cache.resolve("one", id, "xhigh", null, false, null),
        )
        val access = compose.onNodeWithText("完全访问", useUnmergedTree = true)
        val accessBefore = access.getUnclippedBoundsInRoot()
        compose.runOnIdle { current.value = reenter }
        access.assertIsDisplayed()
        assertEquals(accessBefore, access.getUnclippedBoundsInRoot())
        compose.onNodeWithText("默认权限").assertDoesNotExist()
        model.assertIsDisplayed()
        bolt.assertIsDisplayed()
        compose.onNodeWithText("极高").assertIsDisplayed()
        compose.onNodeWithText(id, useUnmergedTree = true).assertDoesNotExist()
        assertEquals(before, model.getUnclippedBoundsInRoot())
        compose.runOnIdle { current.value = config.copy(serviceTier = "priority") }
        assertEquals(before, model.getUnclippedBoundsInRoot())
        assertTrue(bolt.getUnclippedBoundsInRoot().right <= model.getUnclippedBoundsInRoot().left)
        val layout = mutableListOf<TextLayoutResult>()
        model.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layout) }
        assertFalse(layout.single().isLineEllipsized(0))
        compose.onNodeWithText("极高").assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/fast-${if (dark) "dark" else "light"}.png")
        compose.onNodeWithText("GPT-6.3-Astra").performClick()
        compose.onNodeWithContentDescription("关闭快速模式").performClick()
        assertEquals("standard", current.value.serviceTier)
        bolt.assertDoesNotExist()
        compose.onNodeWithContentDescription("开启快速模式").performClick()
        assertEquals("fast", current.value.serviceTier)
        bolt.assertIsDisplayed()
        compose.runOnIdle { current.value = current.value.copy(fastModeAvailable = false) }
        bolt.assertDoesNotExist()
    }

    @Test fun switchModelFromFloatingSlider() {
        val config = SessionConfigUi(flavor = "codex", active = true, controlledByUser = false,
            permissionMode = "yolo", permissionModes = emptyList(), model = "one",
            modelOptions = listOf(CatalogOption("one", "GPT-6.3-Astra"), CatalogOption("two", "Second")),
            modelOptionsLoading = false, effort = "high", fastModeAvailable = true,
            effortOptions = listOf("low", "medium", "high", "xhigh").map { CatalogOption(it, it) })
        var picked: String? = null
        compose.setContent {
            HapiTheme {
                Box(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentAlignment = Alignment.BottomCenter) {
                    ChatComposer(state = ComposerUiState("", false, true), onTextChange = { _, _, _ -> },
                        onSend = {}, onSendSteer = {}, onAbort = {}, onAddAttachment = {},
                        codexControls = { rect -> PeakControls(rect, config, {}, {}, { picked = it }, {}, {}) })
                }
            }
        }
        compose.onNodeWithText("GPT-6.3-Astra").performClick()
        compose.onNodeWithContentDescription("推理强度").assertIsDisplayed()
        compose.onNodeWithText("GPT-6.3-Astra ›").performClick()
        compose.onNodeWithText("Second").performClick()
        assertEquals("two", picked)
        compose.onNodeWithContentDescription("推理强度").assertIsDisplayed()
    }
}
