package com.luo.apps

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

class LuoShareStagedFileTest {
    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @Test fun verifiedFileCanBeCommittedWithoutOverwritingExistingFile() = runBlocking {
        val root = Files.createTempDirectory("luo-share-stage-test").toFile()
        val cache = File(root, "cache")
        val destination = File(root, "received").apply { mkdirs() }
        val original = File(destination, "photo.jpg").apply { writeBytes(byteArrayOf(99)) }
        val payload = byteArrayOf(1, 2, 3, 4)

        val staged = LuoShareStagedFile.receive(cache, ByteArrayInputStream(payload), payload.size.toLong(), sha256(payload))
        assertEquals(payload.size.toLong(), staged.stagedBytes)
        val committed = staged.commitTo(destination, "photo.jpg")

        assertEquals("photo (1).jpg", committed.name)
        assertTrue(committed.readBytes().contentEquals(payload))
        assertTrue(original.readBytes().contentEquals(byteArrayOf(99)))
        staged.close()
        assertTrue(committed.exists())
        root.deleteRecursively()
        Unit
    }

    @Test fun digestMismatchDeletesPartialStagingFile() = runBlocking {
        val cache = Files.createTempDirectory("luo-share-stage-mismatch").toFile()
        try {
            LuoShareStagedFile.receive(cache, ByteArrayInputStream(byteArrayOf(1, 2)), 2, "0".repeat(64))
            throw AssertionError("Expected digest mismatch")
        } catch (expected: IllegalStateException) {
            assertEquals("Transfer SHA-256 mismatch", expected.message)
        }
        assertEquals(0, cache.listFiles()?.size ?: 0)
        cache.deleteRecursively()
        Unit
    }

    @Test fun closeDeletesUncommittedStagingFile() = runBlocking {
        val cache = Files.createTempDirectory("luo-share-stage-close").toFile()
        val payload = byteArrayOf(8, 9)
        val staged = LuoShareStagedFile.receive(cache, ByteArrayInputStream(payload), payload.size.toLong(), sha256(payload))
        val stagedFiles = cache.listFiles().orEmpty()
        assertEquals(1, stagedFiles.size)
        staged.close()
        assertFalse(stagedFiles.single().exists())
        cache.deleteRecursively()
        Unit
    }

    @Test fun rejectsInvalidDigestBeforeCreatingStagingFile() = runBlocking {
        val cache = Files.createTempDirectory("luo-share-stage-invalid").toFile()
        try {
            LuoShareStagedFile.receive(cache, ByteArrayInputStream(byteArrayOf()), 0, "not-a-digest")
            throw AssertionError("Expected invalid digest rejection")
        } catch (expected: IllegalArgumentException) {
            assertEquals("Invalid SHA-256 digest", expected.message)
        }
        assertEquals(0, cache.listFiles()?.size ?: 0)
        cache.deleteRecursively()
        Unit
    }
}
