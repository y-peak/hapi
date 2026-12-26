package app.hapi.data.api

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

class PreviewTooLarge : IOException()
private const val LIMIT = 16 * 1024 * 1024

/** The relay caps the encoded response at 16 MiB. Unknown size means bytes, never a guessed percentage. */
internal fun readPreview(input: InputStream, total: Long, progress: (Long, Long) -> Unit): String {
    if (total > LIMIT) throw PreviewTooLarge()
    val output = ByteArrayOutputStream(if (total > 0) total.toInt() else 32 * 1024)
    val buffer = ByteArray(32 * 1024)
    var reported = 0L
    progress(0, total)
    while (true) {
        val count = input.read(buffer)
        if (count == -1) break
        if (output.size() + count > LIMIT) throw PreviewTooLarge()
        output.write(buffer, 0, count)
        val bytes = output.size().toLong()
        if (bytes - reported >= maxOf(total / 100, 32_768L) && bytes != total) {
            progress(bytes, total)
            reported = bytes
        }
    }
    val size = output.size().toLong()
    if (total >= 0L && size != total) throw IOException("Incomplete preview")
    if (size != reported) progress(size, total)
    return output.toString("UTF-8")
}
