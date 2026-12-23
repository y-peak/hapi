package app.hapi.companion

import android.app.Application
import kotlin.test.*
import org.json.JSONObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SessionMemoryTest {
    @Test fun targetNeverFallsBackToGlobal() {
        assertFailsWith<IllegalArgumentException> { MemoryTarget(sid = "") }
        assertFailsWith<IllegalArgumentException> { MemoryTarget(tid = "one", sid = "two") }
        val chat = JSONObject(MemoryTarget(sid = "chat").payload(MemoryMode.Read, "1-2"))
        assertEquals("chat", chat.getString("sid"))
        assertFalse(chat.has("tid"))
        assertEquals("read", chat.getString("mode"))
        assertEquals("1-2", chat.getString("revision"))
        assertEquals("memory-set", chat.getString("op"))
        val thread = JSONObject(MemoryTarget(tid = "mac").payload(null, null))
        assertEquals("mac", thread.getString("tid"))
        assertEquals("memory-get", thread.getString("op"))
        assertFalse(thread.has("sid"))
    }

    @Test fun defaultCannotFollowItselfAndUnknownModesDoNotEnableMemory() {
        assertFailsWith<IllegalArgumentException> { MemoryTarget().payload(MemoryMode.Follow, "0-0") }
        assertFailsWith<NoSuchElementException> { MemoryMode.parse("unknown") }
        assertEquals("", JSONObject(MemoryTarget().payload(MemoryMode.Off, "0-0")).getString("tid"))
        MemoryMode.entries.forEach { assertEquals(it, MemoryMode.parse(it.wire)) }
    }
}
