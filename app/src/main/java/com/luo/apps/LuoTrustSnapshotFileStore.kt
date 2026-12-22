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
 * Crash-safe local envelope for exact trust-snapshot bytes and detached signatures.
 *
 * Version 1 stores the device-local storage signature only. Version 2 additionally
 * stores the account-root authorization signature. Neither format is an
 * anti-rollback authority: callers must verify with Rust and compare the decoded
 * generation against a floor held outside this file.
 */
internal object LuoTrustSnapshotFileStore {
    private const val DEVICE_ONLY_VERSION = 1
    private const val ROOT_AUTHORIZED_VERSION = 2
    private const val MAX_SNAPSHOT_BYTES = 16 * 1024
    private const val MIN_SIGNATURE_BYTES = 8
    private const val MAX_SIGNATURE_BYTES = 72
    private const val HEADER_BYTES_V1 = 8 + 4 + 8 + 32 + 4 + 4
    private const val HEADER_BYTES_V2 = HEADER_BYTES_V1 + 4
    private const val MAX_ENVELOPE_BYTES =
        HEADER_BYTES_V2 + MAX_SNAPSHOT_BYTES + MAX_SIGNATURE_BYTES + MAX_SIGNATURE_BYTES
    private val MAGIC = byteArrayOf(0x4c, 0x55, 0x4f, 0x54, 0x52, 0x53, 0x54, 0x31)

    data class StoredSnapshot(
        val generation: Long,
        val signerFingerprint: ByteArray,
        val exactSnapshot: ByteArray,
        val signatureDer: ByteArray,
        val accountRootSignatureDer: ByteArray? = null
    )

    /** Legacy device-only envelope. It is not sufficient for account authorization. */
    @Synchronized
    fun write(
        context: Context,
        accountDigest: ByteArray,
        generation: Long,
        exactSnapshot: ByteArray
    ): StoredSnapshot {
        val stored = createDeviceSignedSnapshot(accountDigest, generation, exactSnapshot)
        persist(context, stored, DEVICE_ONLY_VERSION)
        return stored
    }

    /**
     * Stores a dual-signed snapshot. The root signature may come from an
     * authenticated remote active root or another trusted owner device.
     */
    @Synchronized
    fun writeRootAuthorized(
        context: Context,
        accountDigest: ByteArray,
        generation: Long,
        exactSnapshot: ByteArray,
        accountRootSignatureDer: ByteArray
    ): StoredSnapshot {
        require(accountRootSignatureDer.size in MIN_SIGNATURE_BYTES..MAX_SIGNATURE_BYTES) {
            "Account-root signature is outside the supported DER bounds"
        }
        val deviceSigned = createDeviceSignedSnapshot(accountDigest, generation, exactSnapshot)
        val stored = deviceSigned.copy(accountRootSignatureDer = accountRootSignatureDer.clone())
        persist(context, stored, ROOT_AUTHORIZED_VERSION)
        return stored
    }

    /**
     * Convenience path for a first account device while its genesis root is
     * still active. This must not be used after root rotation.
     */
    @Synchronized
    fun writeGenesisRootAuthorized(
        context: Context,
        accountId: String,
        generation: Long,
        exactSnapshot: ByteArray
    ): StoredSnapshot {
        require(LuoAccountIdentity.isValidAccountId(accountId)) {
            "Account ID is invalid"
        }
        val root = LuoAccountRootKeyStore.loadGenesisRoot()
            ?: throw IllegalStateException("Genesis Account Root has not been created")
        require(root.accountId == accountId) {
            "Account ID does not match the local genesis Account Root"
        }
        val accountDigest = accountId.removePrefix("luo-account:v1:")
            .chunked(2)
            .map { it.toInt(16).toByte() }
            .toByteArray()
        val rootSignature = LuoAccountRootKeyStore.signGenesisRootTrustSnapshotAuthorization(
            accountId,
            exactSnapshot
        )
        return writeRootAuthorized(
            context,
            accountDigest,
            generation,
            exactSnapshot,
            rootSignature
        )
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
                val count = readStreamChunkSafely(input, buffer)
                if (count < 0) break
                total += count
                if (total > MAX_ENVELOPE_BYTES) {
                    throw IOException("Trust snapshot envelope exceeds size limit")
                }
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        }
        return decode(bytes)
    }

    private fun createDeviceSignedSnapshot(
        accountDigest: ByteArray,
        generation: Long,
        exactSnapshot: ByteArray
    ): StoredSnapshot {
        require(accountDigest.size == 32) { "Account digest must contain exactly 32 bytes" }
        require(generation > 0) { "Snapshot generation must be positive" }
        require(exactSnapshot.isNotEmpty() && exactSnapshot.size <= MAX_SNAPSHOT_BYTES) {
            "Snapshot bytes are outside the supported bounds"
        }
        val identity = LuoDeviceIdentityStore.loadExisting()
            ?: throw IllegalStateException("An enrolled device identity is required to sign a trust snapshot")
        val publicKey = Base64.decode(identity.publicKeyBase64, Base64.NO_WRAP)
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(publicKey)
        val signature = LuoDeviceIdentityStore.signTrustSnapshot(accountDigest, exactSnapshot)
        return StoredSnapshot(generation, fingerprint, exactSnapshot.clone(), signature)
    }

    private fun persist(context: Context, snapshot: StoredSnapshot, version: Int) {
        val encoded = encode(snapshot, version)
        val path = snapshotFile(context)
        val parent = path.parentFile
        check(parent != null && (parent.isDirectory || parent.mkdirs())) {
            "Unable to create Luo Mail private storage directory"
        }
        val file = AtomicFile(path)
        val output = file.startWrite()
        try {
            output.write(encoded)
            output.fd.sync()
            file.finishWrite(output)
        } catch (failure: Exception) {
            file.failWrite(output)
            throw failure
        }
    }

    private fun snapshotFile(context: Context): File =
        File(File(context.applicationContext.noBackupFilesDir, "luo-mail"), "trust-state-v1.bin")

    private fun encode(snapshot: StoredSnapshot, version: Int): ByteArray {
        require(snapshot.generation > 0)
        require(snapshot.signerFingerprint.size == 32 && snapshot.signerFingerprint.any { it != 0.toByte() })
        require(snapshot.exactSnapshot.isNotEmpty() && snapshot.exactSnapshot.size <= MAX_SNAPSHOT_BYTES)
        require(snapshot.signatureDer.size in MIN_SIGNATURE_BYTES..MAX_SIGNATURE_BYTES)
        val rootSignature = snapshot.accountRootSignatureDer
        require(
            (version == DEVICE_ONLY_VERSION && rootSignature == null) ||
                (version == ROOT_AUTHORIZED_VERSION && rootSignature != null)
        ) { "Trust snapshot envelope version and root signature do not match" }
        if (rootSignature != null) {
            require(rootSignature.size in MIN_SIGNATURE_BYTES..MAX_SIGNATURE_BYTES)
        }
        val headerBytes = if (version == DEVICE_ONLY_VERSION) HEADER_BYTES_V1 else HEADER_BYTES_V2
        val buffer = ByteBuffer.allocate(
            headerBytes + snapshot.exactSnapshot.size + snapshot.signatureDer.size +
                (rootSignature?.size ?: 0)
        ).order(ByteOrder.BIG_ENDIAN)
        buffer.put(MAGIC)
            .putInt(version)
            .putLong(snapshot.generation)
            .put(snapshot.signerFingerprint)
            .putInt(snapshot.exactSnapshot.size)
            .putInt(snapshot.signatureDer.size)
        if (version == ROOT_AUTHORIZED_VERSION) {
            buffer.putInt(rootSignature!!.size)
        }
        buffer.put(snapshot.exactSnapshot)
            .put(snapshot.signatureDer)
        if (rootSignature != null) buffer.put(rootSignature)
        return buffer.array()
    }

    private fun decode(encoded: ByteArray): StoredSnapshot {
        if (encoded.size !in (HEADER_BYTES_V1 + 1 + MIN_SIGNATURE_BYTES)..MAX_ENVELOPE_BYTES) {
            throw IOException("Trust snapshot envelope length is invalid")
        }
        val input = ByteBuffer.wrap(encoded).order(ByteOrder.BIG_ENDIAN)
        val magic = ByteArray(MAGIC.size).also { input.get(it) }
        if (!magic.contentEquals(MAGIC)) throw IOException("Trust snapshot envelope magic is invalid")
        val version = input.int
        if (version != DEVICE_ONLY_VERSION && version != ROOT_AUTHORIZED_VERSION) {
            throw IOException("Trust snapshot envelope version is unsupported")
        }
        val generation = input.long
        if (generation <= 0) throw IOException("Trust snapshot generation is invalid")
        val fingerprint = ByteArray(32).also(input::get)
        if (fingerprint.all { it == 0.toByte() }) {
            throw IOException("Trust snapshot signer fingerprint is invalid")
        }
        val snapshotLength = input.int
        val deviceSignatureLength = input.int
        val rootSignatureLength = if (version == ROOT_AUTHORIZED_VERSION) input.int else 0
        if (snapshotLength !in 1..MAX_SNAPSHOT_BYTES ||
            deviceSignatureLength !in MIN_SIGNATURE_BYTES..MAX_SIGNATURE_BYTES ||
            (version == ROOT_AUTHORIZED_VERSION &&
                rootSignatureLength !in MIN_SIGNATURE_BYTES..MAX_SIGNATURE_BYTES)
        ) {
            throw IOException("Trust snapshot field length is invalid")
        }
        val expectedRemaining = snapshotLength + deviceSignatureLength + rootSignatureLength
        if (input.remaining() != expectedRemaining) {
            throw IOException("Trust snapshot envelope is truncated or has trailing bytes")
        }
        val snapshot = ByteArray(snapshotLength).also { input.get(it) }
        val deviceSignature = ByteArray(deviceSignatureLength).also { input.get(it) }
        val rootSignature = if (version == ROOT_AUTHORIZED_VERSION) {
            ByteArray(rootSignatureLength).also { input.get(it) }
        } else {
            null
        }
        return StoredSnapshot(generation, fingerprint, snapshot, deviceSignature, rootSignature)
    }
}
