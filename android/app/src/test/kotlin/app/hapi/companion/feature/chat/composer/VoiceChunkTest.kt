package app.hapi.companion.feature.chat.composer

import app.hapi.data.api.ApiError
import java.io.IOException
import kotlin.test.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*

class VoiceChunkTest {
    @Test fun fiveLostRepliesRetryTheExactBytesWithoutShowingPartialText() = runTest {
        val posts = mutableListOf<String>()
        val voice = VoiceChunks("a".repeat(32)) { body ->
            posts += body
            val request = Json.parseToJsonElement(body).jsonObject
            val offset = request.getValue("offset").jsonPrimitive.int
            if (posts.size % 2 == 1) throw IOException("lost ack")
            val last = request.getValue("final").jsonPrimitive.boolean
            """{"ok":true,"nextOffset":${offset+64000},"final":$last,"text":"skill"}"""
        }
        repeat(5) { i ->
            val result = voice.send(ByteArray(64_000) { i.toByte() }, i == 4)
            assertEquals(if (i == 4) "skill" else null, result)
            assertEquals((i+1)*64_000, voice.offset)
        }
        assertEquals(10, posts.size)
        assertTrue(posts.chunked(2).all { it.first() == it.last() })
        assertEquals(5, posts.distinct().size)
    }

    @Test fun exhaustingRetriesPreservesTheOutstandingChunkForExplicitResume() = runTest {
        val posts = mutableListOf<String>()
        var down = true
        val voice = VoiceChunks("b".repeat(32)) {
            posts += it
            if (down) throw ApiError(503)
            """{"ok":true,"nextOffset":2,"final":false}"""
        }
        assertFailsWith<ApiError> { voice.send(byteArrayOf(1,2), false) }
        assertEquals(0, voice.offset)
        assertTrue(posts.size in 2..5)
        down = false
        voice.resumePending()
        assertEquals(2, voice.offset)
        assertEquals(1, posts.distinct().size)
    }

    @Test fun badOffsetCancellationAndDeniedRequestsNeverAdvance() = runTest {
        for (failure in listOf(ApiError(403), CancellationException(), null)) {
            var count = 0
            val voice = VoiceChunks("c".repeat(32)) {
                count++
                if (failure != null) throw failure
                """{"ok":true,"nextOffset":0,"final":false}"""
            }
            assertFails { voice.send(byteArrayOf(1,2), false) }
            assertEquals(1, count)
            assertEquals(0, voice.offset)
        }
    }
}
