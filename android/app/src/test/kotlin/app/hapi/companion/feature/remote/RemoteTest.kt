package app.hapi.companion.feature.remote

import org.junit.Assert.*
import org.junit.Test

class RemoteTest {
    @Test fun explicitCommandsOnly() {
        assertEquals("down", parseControl("向下滚动。")?.kind)
        assertEquals("codex", parseControl("切换到 Codex")?.kind)
        assertEquals("保留原来的 tab", parseControl("输入 保留原来的 tab")?.text)
        assertEquals("点击", parseControl("输入点击")?.text)
        assertNull(parseControl("帮我删掉这个仓库"))
        assertNull(parseControl("输入 hello\n按回车"))
        assertNull(parseControl("输入"))
    }
    @Test fun ignoresLetterboxAndMapsZoomedScreen() {
        assertNull(screenPoint(10f, 20f, 400f, 400f, 2f, 1f, 0f, 0f))
        assertEquals(.5f to .5f, screenPoint(200f, 200f, 400f, 400f, 2f, 1f, 0f, 0f))
        assertEquals(.75f to .5f, screenPoint(300f, 200f, 400f, 400f, 2f, 2f, -100f, 0f))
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
