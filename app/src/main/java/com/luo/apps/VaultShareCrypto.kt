package com.luo.apps

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.CipherOutputStream
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Portable password-encrypted Vault exchange format.
 * The filename is encrypted as the first field of the authenticated payload.
 */

/**
 * CipherInputStream can suppress some finalization/authentication exceptions on Android/JVM.
 * This stream calls Cipher.doFinal() explicitly at EOF and propagates GCM tag failures.
 */
internal class AuthenticatedCipherInputStream(
    private val source: InputStream,
    private val cipher: Cipher
) : InputStream() {
    private val encryptedBuffer = ByteArray(64 * 1024)
    private var plaintextBuffer = ByteArray(0)
    private var plaintextOffset = 0
    private var finished = false

    override fun read(): Int {
        val one = ByteArray(1)
        val count = read(one, 0, 1)
        return if (count < 0) -1 else one[0].toInt() and 0xff
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        require(offset >= 0 && length >= 0 && offset <= buffer.size - length)
        while (plaintextOffset >= plaintextBuffer.size) {
            if (finished) return -1
            val count = source.read(encryptedBuffer)
            if (count == 0) continue
            try {
                plaintextBuffer = if (count < 0) {
                    finished = true
                    cipher.doFinal() ?: ByteArray(0)
                } else {
                    cipher.update(encryptedBuffer, 0, count) ?: ByteArray(0)
                }
                plaintextOffset = 0
            } catch (failure: Exception) {
                finished = true
                throw java.io.IOException("Encrypted content authentication failed.", failure)
            }
            if (count < 0 && plaintextBuffer.isEmpty()) return -1
        }
        val copied = minOf(length, plaintextBuffer.size - plaintextOffset)
        System.arraycopy(plaintextBuffer, plaintextOffset, buffer, offset, copied)
        plaintextOffset += copied
        return copied
    }

    override fun close() {
        source.close()
    }
}

internal object VaultShareCrypto {
    private val magic = "LUOSHR01".toByteArray(Charsets.US_ASCII)
    private const val version = 1
    private const val iterations = 310_000
    private const val saltBytes = 16
    private const val ivBytes = 12
    private const val maxIterations = 1_000_000
    private const val maxPlaintextBytes = 512L * 1024L * 1024L

    fun encrypt(source: InputStream, destination: OutputStream, passphrase: String, fileName: String) {
        require(passphrase.length >= 12) { "Use a passphrase of at least 12 characters." }
        val random = SecureRandom()
        val salt = ByteArray(saltBytes).also(random::nextBytes)
        val iv = ByteArray(ivBytes).also(random::nextBytes)
        val header = makeHeader(iterations, salt, iv)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, deriveKey(passphrase, salt, iterations), GCMParameterSpec(128, iv))
        cipher.updateAAD(header)
        destination.write(header)
        CipherOutputStream(destination, cipher).use { encrypted ->
            val data = DataOutputStream(encrypted)
            data.writeUTF(fileName.take(512))
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val count = source.read(buffer)
                if (count < 0) break
                total += count
                require(total <= maxPlaintextBytes) { "The share is larger than the supported 512 MB limit." }
                encrypted.write(buffer, 0, count)
            }
        }
    }

    /**
     * Fully authenticates the encrypted stream before returning. Plaintext is written only to
     * the caller's app-private temporary file, and the encrypted filename is returned separately.
     */
    fun decryptToFile(source: InputStream, destination: File, passphrase: String): String {
        try {
            require(passphrase.length >= 12) { "The share passphrase is too short." }
            val input = DataInputStream(BufferedInputStream(source))
            val receivedMagic = ByteArray(magic.size)
            input.readFully(receivedMagic)
            require(receivedMagic.contentEquals(magic)) { "This is not a Luo encrypted share." }
            val receivedVersion = input.readUnsignedByte()
            require(receivedVersion == version) { "This encrypted share version is not supported." }
            val rounds = input.readInt()
            require(rounds in 100_000..maxIterations) { "Encrypted share parameters are invalid." }
            val salt = ByteArray(saltBytes).also(input::readFully)
            val iv = ByteArray(ivBytes).also(input::readFully)
            val header = makeHeader(rounds, salt, iv)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, deriveKey(passphrase, salt, rounds), GCMParameterSpec(128, iv))
            cipher.updateAAD(header)
            AuthenticatedCipherInputStream(input, cipher).use { decrypted ->
                val payload = DataInputStream(decrypted)
                val name = payload.readUTF()
                require(name.isNotBlank() && name.length <= 512) { "Encrypted filename is invalid." }
                FileOutputStream(destination).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val count = payload.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= maxPlaintextBytes) { "The share is larger than the supported 512 MB limit." }
                        output.write(buffer, 0, count)
                    }
                    output.fd.sync()
                }
                return name
            }
        } catch (error: Throwable) {
            destination.delete()
            throw error
        }
    }

    private fun makeHeader(rounds: Int, salt: ByteArray, iv: ByteArray): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.write(magic)
            out.writeByte(version)
            out.writeInt(rounds)
            out.write(salt)
            out.write(iv)
        }
        return bytes.toByteArray()
    }

    private fun deriveKey(passphrase: String, salt: ByteArray, rounds: Int): SecretKeySpec {
        val password = passphrase.toCharArray()
        val spec = PBEKeySpec(password, salt, rounds, 256)
        return try {
            val encoded = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            SecretKeySpec(encoded, "AES")
        } finally {
            spec.clearPassword()
            password.fill('\u0000')
        }
    }
}
