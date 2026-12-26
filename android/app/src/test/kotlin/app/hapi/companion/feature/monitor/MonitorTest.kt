package app.hapi.companion.feature.monitor

import android.app.Application
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import app.hapi.companion.DeepSeekBalance
import app.hapi.companion.ui.theme.HapiTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "zh-rCN-w378dp-h820dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MonitorTest {
    @get:Rule val compose = createComposeRule()
    private val now = 1798156800L
    private val data = JSONObject("""{"ok":true,"at":1798156800,"mac":{"cores":10,"load":1.8,"disk":150},"hub":{"cores":4,"load":0.4,"disk":50},"sessions":[
        {"sid":"one","process":{"count":1,"rssKiB":102400,"cpu":0.7},"title":"App 开发与产品优化","state":"running","project":"Peak Remote",
        "report":{"latest":{"start":1798156500,"last":1798156799,"samples":[20,29,24,38,36,42,30,35.4],
        "output":5360,"model":"GPT-6.3-Astra","effort":"high","mode":"fast","tools":38},
        "days":[{"day":"2026-12-25","counts":[13000,12000,5300,3000,35],"model":"sample","turns":3},
        {"day":"2026-12-23","counts":[20000,10000,5300,3000,35],"model":"sample","turns":3}],
        "timings":[[1798156799,"A","high","fast",40],[1798156798,"A","high","standard",20],
        [1798156797,"A","low","standard",42]]}},
        {"sid":"two","title":"情报系统开发与维护","state":"permission","report":{}}
        ]}""")

    @Test fun failuresDoNotMisreportHubOutageOrRevealBody() {
        val server = monitorFailure(app.hapi.data.api.ApiError(502, body = "sensitive"))
        assertEquals("监控服务返回错误（HTTP 502）", server)
        assertEquals("请重新登录 Hub", monitorFailure(app.hapi.data.api.ApiError(401)))
        assertEquals("监控数据格式异常", monitorFailure(org.json.JSONException("sensitive")))
        assertEquals("监控请求超时", monitorFailure(java.net.SocketTimeoutException()))
        assertEquals("监控请求超时", monitorFailure(app.hapi.data.api.RequestTimedOutException(20)))
        assertEquals("无法连接 Hub", monitorFailure(java.net.ConnectException()))
        assertEquals("读取监控数据失败", monitorFailure(IllegalStateException("sensitive")))
    }

    @Test fun scopedAmountsAndModes() {
        val day = Usage(data.rows("sessions"), 1, now)
        assertEquals(18300L, day.sum.total)
        assertEquals(12000L, day.sum.cached)
        assertEquals(43600L, Usage(data.rows("sessions"), 7, now).sum.total)
        assertEquals(listOf(20.0), day.comparison.single().second.second)
        assertEquals(6.5, median(listOf(10.0, 3.0)))
        val quota = """{"ok":true,"fetched":1798156800,"windows":[{"minutes":10080,"remaining":12}]}"""
        assertEquals(setOf("week"), warnings(data, quota, now).keys)
        assertEquals(setOf("stall"), warnings(data, quota, now+300).keys)
    }

    @Test fun estimateNeedsHistoryAndResetsWithAllowance() {
        val reset = now+2*86400
        val a = weeklyHistory(null, now, reset, 80.0)
        val b = weeklyHistory(a.first, now+43200, reset, 70.0)
        assertEquals(null, b.second)
        val c = weeklyHistory(b.first, now+86400, reset, 60.0)
        assertEquals(40.0, c.second)
        assertEquals(null, weeklyHistory(c.first, now+88000, reset+86400, 58.0).second)
        assertEquals(null, weeklyHistory(c.first, now+88000, reset, 90.0).second)
    }

    @Test fun transportIgnoresReplaysAndExpires() {
        val meter = DeliveryMeter()
        val message = app.hapi.protocol.wire.DecryptedMessage(id="frame", createdAt=1000,
            content=kotlinx.serialization.json.Json.parseToJsonElement(
                """{"role":"agent","content":{"type":"codex","data":{"type":"message","live":true}}}"""))
        val event = app.hapi.protocol.wire.SyncEvent.MessageReceived(sessionId="one", message=message)
        meter.observe(event, 1250)
        assertEquals(250L, meter.lag("one", 1300))
        meter.observe(event, 70000)
        assertEquals(null, meter.lag("one", 130000))
    }

    @Test fun homeUpdateAndMonitorAreIndependent() {
        val c = MonitorController()
        var opened = 0
        compose.setContent {
            HapiTheme {
                androidx.compose.runtime.CompositionLocalProvider(LocalMonitor provides c) {
                    app.hapi.companion.feature.home.PeakHeader("Mac 在线", true, "立即更新", true) { opened++ }
                }
            }
        }
        compose.onNodeWithText("立即更新").performClick()
        assertEquals(1, opened)
        assertTrue(!c.shown)
        compose.onNodeWithText("Peak Remote").performClick()
        assertTrue(c.shown)
        assertEquals(1, opened)
    }

    @Test fun fromChatQuotaToCurrentSession() {
        val c = MonitorController()
        val fetch: suspend () -> String = {
            """{"ok":true,"fetched":""" + System.currentTimeMillis()/1000 +
                ""","windows":[{"minutes":10080,"remaining":42}]}"""
        }
        compose.setContent {
            HapiTheme {
                androidx.compose.runtime.CompositionLocalProvider(LocalMonitor provides c) {
                    app.hapi.companion.feature.chat.TokenMeters(null, fetch, true, sessionId = "one")
                }
            }
        }
        compose.onNodeWithText("42%").performClick()
        compose.onNodeWithText("本次会话统计").performScrollTo().performClick()
        assertTrue(c.shown)
        assertEquals("one", c.selected)
        c.back()
        assertTrue(!c.shown)
    }

    private fun view(dark: Boolean) {
        val c = MonitorController().apply {
            open()
            data = this@MonitorTest.data
            quota = """{"ok":true,"subscriptionPlan":"Pro","fetched":""" + System.currentTimeMillis()/1000 +
                ""","windows":[{"minutes":10080,"remaining":42}]}"""
        }
        val balance = DeepSeekBalance { """{"ok":false}""" }
        val meter = DeliveryMeter()
        compose.setContent {
            HapiTheme(darkTheme = dark, dynamicColor = false) {
                MonitorPanel(c, meter, balance) { c.reminders = it }
            }
        }
        fun shot(name: String) = compose.onRoot().captureRoboImage("build/outputs/roborazzi/monitor-$name-$dark.png")
        shot("live")
        compose.onNodeWithText("待处理 1").performClick()
        compose.onNodeWithText("情报系统开发与维护").performClick()
        compose.onNodeWithText("本次会话统计").assertIsDisplayed()
        compose.onNodeWithContentDescription("关闭").performClick()
        compose.onNodeWithText("用量").performClick()
        compose.onAllNodesWithText("43,600").onFirst().assertIsDisplayed()
        shot("usage")
        compose.onAllNodesWithText("今天").onFirst().performClick()
        compose.onAllNodesWithText("18,300").onFirst().assertIsDisplayed()
        compose.onNodeWithText("额度").performClick()
        compose.onNodeWithText("每周额度剩余").assertIsDisplayed()
        shot("quota")
        assertTrue(c.shown)
    }

    @Test fun idleQueueAndHealthAreVisibleWithoutFakeActivity() {
        val c = MonitorController().apply {
            open()
            data = JSONObject("""{"at":10,"ok":true,"mac":{"load":1,"cores":8,"disk":440,
                "agent":"online","codex":"timeout"},"sessions":[{"sid":"s","state":"idle","title":"项目一",
                "queued":1,"oldestSec":23,"workspace":"timeout","report":{}}]}""")
        }
        val balance = DeepSeekBalance { """{"ok":false}""" }
        val meter = DeliveryMeter()
        compose.setContent { HapiTheme(darkTheme = true) { MonitorPanel(c, meter, balance) {} } }
        compose.onNodeWithText("1 条 · 最早已等 23 秒").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("响应超时").performScrollTo().assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/delivery-monitor.png")
    }

    @Test fun light() = view(false)
    @Test fun night() = view(true)
}
