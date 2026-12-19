package app.hapi.companion.feature.chat.attachments

import app.hapi.protocol.wire.AttachmentMetadata
import kotlinx.coroutines.*
import kotlin.test.*

class AttachmentVaultTest {
    @Test fun draftsAndSentImagesStayInTheirSession() = runBlocking {
        val root = kotlin.io.path.createTempDirectory().toFile()
        val owner = CoroutineScope(SupervisorJob())
        try {
            val first = AttachmentVault(root, "hub", "one", owner)
            val bytes = byteArrayOf(2, 3, 4)
            val pick = PreparedAttachment("id", "a.jpg", "image/jpeg", bytes, bytes)
            first.save(pick)
            val saved = CompletableDeferred<PreparedAttachment>()
            first.restore { saved.complete(it) }
            assertContentEquals(bytes, withTimeout(3000) { saved.await() }.bytes)
            first.consume("id", bytes)
            first.rememberMessage("local", listOf(AttachmentMetadata("id", "a.jpg", "image/jpeg", 3, "file", "thumb")))
            withTimeout(3000) { while (first.message("local").isEmpty()) delay(10) }
            val reopened = AttachmentVault(root, "hub", "one", owner)
            assertEquals("thumb", reopened.message("local").first().previewUrl)
            assertContentEquals(bytes, reopened.image("id")!!.readBytes())
            assertNull(AttachmentVault(root, "hub", "two", owner).image("id"))
            assertFalse(root.walk().any { it.name.startsWith("draft-") })
            first.clear()
            withTimeout(3000) { while (first.image("id") != null) delay(10) }
        } finally {
            owner.cancel()
            root.deleteRecursively()
        }
    }
}
