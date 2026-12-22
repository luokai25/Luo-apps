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
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Portable password-encrypted Vault exchange format.
 * The filename is encrypted as the first field of the authenticated payload.
 */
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
        var name = ""
        try {
            CipherInputStream(input, cipher).use { decrypted ->
                val payload = DataInputStream(decrypted)
                name = payload.readUTF()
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
            }
            return name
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
