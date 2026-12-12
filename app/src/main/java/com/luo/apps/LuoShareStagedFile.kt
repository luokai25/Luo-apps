package com.luo.apps

import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.security.MessageDigest

/**
 * Verified receive staging. Network bytes remain in app-private cache until the
 * caller explicitly commits the fully verified file to a destination directory.
 */
internal class LuoShareStagedFile private constructor(
    private val stagedFile: File
) : Closeable {
    private var ownsStagedFile = true

    val stagedBytes: Long
        get() = stagedFile.length()

    /**
     * Moves the verified file into [directory] without replacing an existing file.
     * Name collisions receive a numbered suffix. The caller owns the returned file.
     */
    @Synchronized
    fun commitTo(directory: File, displayName: String): File {
        check(ownsStagedFile) { "Staged file has already been committed or closed" }
        require(directory.exists() || directory.mkdirs()) { "Could not create receive directory" }
        require(directory.isDirectory) { "Receive destination is not a directory" }

        val safeName = LuoShareStream.safeDisplayName(displayName)
        val dot = safeName.lastIndexOf('.').takeIf { it > 0 } ?: safeName.length
        val stem = safeName.substring(0, dot)
        val extension = safeName.substring(dot)
        var suffix = 0

        while (true) {
            val candidateName = if (suffix == 0) safeName else "$stem ($suffix)$extension"
            val candidate = File(directory, candidateName)
            try {
                // No REPLACE_EXISTING option: an existing destination is never overwritten.
                Files.move(stagedFile.toPath(), candidate.toPath())
                ownsStagedFile = false
                return candidate
            } catch (_: FileAlreadyExistsException) {
                suffix = Math.addExact(suffix, 1)
            }
        }
    }

    @Synchronized
    override fun close() {
        if (ownsStagedFile) {
            // Keep ownership if deletion fails so a caller can retry cleanup.
            Files.deleteIfExists(stagedFile.toPath())
            ownsStagedFile = false
        }
    }

    companion object {
        private val SHA256_PATTERN = Regex("[0-9a-f]{64}")

        suspend fun receive(
            cacheDirectory: File,
            input: java.io.InputStream,
            expectedBytes: Long,
            expectedSha256: String
        ): LuoShareStagedFile {
            require(expectedBytes >= 0L) { "Invalid expected byte count" }
            require(SHA256_PATTERN.matches(expectedSha256)) { "Invalid SHA-256 digest" }
            require(cacheDirectory.exists() || cacheDirectory.mkdirs()) {
                "Could not create staging directory"
            }
            require(cacheDirectory.isDirectory) { "Staging path is not a directory" }

            val temp = File.createTempFile("luo-share-", ".part", cacheDirectory)
            try {
                val actualDigest = FileOutputStream(temp).use { output ->
                    val digest = LuoShareStream.copyAndDigest(input, output, expectedBytes)
                    // copyAndDigest flushes; sync before the staged file is eligible to commit.
                    output.fd.sync()
                    digest
                }
                val expected = expectedSha256.hexToBytes()
                val actual = actualDigest.hexToBytes()
                if (!MessageDigest.isEqual(expected, actual)) {
                    throw IllegalStateException("Transfer SHA-256 mismatch")
                }
                return LuoShareStagedFile(temp)
            } catch (failure: Throwable) {
                try {
                    Files.deleteIfExists(temp.toPath())
                } catch (cleanupFailure: Throwable) {
                    failure.addSuppressed(cleanupFailure)
                }
                throw failure
            }
        }

        private fun String.hexToBytes(): ByteArray =
            chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}
