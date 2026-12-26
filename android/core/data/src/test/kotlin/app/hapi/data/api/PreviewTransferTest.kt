package app.hapi.data.api

import kotlin.test.*

class PreviewTransferTest {
    @Test fun receivedCountsAreMonotonicAndOnlyCompleteOnTheLastByte() {
        val bytes = "测试内容".repeat(25_000).encodeToByteArray()
        val counts = mutableListOf<Long>()
        val text = readPreview(bytes.inputStream(), bytes.size.toLong()) { size, total ->
            assertEquals(bytes.size.toLong(), total)
            counts += size
        }
        assertContentEquals(bytes, text.encodeToByteArray())
        assertEquals(0L, counts.first())
        assertEquals(bytes.size.toLong(), counts.last())
        assertTrue(counts.size in 3..102)
        assertTrue(counts.zipWithNext().all { (a, b) -> b > a })
    }

    @Test fun unknownLengthDoesNotInventPercentagesAndTruncationIsRejected() {
        val bytes = "test".encodeToByteArray()
        assertEquals("test", readPreview(bytes.inputStream(), -1) { _, total -> assertEquals(-1L, total) })
        assertFailsWith<java.io.IOException> { readPreview(bytes.inputStream(), 5) { _, _ -> } }
        assertFailsWith<PreviewTooLarge> { readPreview(bytes.inputStream(), 17L * 1024 * 1024) { _, _ -> } }
    }
}
