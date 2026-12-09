package com.luo.apps

import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.Signature
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LuoTrustSnapshotFileStoreInstrumentedTest {
    @Test
    fun writesExactSignedSnapshotAtomicallyToNoBackupStorage() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.noBackupFilesDir, "luo-mail")
        directory.deleteRecursively()
        try {
            assertNull(LuoTrustSnapshotFileStore.readUnverified(context))
            LuoDeviceIdentityStore.getOrCreate()
            val accountDigest = ByteArray(32) { (it + 7).toByte() }
            val snapshot = byteArrayOf(0xa1.toByte(), 0x01, 0x01)
            val written = LuoTrustSnapshotFileStore.write(context, accountDigest, 1, snapshot)
            val restored = LuoTrustSnapshotFileStore.readUnverified(context)
            assertNotNull(restored)
            restored ?: throw AssertionError("Snapshot was not restored")
            assertEquals(1L, restored.generation)
            assertArrayEquals(snapshot, restored.exactSnapshot)
            assertArrayEquals(written.signatureDer, restored.signatureDer)

            val identity = LuoDeviceIdentityStore.getOrCreate()
            val publicSpki = Base64.decode(identity.publicKeyBase64, Base64.NO_WRAP)
            assertArrayEquals(
                MessageDigest.getInstance("SHA-256").digest(publicSpki),
                restored.signerFingerprint
            )
            val publicKey = LuoDevicePublicKeyBinding.parseP256Spki(publicSpki).publicKey
            assertTrue(verifySnapshotSignature(publicKey, accountDigest, restored.exactSnapshot, restored.signatureDer))
            assertTrue(File(directory, "trust-state-v1.bin").isFile)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun rejectsMalformedEnvelopeInsteadOfAcceptingTrailingBytes() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.noBackupFilesDir, "luo-mail")
        directory.deleteRecursively()
        try {
            LuoDeviceIdentityStore.getOrCreate()
            LuoTrustSnapshotFileStore.write(context, ByteArray(32) { 3 }, 2, byteArrayOf(0xa1.toByte(), 0x01, 0x01))
            val file = File(directory, "trust-state-v1.bin")
            FileOutputStream(file, true).use { it.write(0x55) }
            assertThrows(IOException::class.java) { LuoTrustSnapshotFileStore.readUnverified(context) }
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun rejectsInvalidGenerationAndSnapshotBoundsBeforeWriting() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertThrows(IllegalArgumentException::class.java) {
            LuoTrustSnapshotFileStore.write(context, ByteArray(32), 0, byteArrayOf(1))
        }
        assertThrows(IllegalArgumentException::class.java) {
            LuoTrustSnapshotFileStore.write(context, ByteArray(32), 1, ByteArray(16 * 1024 + 1))
        }
    }

    private fun verifySnapshotSignature(
        publicKey: java.security.PublicKey,
        accountDigest: ByteArray,
        snapshot: ByteArray,
        signatureBytes: ByteArray
    ): Boolean {
        val domain = "LUO-TRUST-SNAPSHOT-v1".toByteArray(Charsets.US_ASCII)
        val account = ("luo-account:v1:" + accountDigest.toHex()).toByteArray(Charsets.US_ASCII)
        val transcript = ByteBuffer.allocate(domain.size + 1 + 4 + account.size + 4 + snapshot.size)
            .order(ByteOrder.BIG_ENDIAN)
            .put(domain)
            .put(0)
            .putInt(account.size)
            .put(account)
            .putInt(snapshot.size)
            .put(snapshot)
            .array()
        return try {
            Signature.getInstance("SHA256withECDSA").run {
                initVerify(publicKey)
                update(transcript)
                verify(signatureBytes)
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
