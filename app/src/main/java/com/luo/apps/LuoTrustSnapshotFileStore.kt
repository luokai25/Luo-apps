package com.luo.apps

import android.content.Context
import android.util.AtomicFile
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Crash-safe local envelope for exact signed trust-snapshot bytes.
 *
 * AtomicFile protects replacement from partial writes; it does not provide an
 * anti-rollback counter. Callers must verify the signature and compare the
 * decoded Rust generation with a floor held outside this file.
 */
internal object LuoTrustSnapshotFileStore {
    private const val VERSION = 1
    private const val MAX_SNAPSHOT_BYTES = 16 * 1024
    private const val MIN_SIGNATURE_BYTES = 8
    private const val MAX_SIGNATURE_BYTES = 72
    private const val HEADER_BYTES = 8 + 4 + 8 + 32 + 4 + 4
    private const val MAX_ENVELOPE_BYTES = HEADER_BYTES + MAX_SNAPSHOT_BYTES + MAX_SIGNATURE_BYTES
    private val MAGIC = byteArrayOf(0x4c, 0x55, 0x4f, 0x54, 0x52, 0x53, 0x54, 0x31)

    data class StoredSnapshot(
        val generation: Long,
        val signerFingerprint: ByteArray,
        val exactSnapshot: ByteArray,
        val signatureDer: ByteArray
    )

    @Synchronized
    fun write(
        context: Context,
        accountDigest: ByteArray,
        generation: Long,
        exactSnapshot: ByteArray
    ): StoredSnapshot {
        require(generation > 0) { "Snapshot generation must be positive" }
        require(exactSnapshot.isNotEmpty() && exactSnapshot.size <= MAX_SNAPSHOT_BYTES) {
            "Snapshot bytes are outside the supported bounds"
        }
        val identity = LuoDeviceIdentityStore.loadExisting()
            ?: throw IllegalStateException("An enrolled device identity is required to sign a trust snapshot")
        val publicKey = Base64.decode(identity.publicKeyBase64, Base64.NO_WRAP)
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(publicKey)
        val signature = LuoDeviceIdentityStore.signTrustSnapshot(accountDigest, exactSnapshot)
        val stored = StoredSnapshot(generation, fingerprint, exactSnapshot.clone(), signature)
        val encoded = encode(stored)
        val file = AtomicFile(snapshotFile(context))
        val parent = snapshotFile(context).parentFile
        check(parent != null && (parent.isDirectory || parent.mkdirs())) {
            "Unable to create Luo Mail private storage directory"
        }
        val output = file.startWrite()
        try {
            output.write(encoded)
            output.fd.sync()
            file.finishWrite(output)
        } catch (failure: Exception) {
            file.failWrite(output)
            throw failure
        }
        return stored
    }

    @Synchronized
    fun readUnverified(context: Context): StoredSnapshot? {
        val path = snapshotFile(context)
        val backup = File(path.path + ".bak")
        if (!path.exists() && !backup.exists()) return null
        val bytes = AtomicFile(path).openRead().use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            var total = 0
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                if (total > MAX_ENVELOPE_BYTES) throw IOException("Trust snapshot envelope exceeds size limit")
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        }
        return decode(bytes)
    }

    private fun snapshotFile(context: Context): File =
        File(File(context.applicationContext.noBackupFilesDir, "luo-mail"), "trust-state-v1.bin")

    private fun encode(snapshot: StoredSnapshot): ByteArray {
        require(snapshot.generation > 0)
        require(snapshot.signerFingerprint.size == 32 && snapshot.signerFingerprint.any { it != 0.toByte() })
        require(snapshot.exactSnapshot.isNotEmpty() && snapshot.exactSnapshot.size <= MAX_SNAPSHOT_BYTES)
        require(snapshot.signatureDer.size in MIN_SIGNATURE_BYTES..MAX_SIGNATURE_BYTES)
        return ByteBuffer.allocate(HEADER_BYTES + snapshot.exactSnapshot.size + snapshot.signatureDer.size)
            .order(ByteOrder.BIG_ENDIAN)
            .put(MAGIC)
            .putInt(VERSION)
            .putLong(snapshot.generation)
            .put(snapshot.signerFingerprint)
            .putInt(snapshot.exactSnapshot.size)
            .putInt(snapshot.signatureDer.size)
            .put(snapshot.exactSnapshot)
            .put(snapshot.signatureDer)
            .array()
    }

    private fun decode(encoded: ByteArray): StoredSnapshot {
        if (encoded.size !in (HEADER_BYTES + 1 + MIN_SIGNATURE_BYTES)..MAX_ENVELOPE_BYTES) {
            throw IOException("Trust snapshot envelope length is invalid")
        }
        val input = ByteBuffer.wrap(encoded).order(ByteOrder.BIG_ENDIAN)
        val magic = ByteArray(MAGIC.size).also { input.get(it) }
        if (!magic.contentEquals(MAGIC)) throw IOException("Trust snapshot envelope magic is invalid")
        if (input.int != VERSION) throw IOException("Trust snapshot envelope version is unsupported")
        val generation = input.long
        if (generation <= 0) throw IOException("Trust snapshot generation is invalid")
        val fingerprint = ByteArray(32).also(input::get)
        if (fingerprint.all { it == 0.toByte() }) throw IOException("Trust snapshot signer fingerprint is invalid")
        val snapshotLength = input.int
        val signatureLength = input.int
        if (snapshotLength !in 1..MAX_SNAPSHOT_BYTES || signatureLength !in MIN_SIGNATURE_BYTES..MAX_SIGNATURE_BYTES) {
            throw IOException("Trust snapshot field length is invalid")
        }
        if (input.remaining() != snapshotLength + signatureLength) {
            throw IOException("Trust snapshot envelope is truncated or has trailing bytes")
        }
        val snapshot = ByteArray(snapshotLength).also { input.get(it) }
        val signature = ByteArray(signatureLength).also { input.get(it) }
        return StoredSnapshot(generation, fingerprint, snapshot, signature)
    }
}
