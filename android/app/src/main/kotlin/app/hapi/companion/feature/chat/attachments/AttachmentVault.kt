package app.hapi.companion.feature.chat.attachments

import androidx.compose.runtime.staticCompositionLocalOf
import app.hapi.protocol.chat.ChatAttachment
import app.hapi.protocol.wire.AttachmentMetadata
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

val LocalAttachmentTray = staticCompositionLocalOf<ComposerAttachments?> { null }

private fun key(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
    .joinToString("") { "%02x".format(it) }

/** Session-private storage. Only hashed local identifiers are ever used as filenames. */
class AttachmentVault(base: File, namespace: String, session: String, scope: CoroutineScope) {
    private val dir = File(File(base, key(namespace)), key(session))
    private val writes = Channel<() -> Unit>(Channel.UNLIMITED)
    private fun draft(id: String) = File(dir, "draft-" + key(id))
    // Keep the existing image keys. File payloads share the same per-session eviction budget.
    private fun sent(id: String, image: Boolean = true) =
        File(dir, (if (image) "image-" else "file-") + key(id))
    private fun record(localId: String) = File(dir, "message-" + key(localId))

    init {
        scope.launch(Dispatchers.IO) {
            for (task in writes) {
                try { task() } catch (e: CancellationException) { throw e }
                catch (_: Exception) { /* A cache miss must not stop an upload. */ }
            }
        }
    }

    internal fun restore(add: (PreparedAttachment) -> Unit) {
        writes.trySend {
            dir.listFiles().orEmpty().filter { it.name.startsWith("draft-") }.sortedBy { it.lastModified() }.forEach { f ->
                runCatching {
                    java.io.DataInputStream(f.inputStream().buffered()).use { input ->
                        val id = input.readUTF()
                        val name = input.readUTF()
                        val mime = input.readUTF()
                        val thumb = ByteArray(input.readInt().also { require(it in 0..2_000_000) })
                        input.readFully(thumb)
                        add(PreparedAttachment(id, name, mime, input.readBytes(), thumb.takeIf { it.isNotEmpty() }))
                    }
                }
            }
        }
    }

    internal fun save(pick: PreparedAttachment) {
        writes.trySend {
            dir.mkdirs()
            val temp = File.createTempFile("upload", ".part", dir)
            try {
                java.io.DataOutputStream(temp.outputStream().buffered()).use {
                    it.writeUTF(pick.id)
                    it.writeUTF(pick.filename)
                    it.writeUTF(pick.mimeType)
                    it.writeInt(pick.previewBytes?.size ?: 0)
                    pick.previewBytes?.let(it::write)
                    it.write(pick.bytes)
                }
                check(temp.renameTo(draft(pick.id)))
            } finally { temp.delete() }
        }
    }

    internal fun remove(id: String) { writes.trySend { draft(id).delete() } }

    internal fun consume(id: String, payload: ByteArray?, image: Boolean = true) {
        writes.trySend {
            draft(id).delete()
            if (payload != null) {
                dir.mkdirs()
                sent(id, image).writeBytes(payload)
                var total = 0L
                dir.listFiles().orEmpty().filter { it.name.startsWith("image-") || it.name.startsWith("file-") }
                    .sortedByDescending { it.lastModified() }.forEach {
                        total += it.length()
                        if (total > 96L * 1024 * 1024) it.delete()
                    }
            }
        }
    }

    /** Read only this session's own uploads, after earlier save/consume tasks finish. */
    internal suspend fun recover(localId: String): List<PreparedAttachment>? {
        val ready = CompletableDeferred<List<PreparedAttachment>?>()
        if (writes.trySend {
            ready.complete(runCatching {
                val meta = record(localId)
                if (!meta.exists()) return@runCatching emptyList<PreparedAttachment>()
                val files = Json.decodeFromString<List<AttachmentMetadata>>(meta.readText())
                files.map { file ->
                    val original = sent(file.id, file.mimeType.startsWith("image/"))
                    check(original.isFile && original.length() == file.size)
                    val preview = file.previewUrl?.substringAfter("base64,", "")?.takeIf { it.isNotEmpty() }
                        ?.let { java.util.Base64.getDecoder().decode(it) }
                    PreparedAttachment(java.util.UUID.randomUUID().toString(), file.filename,
                        file.mimeType, original.readBytes(), preview)
                }
            }.getOrNull())
        }.isFailure) return null
        return withContext(Dispatchers.IO) { withTimeoutOrNull(5_000) { ready.await() } }
    }

    fun rememberMessage(localId: String, files: List<AttachmentMetadata>) {
        writes.trySend {
            dir.mkdirs()
            record(localId).writeText(Json.encodeToString(files))
        }
    }

    suspend fun message(localId: String): List<ChatAttachment> = withContext(Dispatchers.IO) {
        runCatching {
            Json.decodeFromString<List<AttachmentMetadata>>(record(localId).readText()).map {
                ChatAttachment(it.id, it.filename, it.mimeType, it.size.toDouble(), it.path, it.previewUrl)
            }
        }.getOrDefault(emptyList())
    }

    suspend fun image(id: String): File? = withContext(Dispatchers.IO) { sent(id).takeIf { it.isFile } }

    fun clear() {
        writes.trySend { dir.deleteRecursively() }
        writes.close()
    }
}
