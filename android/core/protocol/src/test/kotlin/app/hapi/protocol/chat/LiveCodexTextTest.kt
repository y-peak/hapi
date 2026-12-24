package app.hapi.protocol.chat

import app.hapi.protocol.wire.DecryptedMessage
import kotlinx.serialization.json.Json
import kotlin.test.assertEquals
import kotlin.test.assertIs
import org.junit.Test

class LiveCodexTextTest {
    @Test fun snapshotsAppearBeforeCompletionAndKeepOneStableBlock() {
        val id = "codex:thread:turn:reply:agent_message"
        fun event(n: Long, text: String, live: Boolean): NormalizedMessage {
            val flags = if (live) ""","streamSnapshot":true,"live":true""" else ""
            val content = Json.parseToJsonElement(
                """{"role":"agent","content":{"type":"codex","data":{"id":"$id","type":"message",
                    "turn_id":"turn","message":"$text"$flags}}}"""
            )
            return requireNotNull(normalizeDecryptedMessage(DecryptedMessage(
                id = "row-$n", seq = n, localId = if (live) null else id, content = content, createdAt = n,
            )))
        }
        val messages = mutableListOf<NormalizedMessage>()
        for ((i, text) in listOf("正", "正在输出", "完整答案").withIndex()) {
            messages += event(i.toLong(), text, i < 2)
            val ctx = ReduceContext(emptyMap(), emptyMap(), mutableSetOf(), emptyMap(), mutableSetOf())
            val block = assertIs<AgentTextBlock>(reduceTimeline(messages, ctx).blocks.single())
            assertEquals(id, block.id)
            assertEquals(text, block.text)
        }
    }
}
