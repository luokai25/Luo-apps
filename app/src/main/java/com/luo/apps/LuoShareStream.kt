package com.luo.apps

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/**
 * Bounded-memory transfer primitive shared by every Luo Share transport.
 *
 * Streams are caller-owned. The caller is responsible for closing them and for
 * deleting any partial destination if this function throws or is cancelled.
 */
internal object LuoShareStream {
    const val CHUNK_BYTES = 64 * 1024

    suspend fun copyAndDigest(
        input: InputStream,
        output: OutputStream,
        expectedBytes: Long? = null,
        onProgress: (Long) -> Unit = {}
    ): String = withContext(Dispatchers.IO) {
        require(expectedBytes == null || expectedBytes >= 0L) { "Invalid expected byte count" }
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(CHUNK_BYTES)
        var transferred = 0L
        while (true) {
            coroutineContext.ensureActive()
            var count = input.read(buffer)
            // A blocking read may return after cancellation. Re-check before allowing
            // those newly-read bytes to reach the destination.
            coroutineContext.ensureActive()
            if (count < 0) break
            if (count == 0) {
                // A few provider streams incorrectly return zero for a non-empty read.
                // Fall back to one byte so a broken implementation cannot spin forever.
                val singleByte = input.read()
                coroutineContext.ensureActive()
                if (singleByte < 0) break
                buffer[0] = singleByte.toByte()
                count = 1
            }

            // Check arithmetic and the declared limit before writing any bytes from this read.
            val nextTransferred = Math.addExact(transferred, count.toLong())
            if (expectedBytes != null && nextTransferred > expectedBytes) {
                throw IllegalStateException("Transfer exceeds expected byte count")
            }

            output.write(buffer, 0, count)
            digest.update(buffer, 0, count)
            transferred = nextTransferred
            onProgress(transferred)
        }
        output.flush()
        if (expectedBytes != null && transferred != expectedBytes) {
            throw IllegalStateException("Transfer length mismatch")
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun safeDisplayName(value: String?): String {
        val leafName = value.orEmpty()
            .substringAfterLast('/')
            .substringAfterLast(92.toChar())
        val cleaned = leafName
            .replace(Regex("[\\u0000-\\u001F\\u007F]"), "")
            .trim()
        val codePointCount = cleaned.codePointCount(0, cleaned.length)
        val bounded = if (codePointCount > 180) {
            cleaned.substring(0, cleaned.offsetByCodePoints(0, 180))
        } else {
            cleaned
        }
        return bounded.takeIf { it.isNotBlank() && it != "." && it != ".." } ?: "unnamed-file"
    }
}
