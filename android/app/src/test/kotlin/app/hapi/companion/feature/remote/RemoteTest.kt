package app.hapi.companion.feature.remote

import org.junit.Assert.*
import org.junit.Test

class RemoteTest {
    @Test fun videoStatsOnlyCountPresentedFramesAndResetAfterSwitchOrStall() {
        val meter = FrameMeter()
        assertNull(meter.presented("p2p", 0, 30, 18).fps)
        for (i in 1..4) assertNull(meter.presented("p2p", i*200L, 30L+3*i, 18).fps)
        val result = meter.presented("p2p", 1_000, 45, 18)
        assertEquals(15, result.fps)
        assertEquals(18, result.rttMs)
        assertNull(meter.presented("turn", 1_100, 47, 180).fps)
        assertNull(meter.presented("turn", 1_300, 1, 180).fps)
        assertNull(meter.presented("turn", 4_800, 25, 180).fps)
        val relay = meter.relayed(4_900, 30)
        assertNull(relay.rttMs)
        assertEquals(30L, relay.decodeMs)
        assertNull(relay.fps)
        for (i in 1..9) meter.relayed(4_900L + i*100, 30)
        assertEquals(10, meter.relayed(5_900, 30).fps)
        meter.clear()
        assertNull(meter.relayed(6_100, 20).fps)
    }

    @Test fun offlineStatusUsesOnlyKnownReasonsAndBoundedTimes() {
        assertEquals("Mac 已锁屏", offlineStatus("locked", true))
        assertEquals("共享已到期", offlineStatus("expired", false))
        assertEquals("请在 Mac 开启共享", offlineStatus("private-server-path", false))
        assertEquals("Mac 共享已停止，请重新开启", offlineStatus("", true))
        assertNull(endLabel(-1))
        assertNull(endLabel(43201))
        assertTrue(endLabel(43200)!!.endsWith("结束"))
    }

    @Test fun explicitCommandsOnly() {
        assertEquals("down", parseControl("向下滚动。")?.kind)
        assertEquals("codex", parseControl("切换到 Codex")?.kind)
        assertEquals("保留原来的 tab", parseControl("输入 保留原来的 tab")?.text)
        assertEquals("点击", parseControl("输入点击")?.text)
        assertNull(parseControl("帮我删掉这个仓库"))
        assertNull(parseControl("输入 hello\n按回车"))
        assertNull(parseControl("输入"))
        assertNull(parseControl("帮我点击保存。"))
        assertNull(parseControl("点击"))
        assertNull(parseControl("帮我找导出按钮"))
        assertEquals("向下滚动", nextAction("先切换到浏览器，然后向下滚动")?.second)
        assertEquals("保存然后刷新", nextAction("输入保存然后刷新")?.first?.text)
    }
    @Test fun ignoresLetterboxAndMapsZoomedScreen() {
        assertNull(screenPoint(10f, 20f, 400f, 400f, 2f, 1f, 0f, 0f))
        assertEquals(.5f to .5f, screenPoint(200f, 200f, 400f, 400f, 2f, 1f, 0f, 0f))
        assertEquals(.75f to .5f, screenPoint(300f, 200f, 400f, 400f, 2f, 2f, -100f, 0f))
    }

    @Test fun trackpadMovementStaysInsideVideo() {
        val pointer = PointerState()
        pointer.move(androidx.compose.ui.geometry.Offset(100f,-90f), 400f, 200f)
        assertEquals(.75f,pointer.cursor.x,.001f)
        assertEquals(.05f,pointer.cursor.y,.001f)
        pointer.move(androidx.compose.ui.geometry.Offset(-500f,220f),400f,200f)
        assertEquals(androidx.compose.ui.geometry.Offset(0f,1f),pointer.cursor)
    }

    @Test fun explicitDisconnectDisablesAutoConnect() {
        val share = RecentShare()
        assertTrue(share.autoConnect)
        share.share = "sample"
        share.forget()
        assertNull(share.share)
        assertFalse(share.autoConnect)
    }
}
