package app.hapi.companion.feature.chat

import app.hapi.protocol.wire.CodexModelSummary
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CodexComposerLabelsTest {
    private val labels = CodexComposerLabels()
    private val id = "gpt-6.3-astra"
    private val model = CodexModelSummary(id, "GPT-6.3-Astra", false, serviceTiers = listOf("fast"))

    @Test fun coldAndLoadedNamesMatch() {
        val first = labels.resolve("one", id, "high", "fast", true, null)
        assertEquals("GPT-6.3-Astra", first.name)
        assertTrue(first.fast)
        assertEquals(first, labels.resolve("one", id, "high", "fast", true, listOf(model)))
        assertEquals("GPT-6.1 Terra", labels.resolve("one", "gpt-6.1-terra", null, null, true, null).name)
        assertEquals("provider/abc", labels.resolve("one", "provider/abc", null, null, true, null).name)
    }

    @Test fun summaryAndReloadPreserveDisplayButNeverOverrideNewSelections() {
        val custom = model.copy(displayName = "Official Name", defaultServiceTier = "priority")
        val loaded = labels.resolve("one", id, "high", null, true, listOf(custom))
        assertTrue(loaded.fast)
        assertEquals(loaded, labels.resolve("one", id, "high", null, false, null))
        assertEquals(loaded, labels.resolve("one", id, "high", null, true, null))
        assertFalse(labels.resolve("one", id, "medium", "standard", true, null).fast)
        assertEquals("medium", labels.resolve("one", id, "medium", null, false, null).effort)
        assertFalse(labels.resolve("two", id, "high", null, false, null).fast)
        assertFalse(labels.resolve("one", "other", null, null, true, null).fast)
        assertEquals("GPT-6.3-Astra", labels.resolve("two", id, null, null, true, null).name)
    }

    @Test fun explicitTierAndRefreshedCatalogWin() {
        labels.resolve("one", id, null, "fast", true, listOf(model))
        val updated = model.copy(displayName = "New Name", serviceTiers = emptyList())
        val next = labels.resolve("one", id, null, "fast", true, listOf(updated))
        assertFalse(next.fast)
        assertEquals("New Name", next.name)
        assertEquals(next, labels.resolve("one", id, null, "fast", true, null))
    }

    @Test fun permissionCaptionFollowsSessionEvenWhenModelChanges() {
        fun caption(session: String, detail: Boolean, mode: String? = null, model: String = id) =
            labels.resolve(session, model, null, null, detail, null, mode).permissionMode
        assertEquals(null, caption("a", false))
        assertEquals("yolo", caption("a", true, "yolo"))
        labels.resolve("a", id, null, null, true, null, "read-only", changePending = true)
        assertEquals("yolo", caption("a", false, model = "other"))
        assertEquals(null, caption("b", false))
        assertEquals("read-only", caption("a", true, "read-only"))
        assertEquals("read-only", caption("a", false))
        assertEquals("default", caption("a", true))
        assertEquals("default", caption("a", false))
    }
}
