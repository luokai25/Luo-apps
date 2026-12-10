package com.luo.apps

/** Incremental SHA-256 helper so large files can be verified without buffering them in memory. */
internal class Sha256Digest {
    private val digest = java.security.MessageDigest.getInstance("SHA-256")

    fun update(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset) {
        require(offset >= 0 && length >= 0 && offset + length <= bytes.size)
        digest.update(bytes, offset, length)
    }

    fun finishHex(): String = digest.digest().joinToString("") { byte -> "%02x".format(byte) }
}
