package com.luo.apps

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Job
import java.util.concurrent.CancellationException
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


    @Test fun failedEarlyReceiveDeletesPartialStagingFile() = runBlocking {
        val cache = Files.createTempDirectory("luo-share-stage-early-eof").toFile()
        try {
            try {
                LuoShareStagedFile.receive(cache, ByteArrayInputStream(byteArrayOf(1, 2)), 3, sha256(byteArrayOf(1, 2, 3)))
                throw AssertionError("Expected early EOF rejection")
            } catch (expected: IllegalStateException) {
                assertEquals("Transfer length mismatch", expected.message)
            }
            assertEquals(0, cache.listFiles()?.size ?: 0)
        } finally {
            cache.deleteRecursively()
        }
        Unit
    }

    @Test fun failedOverrunReceiveDeletesPartialStagingFile() = runBlocking {
        val cache = Files.createTempDirectory("luo-share-stage-overrun").toFile()
        try {
            try {
                LuoShareStagedFile.receive(cache, ByteArrayInputStream(byteArrayOf(1, 2, 3)), 2, sha256(byteArrayOf(1, 2)))
                throw AssertionError("Expected overrun rejection")
            } catch (expected: IllegalStateException) {
                assertEquals("Transfer exceeds expected byte count", expected.message)
            }
            assertEquals(0, cache.listFiles()?.size ?: 0)
        } finally {
            cache.deleteRecursively()
        }
        Unit
    }

    @Test fun closeIsIdempotentAndPreventsLaterCommit() = runBlocking {
        val root = Files.createTempDirectory("luo-share-stage-closed").toFile()
        try {
            val cache = File(root, "cache")
            val destination = File(root, "received").apply { mkdirs() }
            val payload = byteArrayOf(4, 5, 6)
            val staged = LuoShareStagedFile.receive(cache, ByteArrayInputStream(payload), payload.size.toLong(), sha256(payload))
            staged.close()
            staged.close()
            assertEquals(0, cache.listFiles()?.size ?: 0)
            org.junit.Assert.assertThrows(IllegalStateException::class.java) {
                staged.commitTo(destination, "closed.bin")
            }
            assertEquals(0, destination.listFiles()?.size ?: 0)
        } finally {
            root.deleteRecursively()
        }
        Unit
    }

    @Test fun commitSanitizesUntrustedDisplayNameBeforeCreatingDestination() = runBlocking {
        val root = Files.createTempDirectory("luo-share-stage-name").toFile()
        try {
            val cache = File(root, "cache")
            val destination = File(root, "received").apply { mkdirs() }
            val payload = byteArrayOf(7, 8)
            val staged = LuoShareStagedFile.receive(cache, ByteArrayInputStream(payload), payload.size.toLong(), sha256(payload))
            val committed = staged.commitTo(destination, "../../outside/secret.txt")
            assertEquals("secret.txt", committed.name)
            assertEquals(destination.canonicalPath, committed.parentFile.canonicalPath)
            assertTrue(committed.readBytes().contentEquals(payload))
            staged.close()
        } finally {
            root.deleteRecursively()
        }
        Unit
    }


    @Test fun cancellationDuringReadDeletesPartialStagingFile() = runBlocking {
        val cache = Files.createTempDirectory("luo-share-stage-cancel").toFile()
        lateinit var transferJob: Job
        val input = object : java.io.InputStream() {
            override fun read(): Int = -1
            override fun read(target: ByteArray, offset: Int, length: Int): Int {
                target[offset] = 42
                transferJob.cancel()
                return 1
            }
        }
        val transfer = async {
            transferJob = currentCoroutineContext()[Job]!!
            LuoShareStagedFile.receive(cache, input, 1L, sha256(byteArrayOf(42)))
        }
        try {
            transfer.await()
            throw AssertionError("Expected cancellation")
        } catch (_: CancellationException) {
            // Expected: cancellation after read must clean the private staging file.
        }
        assertEquals(0, cache.listFiles()?.size ?: 0)
        cache.deleteRecursively()
        Unit
    }

}
