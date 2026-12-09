package com.luo.apps

import android.util.Base64
import java.security.MessageDigest

/**
 * Fail-closed application boundary for account-level trust snapshot verification.
 *
 * The active root key and generation floor must come from separately authenticated
 * account history / witness state. The local AtomicFile envelope is never a trust
 * authority, and its generation is compared only after Rust decodes signed bytes.
 */
internal object LuoMailTrustVerifier {
    /** Verifies the root authorization persisted in a version-2 envelope. */
    fun verifyStoredSnapshot(
        stored: LuoTrustSnapshotFileStore.StoredSnapshot,
        authenticatedActiveRootSpkiDer: ByteArray,
        expectedAccountId: String,
        minimumGeneration: Long
    ): Long {
        val rootSignature = stored.accountRootSignatureDer ?: return -1L
        return verifyStoredSnapshot(
            stored,
            rootSignature,
            authenticatedActiveRootSpkiDer,
            expectedAccountId,
            minimumGeneration
        )
    }

    fun verifyStoredSnapshot(
        stored: LuoTrustSnapshotFileStore.StoredSnapshot,
        accountRootSignatureDer: ByteArray,
        authenticatedActiveRootSpkiDer: ByteArray,
        expectedAccountId: String,
        minimumGeneration: Long
    ): Long {
        if (minimumGeneration < 0L || stored.generation <= 0L) return -1L
        if (!LuoAccountIdentity.isValidAccountId(expectedAccountId)) return -1L

        return try {
            val identity = LuoDeviceIdentityStore.loadExisting() ?: return -1L
            val deviceSpki = Base64.decode(identity.publicKeyBase64, Base64.NO_WRAP)
            val deviceFingerprint = MessageDigest.getInstance("SHA-256").digest(deviceSpki)
            if (!MessageDigest.isEqual(deviceFingerprint, stored.signerFingerprint)) return -1L

            val accountDigest = expectedAccountId.removePrefix("luo-account:v1:")
                .chunked(2)
                .map { it.toInt(16).toByte() }
                .toByteArray()
            if (accountDigest.size != 32) return -1L

            val verifiedGeneration = LuoMailTrustNative.nativeVerifyRootAuthorizedTrustSnapshot(
                stored.exactSnapshot,
                stored.signatureDer,
                accountRootSignatureDer,
                deviceSpki,
                authenticatedActiveRootSpkiDer,
                deviceFingerprint,
                accountDigest,
                minimumGeneration
            )
            if (verifiedGeneration <= 0L || verifiedGeneration != stored.generation) -1L
            else verifiedGeneration
        } catch (_: Exception) {
            -1L
        }
    }
}
