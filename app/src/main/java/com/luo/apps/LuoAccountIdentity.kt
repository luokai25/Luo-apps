package com.luo.apps

import java.security.MessageDigest

/**
 * Stable, deterministic Luo account identifier derivation.
 *
 * This does not create or store an account root key, authenticate an account,
 * or establish trust. The supplied public key must come from a separately
 * authenticated account-root enrollment protocol.
 */
internal object LuoAccountIdentity {
    private const val DOMAIN = "LUO-ACCOUNT-ROOT-v1"
    private const val PREFIX = "luo-account:v1:"
    private const val MIN_PUBLIC_KEY_BYTES = 32
    private const val MAX_PUBLIC_KEY_BYTES = 4096
    private const val SHA256_HEX_LENGTH = 64

    /** Derives an opaque account ID from the canonical encoded genesis root public key. */
    fun deriveAccountId(genesisRootPublicKey: ByteArray): String {
        require(genesisRootPublicKey.size in MIN_PUBLIC_KEY_BYTES..MAX_PUBLIC_KEY_BYTES) {
            "Account root public key has an unsupported size"
        }
        val domain = DOMAIN.toByteArray(Charsets.UTF_8)
        val digestInput = ByteArray(domain.size + genesisRootPublicKey.size)
        System.arraycopy(domain, 0, digestInput, 0, domain.size)
        System.arraycopy(genesisRootPublicKey, 0, digestInput, domain.size, genesisRootPublicKey.size)
        val digest = MessageDigest.getInstance("SHA-256").digest(digestInput)
        return PREFIX + digest.toHex()
    }

    fun isValidAccountId(value: String): Boolean =
        value.length == PREFIX.length + SHA256_HEX_LENGTH &&
            value.startsWith(PREFIX) &&
            value.substring(PREFIX.length).all { it in '0'..'9' || it in 'a'..'f' }

    /** Fingerprint for comparison in verification UI; not an authentication token. */
    fun fingerprint(genesisRootPublicKey: ByteArray): String =
        deriveAccountId(genesisRootPublicKey).removePrefix(PREFIX).chunked(4).joinToString(" ")

    private fun ByteArray.toHex(): String =
        joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
