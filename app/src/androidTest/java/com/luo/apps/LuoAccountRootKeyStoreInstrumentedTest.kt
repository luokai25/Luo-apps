package com.luo.apps

import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.spec.ECGenParameterSpec

@RunWith(AndroidJUnit4::class)
class LuoAccountRootKeyStoreInstrumentedTest {
    @Test
    fun genesisRootIsStableNonExportableAndSignsOnlyItsAccount() {
        val root = LuoAccountRootKeyStore.loadGenesisRoot()
            ?: LuoAccountRootKeyStore.createGenesisRoot()
        val loaded = LuoAccountRootKeyStore.loadGenesisRoot()
        assertNotNull(loaded)
        loaded ?: throw AssertionError("Account Root did not load")

        assertEquals(root.accountId, loaded.accountId)
        assertEquals(root.fingerprint, loaded.fingerprint)
        assertEquals(LuoAccountRootKeyStore.SIGNATURE_PROFILE, "ECDSA_SECP256R1_SHA256")

        val publicKeySpki = Base64.decode(loaded.publicKeyBase64, Base64.NO_WRAP)
        assertEquals(
            loaded.accountId,
            LuoAccountIdentity.deriveAccountId(publicKeySpki)
        )
        assertTrue(LuoDevicePublicKeyBinding.parseP256Spki(publicKeySpki).publicKey.algorithm == "EC")

        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val rootEntry = keyStore.getEntry("luo.mail.account-root.p256.v1", null)
            as? KeyStore.PrivateKeyEntry
            ?: throw AssertionError("Genesis Account Root private-key entry is unavailable")
        assertEquals("Account Root private key must be non-exportable", null, rootEntry.privateKey.encoded)

        val deviceIdentity = LuoDeviceIdentityStore.getOrCreate()
        val devicePublicKeySpki = Base64.decode(deviceIdentity.publicKeyBase64, Base64.NO_WRAP)
        assertFalse(
            "Account Root and device identity must use distinct keypairs",
            publicKeySpki.contentEquals(devicePublicKeySpki)
        )

        val statement = "luo-account-root-v1 enrollment authorization probe".toByteArray()
        val signature = LuoAccountRootKeyStore.signRootStatement(loaded.accountId, statement)
        assertTrue(
            LuoAccountRootKeyStore.verifyRootStatement(publicKeySpki, statement, signature)
        )
        assertFalse(
            LuoAccountRootKeyStore.verifyRootStatement(
                publicKeySpki,
                statement + byteArrayOf(0x01),
                signature
            )
        )
        assertFalse(
            LuoAccountRootKeyStore.verifyRootStatement(publicKeySpki, statement, signature + byteArrayOf(0x00))
        )
        val otherRootPublicKey = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"))
        }.generateKeyPair().public.encoded
        assertFalse(
            LuoAccountRootKeyStore.verifyRootStatement(otherRootPublicKey, statement, signature)
        )
        assertThrows(IllegalArgumentException::class.java) {
            LuoAccountRootKeyStore.signRootStatement("luo-account:v1:" + "0".repeat(64), statement)
        }
        assertThrows(IllegalStateException::class.java) {
            LuoAccountRootKeyStore.createGenesisRoot()
        }
    }
}
