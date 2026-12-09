package com.luo.apps

import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.security.MessageDigest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LuoDevicePublicKeyBindingTest {
    private fun keyPair(curve: String = "secp256r1") =
        KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec(curve))
        }.generateKeyPair()

    @Test
    fun acceptsCanonicalP256SpkiAndDerivesExactSha256DeviceId() {
        val spki = keyPair().public.encoded
        val validated = LuoDevicePublicKeyBinding.parseP256Spki(spki)
        assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(spki), validated.spkiSha256)
        assertArrayEquals(spki, validated.publicKey.encoded)
    }

    @Test
    fun validatesDeviceIdAgainstExactSpkiBytes() {
        val spki = keyPair().public.encoded
        val id = MessageDigest.getInstance("SHA-256").digest(spki)
        val validated = LuoDevicePublicKeyBinding.validateDeviceId(id, spki)
        assertArrayEquals(id, validated.spkiSha256)
    }

    @Test
    fun rejectsMismatchedDeviceId() {
        val spki = keyPair().public.encoded
        assertThrows(IllegalArgumentException::class.java) {
            LuoDevicePublicKeyBinding.validateDeviceId(ByteArray(32), spki)
        }
    }

    @Test
    fun rejectsOffCurveP256Point() {
        val malformedSpki = keyPair().public.encoded.copyOf()
        for (index in malformedSpki.size - 64 until malformedSpki.size) {
            malformedSpki[index] = 0
        }
        assertThrows(IllegalArgumentException::class.java) {
            LuoDevicePublicKeyBinding.parseP256Spki(malformedSpki)
        }
    }

    @Test
    fun rejectsP384Key() {
        val spki = keyPair("secp384r1").public.encoded
        assertThrows(IllegalArgumentException::class.java) {
            LuoDevicePublicKeyBinding.parseP256Spki(spki)
        }
    }

    @Test
    fun rejectsMalformedAndOversizedSpki() {
        assertThrows(IllegalArgumentException::class.java) {
            LuoDevicePublicKeyBinding.parseP256Spki(byteArrayOf(0x30, 0x01, 0x00))
        }
        assertThrows(IllegalArgumentException::class.java) {
            LuoDevicePublicKeyBinding.parseP256Spki(ByteArray(513))
        }
    }

    @Test
    fun rejectsNonThirtyTwoByteDeviceId() {
        assertThrows(IllegalArgumentException::class.java) {
            LuoDevicePublicKeyBinding.validateDeviceId(ByteArray(31), keyPair().public.encoded)
        }
    }
}
