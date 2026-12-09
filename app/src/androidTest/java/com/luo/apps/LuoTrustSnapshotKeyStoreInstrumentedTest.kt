package com.luo.apps

import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.Signature
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LuoTrustSnapshotKeyStoreInstrumentedTest {
    @Test
    fun signsRustCompatibleTranscriptWithPinnedDeviceIdentityAndLowS() {
        val identity = LuoDeviceIdentityStore.getOrCreate()
        val accountDigest = ByteArray(32) { (it + 1).toByte() }
        val snapshot = byteArrayOf(0xa1.toByte(), 0x01, 0x01)
        val signatureBytes = LuoDeviceIdentityStore.signTrustSnapshot(accountDigest, snapshot)
        val publicKeyBytes = Base64.decode(identity.publicKeyBase64, Base64.NO_WRAP)
        val validated = LuoDevicePublicKeyBinding.parseP256Spki(publicKeyBytes)
        val account = (ACCOUNT_PREFIX + accountDigest.toHex()).toByteArray(Charsets.US_ASCII)
        val domain = DOMAIN.toByteArray(Charsets.US_ASCII)
        val transcript = ByteBuffer.allocate(domain.size + 1 + 4 + account.size + 4 + snapshot.size)
            .order(ByteOrder.BIG_ENDIAN)
            .put(domain)
            .put(0)
            .putInt(account.size)
            .put(account)
            .putInt(snapshot.size)
            .put(snapshot)
            .array()

        assertTrue(verify(validated.publicKey, transcript, signatureBytes))
        assertTrue(isCanonicalLowS(signatureBytes))
        assertFalse(verify(validated.publicKey, transcript, signatureBytes + byteArrayOf(0)))
        val otherAccount = accountDigest.clone().also { it[0] = (it[0].toInt() xor 1).toByte() }
        val otherAccountText = (ACCOUNT_PREFIX + otherAccount.toHex()).toByteArray(Charsets.US_ASCII)
        val wrongTranscript = ByteBuffer.allocate(domain.size + 1 + 4 + otherAccountText.size + 4 + snapshot.size)
            .order(ByteOrder.BIG_ENDIAN)
            .put(domain)
            .put(0)
            .putInt(otherAccountText.size)
            .put(otherAccountText)
            .putInt(snapshot.size)
            .put(snapshot)
            .array()
        assertFalse(verify(validated.publicKey, wrongTranscript, signatureBytes))
    }

    @Test
    fun rejectsInvalidAccountAndSnapshotBounds() {
        assertThrows(IllegalArgumentException::class.java) {
            LuoDeviceIdentityStore.signTrustSnapshot(ByteArray(31), byteArrayOf(1))
        }
        assertThrows(IllegalArgumentException::class.java) {
            LuoDeviceIdentityStore.signTrustSnapshot(ByteArray(32), byteArrayOf())
        }
        assertThrows(IllegalArgumentException::class.java) {
            LuoDeviceIdentityStore.signTrustSnapshot(ByteArray(32), ByteArray(16 * 1024 + 1))
        }
    }

    private fun verify(key: java.security.PublicKey, transcript: ByteArray, signatureBytes: ByteArray): Boolean =
        try {
            Signature.getInstance("SHA256withECDSA").run {
                initVerify(key)
                update(transcript)
                verify(signatureBytes)
            }
        } catch (_: Exception) {
            false
        }

    private fun isCanonicalLowS(der: ByteArray): Boolean {
        if (der.size !in 8..72 || der[0] != 0x30.toByte()) return false
        var offset = 2
        if (der[offset++].toInt() != 0x02) return false
        val rLength = der[offset++].toInt() and 0xff
        if (rLength == 0 || offset + rLength + 2 > der.size) return false
        offset += rLength
        if (der[offset++].toInt() != 0x02) return false
        val sLength = der[offset++].toInt() and 0xff
        if (sLength == 0 || offset + sLength != der.size) return false
        val s = BigInteger(1, der.copyOfRange(offset, offset + sLength))
        val order = BigInteger("FFFFFFFF00000000FFFFFFFFFFFFFFFFBCE6FAADA7179E84F3B9CAC2FC632551", 16)
        return s.signum() > 0 && s <= order.shiftRight(1)
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private companion object {
        const val ACCOUNT_PREFIX = "luo-account:v1:"
        const val DOMAIN = "LUO-TRUST-SNAPSHOT-v1"
    }
}
