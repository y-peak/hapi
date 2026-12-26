package app.hapi.companion.feature.remote

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import app.hapi.companion.feature.home.HomeTopBar
import app.hapi.companion.ui.theme.HapiTheme
import app.hapi.data.api.HapiApi
import com.github.takahirom.roborazzi.captureRoboImage
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "zh-rCN-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RemotePageTest {
    @get:Rule val compose = createComposeRule()
    private val origin = "https://hub.invalid"
    private val calls = CopyOnWriteArrayList<String>()
    private val status = """{"online":true,"threads":[
        {"title":"安卓开发","sid":"sample","active":true},
        {"title":"旧副本","sid":"old","active":true,"frozen":true},
        {"title":"仅本机"}]}"""
    private val api = HapiApi(origin, OkHttpClient.Builder().addInterceptor {
        val path = it.request().url.encodedPath
        calls.add(path)
        val json = when (path) {
            "/api/peak/status" -> status
            "/api/peak/desktop" -> """{"online":false}"""
            else -> """{"ok":true}"""
        }
        Response.Builder().request(it.request()).protocol(Protocol.HTTP_1_1).code(200)
            .message("ok").body(json.toResponseBody()).build()
    }.build())

    @Test fun lockedAndPermissionStatesExplainTheNextStep() {
        var reason by mutableStateOf("locked")
        var dark by mutableStateOf(false)
        val mock = HapiApi(origin, OkHttpClient.Builder().addInterceptor { chain ->
            val data = """{"ok":true,"online":false,"reason":"$reason"}"""
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200)
                .message("ok").body(data.toResponseBody()).build()
        }.build())
        compose.setContent {
            HapiTheme(darkTheme = dark) {
                androidx.compose.material3.Surface { RemotePage(mock) }
            }
        }
        compose.waitUntil(5000) { compose.onAllNodesWithText("Mac 已锁屏").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("解锁 Mac", substring = true).assertIsDisplayed()
        compose.onNodeWithText("限时只读查看", substring = true).assertDoesNotExist()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/remote-locked.png")
        compose.runOnIdle { reason = "permission"; dark = true }
        compose.onNodeWithText("连接").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("Mac 需要录屏权限").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("屏幕与系统音频录制", substring = true).assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/remote-permission.png")
    }

    @Test fun remoteOnlyTargetsActiveCopies() {
        assertEquals(listOf(Destination("sample", "安卓开发")), destinations(JSONObject(status)))
        assertTrue(destinations(JSONObject(status).put("online", false)).isEmpty())
    }

    @Test fun remoteTabAndVoiceGuard() {
        var dark by mutableStateOf(false)
        compose.setContent {
            var remote by remember { mutableStateOf(false) }
            HapiTheme(darkTheme = dark) {
                androidx.compose.material3.Surface {
                    Column {
                        HomeTopBar(activeHubUrl = origin, pairedHubs = listOf(origin), hasActiveFilters = false,
                            searchExpanded = false, searchQuery = "", onOpenSearch = {}, onSearchQueryChange = {},
                            onCloseSearch = {}, onOpenFilters = {}, onSwitchHub = {}, onPairAnotherHub = {},
                            onOpenSettings = null, remote = remote, onTab = { remote = it }, onSignOut = {})
                        if (remote) RemotePage(api)
                    }
                }
            }
        }
        compose.onNodeWithText("远控").performClick()
        compose.onNodeWithText("连接 Mac 主屏幕").assertIsDisplayed()
        compose.onNodeWithText("8 位连接码").assertDoesNotExist()
        compose.onNodeWithText("确认发送").assertIsNotEnabled()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/remote-light.png")
        compose.runOnIdle { dark = true }
        compose.onNodeWithText("控制 Mac").performClick()
        compose.onNodeWithText("确认操作").assertIsNotEnabled()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/remote-dark.png")
        compose.onNodeWithText("发给 Codex").performClick()
        compose.waitUntil(5000) { "/api/peak/status" in calls }
        compose.onNodeWithText("选择已连接的会话", substring = true).performClick()
        compose.onNodeWithText("安卓开发").performClick()
        compose.onNodeWithText("描述要开发的功能…").performTextInput("这个草稿不应自动发出")
        compose.onNodeWithText("确认发送").assertIsEnabled()
        compose.onNodeWithText("控制 Mac").performClick()
        compose.onNodeWithText("这个草稿不应自动发出").assertDoesNotExist()
        compose.onNodeWithText("发给 Codex").performClick()
        compose.onNodeWithText("这个草稿不应自动发出").assertExists()
        assertTrue(calls.none { it.endsWith("messages") })
        compose.onNodeWithText("确认发送").performClick()
        compose.waitUntil(5000) { "/api/sessions/sample/messages" in calls }
        compose.onNodeWithText("会话").performClick()
        compose.onNodeWithText("连接 Mac 主屏幕").assertDoesNotExist()
    }
    @Test fun directFramesNeedDecodeAndResumeRelayOnStall() {
        val bitmap = android.graphics.Bitmap.createBitmap(24, 24, android.graphics.Bitmap.Config.ARGB_8888)
        val buffer = java.io.ByteArrayOutputStream()
        bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, buffer)
        val encoded = android.util.Base64.encodeToString(buffer.toByteArray(), android.util.Base64.NO_WRAP)
        val reads = CopyOnWriteArrayList<Boolean>()
        val mock = HapiApi(origin, OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val out = okio.Buffer()
            req.body?.writeTo(out)
            val obj = JSONObject(out.readUtf8())
            val response = JSONObject().put("ok",true).put("online",true).put("share","demo")
            if (obj.optString("op") == "read") {
                val direct = obj.optBoolean("direct")
                reads.add(direct)
                response.put("control",true)
                if (!direct) response.put("image",encoded).put("frame","relay")
                else response.put("reference","peer").put("offerKey", obj.getString("offerKey"))
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("ok")
                .body(response.toString().toResponseBody()).build()
        }.build())
        lateinit var link: RemoteLink
        compose.setContent {
            val scope = rememberCoroutineScope()
            link = remember { RemoteLink(mock, scope, RecentShare()) }
            LaunchedEffect(Unit) { link.resume() }
        }
        compose.waitUntil(5000) { link.frame?.id == "relay" }
        compose.runOnIdle { link.directVideo("{}") }
        compose.waitUntil(3000) { reads.size >= 2 }
        assertFalse(reads.contains(true))
        compose.runOnIdle {
            link.directVideo(JSONObject().put("width",640).put("height",360).put("route","p2p").toString())
            assertNull(link.frame?.image)
            assertFalse(link.control)
        }
        compose.waitUntil(5000) { reads.contains(true) && link.frame?.id == "peer" && link.control }
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(1600))
        compose.waitUntil(5000) { reads.last() == false && link.frame?.id == "relay" }
        compose.runOnIdle { link.disconnect() }
        assertNull(link.frame)
        assertFalse(link.direct)
    }

    @Test fun relayRequiresRenderedFrameAndCurrentView() {
        val id = "f".repeat(32)
        val mock = HapiApi(origin, OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val buf = okio.Buffer()
            request.body?.writeTo(buf)
            val obj = JSONObject(buf.readUtf8())
            val response = JSONObject().put("ok",true).put("online",true).put("share","demo")
            if (obj.optString("op") == "read" && obj.optBoolean("avc") && obj.optString("window").isEmpty()) {
                assertTrue(obj.getBoolean("stream"))
                response.put("control",true).put("stream",true)
            } else if (obj.optString("op") == "video") {
                assertEquals("/api/peak/desktop/video", request.url.encodedPath)
                val wire = okio.Buffer()
                if (obj.optString("afterVideo").isEmpty()) {
                    response.put("relayKey", obj.getString("relayKey"))
                    response.put("video",org.json.JSONArray().put(JSONObject().put("id",id)))
                    val bytes = response.toString().toByteArray()
                    wire.writeInt(bytes.size).write(bytes)
                }
                return@addInterceptor Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(200).message("ok").body(wire.writeInt(0).readByteArray().toResponseBody()).build()
            } else if (obj.optString("op") == "read") response.put("window",obj.optString("window"))
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("ok")
                .body(response.toString().toResponseBody()).build()
        }.build())
        lateinit var link: RemoteLink
        val received = CopyOnWriteArrayList<String>()
        compose.setContent {
            val scope = rememberCoroutineScope()
            link = remember { RemoteLink(mock, scope, RecentShare()) }
            LaunchedEffect(Unit) { link.resume() }
        }
        compose.waitUntil(5000) { link.connected }
        val previous = link.offerKey
        compose.runOnIdle {
            link.renderVideo = { received.add(it) }
            link.allowRelay(true)
        }
        compose.waitUntil(3000) { received.isNotEmpty() }
        val frame = JSONObject().put("width",640).put("height",360)
        compose.runOnIdle {
            link.relayedVideo(frame.put("id","unknown").toString())
            assertNull(link.frame)
            assertFalse(link.control)
            link.relayedVideo(frame.put("id",id).toString())
        }
        compose.waitUntil(3000) { link.control && link.frame?.id == id }
        compose.runOnIdle { link.chooseWindow("22") }
        compose.waitUntil(3000) { previous != link.offerKey }
        compose.runOnIdle {
            link.relayedVideo(frame.toString())
            assertNull(link.frame)
            assertFalse(link.control)
            link.disconnect()
        }
    }

    @Test fun screenAndExplicitTap() {
        val image = android.graphics.Bitmap.createBitmap(480, 270, android.graphics.Bitmap.Config.ARGB_8888)
        image.eraseColor(0xff29345a.toInt())
        val bytes = java.io.ByteArrayOutputStream()
        image.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, bytes)
        val encoded = android.util.Base64.encodeToString(bytes.toByteArray(), android.util.Base64.NO_WRAP)
        val commands = CopyOnWriteArrayList<JSONObject>()
        val mock = HapiApi(origin, OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val buffer = okio.Buffer()
            req.body?.writeTo(buffer)
            val data = if (req.body == null) JSONObject() else JSONObject(buffer.readUtf8())
            val reply = when (data.optString("op")) {
                "status" -> """{"online":true,"share":"abc"}"""
                "read" -> JSONObject().put("ok", true).put("control",true).apply {
                    if (data.optString("after") == "") put("image",encoded).put("frame","sample-frame")
                    commands.lastOrNull()?.let { put("ack",it.getString("id")).put("result","done") }
                }.toString()
                "command" -> { commands.add(data); """{"ok":true}""" }
                "join", "leave" -> """{"ok":true}"""
                else -> status
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("ok")
                .body(reply.toResponseBody()).build()
        }.build())
        compose.setContent { HapiTheme(darkTheme = false) { RemotePage(mock) } }
        compose.onNodeWithText("8 位连接码").assertDoesNotExist()
        compose.waitUntil(5000) { compose.onAllNodesWithContentDescription("Mac 主屏幕").fetchSemanticsNodes().isNotEmpty() }
        val screen = compose.onNodeWithContentDescription("Mac 主屏幕")
        compose.onNodeWithText("电脑声音").assertIsNotEnabled()
        compose.onNodeWithText("无线麦").assertIsNotEnabled()
        compose.onNodeWithText("文件").assertIsNotEnabled()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/remote-media.png")
        compose.onNodeWithContentDescription("画面详情").performClick()
        compose.onNodeWithText("480 × 270", substring = true).assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/remote-quality.png")
        compose.onNodeWithContentDescription("收起画面详情").performClick()
        assertTrue(commands.isEmpty())
        screen.performTouchInput { click(center) }
        assertTrue(commands.isEmpty())
        compose.onNode(isToggleable()).performClick()
        screen.performTouchInput { click(center) }
        compose.waitUntil(5000) { commands.isNotEmpty() }
        assertEquals("sample-frame",commands.single().getString("frame"))
        assertEquals(.5,commands.single().getDouble("x"),.01)
        compose.waitUntil(5000) { compose.onAllNodesWithText("已向 Mac 发出操作").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("触摸板").performClick()
        compose.onNodeWithText("键盘").performClick()
        compose.onNodeWithText("右键").assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/remote-tools.png")
        compose.onNodeWithText("退格").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("全屏").performClick()
        compose.onNodeWithText("退出全屏").performClick()
        compose.onNodeWithText("断开").performClick()
        screen.assertDoesNotExist()
    }
}
