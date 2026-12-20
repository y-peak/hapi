package app.hapi.companion.feature.remote

import org.junit.Assert.*
import org.junit.Test

class RemoteTest {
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
