package com.luo.apps

/**
 * A detached, replayable root transition. The payload is the exact deterministic
 * CBOR byte sequence signed by both roots; it must never be decoded and re-encoded
 * by this layer.
 */
internal data class LuoRootRotationRecord(
    val exactPayload: ByteArray,
    val oldRootSignatureDer: ByteArray,
    val newRootSignatureDer: ByteArray,
    val newRootSpkiDer: ByteArray
)

/** Result of replaying a complete history from the immutable genesis root. */
internal data class LuoVerifiedRootHistory(
    val activeRootSpkiDer: ByteArray,
    val rotationSequence: Long
)

/**
 * Replays root history through the production Rust verifier. This object does
 * not persist or establish the genesis anchor: callers must obtain that key and
 * the trusted time from independently authenticated state.
 */
internal object LuoMailRootRotationHistory {
    private const val MAX_ROTATIONS = 256
    private const val MAX_SPKI_BYTES = 512
    private const val MAX_PAYLOAD_BYTES = 16 * 1024
    private const val MAX_SIGNATURE_BYTES = 72

    /**
     * Verifies every transition in order, starting at genesis. Any malformed,
     * skipped, reordered, substituted, or invalidly signed record fails closed.
     * Empty history is valid and returns the genesis root at sequence zero.
     */
    fun verify(
        genesisRootSpkiDer: ByteArray,
        records: List<LuoRootRotationRecord>,
        trustedNowUnixSeconds: Long
    ): LuoVerifiedRootHistory? {
        if (genesisRootSpkiDer.isEmpty() ||
            genesisRootSpkiDer.size > MAX_SPKI_BYTES ||
            records.size > MAX_ROTATIONS ||
            trustedNowUnixSeconds <= 0L
        ) return null

        // Validate the anchor even when there are no rotations; otherwise an
        // empty history could incorrectly bless arbitrary caller-supplied bytes.
        try {
            LuoDevicePublicKeyBinding.parseP256Spki(genesisRootSpkiDer)
        } catch (_: Exception) {
            return null
        }

        var activeRoot = genesisRootSpkiDer.clone()
        var sequence = 0L
        var previousIssuedAt = 0L
        for (record in records) {
            if (record.exactPayload.isEmpty() ||
                record.exactPayload.size > MAX_PAYLOAD_BYTES ||
                record.oldRootSignatureDer.size !in 8..MAX_SIGNATURE_BYTES ||
                record.newRootSignatureDer.size !in 8..MAX_SIGNATURE_BYTES ||
                record.newRootSpkiDer.isEmpty() ||
                record.newRootSpkiDer.size > MAX_SPKI_BYTES ||
                sequence == Long.MAX_VALUE
            ) return null

            try {
                LuoDevicePublicKeyBinding.parseP256Spki(record.newRootSpkiDer)
            } catch (_: Exception) {
                return null
            }

            val verifiedSequence = try {
                LuoMailTrustNative.nativeVerifyRootRotation(
                    genesisRootSpkiDer,
                    activeRoot,
                    record.newRootSpkiDer,
                    record.exactPayload,
                    record.oldRootSignatureDer,
                    record.newRootSignatureDer,
                    sequence,
                    trustedNowUnixSeconds,
                    previousIssuedAt
                )
            } catch (_: Exception) {
                return null
            }
            if (verifiedSequence <= 0L || verifiedSequence < previousIssuedAt) return null
            activeRoot = record.newRootSpkiDer.clone()
            sequence += 1L
            previousIssuedAt = verifiedSequence
        }
        return LuoVerifiedRootHistory(activeRoot, sequence)
    }
}
