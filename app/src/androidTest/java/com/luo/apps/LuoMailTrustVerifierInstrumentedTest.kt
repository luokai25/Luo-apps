package com.luo.apps

import android.content.Context
import android.util.Base64
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.spec.ECGenParameterSpec

@RunWith(AndroidJUnit4::class)
class LuoMailTrustVerifierInstrumentedTest {
    private fun sha256(value: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(value)

    private fun accountDigest(accountId: String): ByteArray =
        accountId.removePrefix("luo-account:v1:")
            .chunked(2)
            .map { it.toInt(16).toByte() }
            .toByteArray()

    private fun cborUInt(out: DataOutputStream, value: Int) {
        require(value >= 0)
        if (value < 24) out.writeByte(value)
        else {
            out.writeByte(0x18)
            out.writeByte(value)
        }
    }

    private fun cborBytes(out: DataOutputStream, value: ByteArray) {
        if (value.size < 24) out.writeByte(0x40 or value.size)
        else {
            require(value.size <= 255)
            out.writeByte(0x58)
            out.writeByte(value.size)
        }
        out.write(value)
    }

    private fun trustSnapshot(account: ByteArray, activeRootFingerprint: ByteArray): ByteArray {
        require(account.size == 32 && activeRootFingerprint.size == 32)
        return ByteArrayOutputStream().use { bytes ->
            DataOutputStream(bytes).use { out ->
                out.writeByte(0xac) // deterministic map with twelve ascending integer keys
                cborUInt(out, 1); cborUInt(out, 2)
                cborUInt(out, 2); cborBytes(out, account)
                cborUInt(out, 3); cborBytes(out, activeRootFingerprint)
                cborUInt(out, 4); cborUInt(out, 0)
                cborUInt(out, 5); cborUInt(out, 0)
                cborUInt(out, 6); cborUInt(out, 1)
                cborUInt(out, 7); cborUInt(out, 0)
                cborUInt(out, 8); cborBytes(out, ByteArray(32))
                cborUInt(out, 9); cborUInt(out, 0)
                cborUInt(out, 10); cborUInt(out, 0)
                cborUInt(out, 11); cborBytes(out, ByteArray(32))
                cborUInt(out, 12); out.writeByte(0x80)
                out.flush()
            }
            bytes.toByteArray()
        }
    }

    private fun differentRootSpki(): ByteArray {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec("secp256r1"))
        return generator.generateKeyPair().public.encoded
    }

    @Test
    fun appNativeVerifierRequiresBothSignaturesAndAuthenticatedBindings() {
        val root = LuoAccountRootKeyStore.loadGenesisRoot()
            ?: LuoAccountRootKeyStore.createGenesisRoot()
        val accountId = root.accountId
        val account = accountDigest(accountId)
        val rootSpki = Base64.decode(root.publicKeyBase64, Base64.NO_WRAP)
        val rootFingerprint = sha256(rootSpki)

        val device = LuoDeviceIdentityStore.getOrCreate()
        val deviceSpki = Base64.decode(device.publicKeyBase64, Base64.NO_WRAP)
        val deviceFingerprint = sha256(deviceSpki)

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val storageDirectory = File(context.noBackupFilesDir, "luo-mail")
        storageDirectory.deleteRecursively()
        try {
            val snapshot = trustSnapshot(account, rootFingerprint)
            val stored = LuoTrustSnapshotFileStore.writeGenesisRootAuthorized(
                context,
                accountId,
                1L,
                snapshot
            )
            val restored = LuoTrustSnapshotFileStore.readUnverified(context)
                ?: throw AssertionError("Root-authorized snapshot was not restored")
            assertEquals(
                "The version-2 envelope must preserve the root authorization signature",
                true,
                restored.accountRootSignatureDer?.contentEquals(stored.accountRootSignatureDer ?: byteArrayOf())
            )
            assertEquals(
                "The production app bridge must verify persisted device and genesis-root signatures",
                1L,
                LuoMailTrustVerifier.verifyStoredSnapshot(restored, rootSpki, accountId, 1L)
            )
            assertEquals(
                "A device signature cannot substitute for account-root authorization",
                -1L,
                LuoMailTrustVerifier.verifyStoredSnapshot(
                    restored.copy(accountRootSignatureDer = restored.signatureDer),
                    rootSpki,
                    accountId,
                    1L
                )
            )
            assertEquals(
                "An untrusted replacement root key must be rejected",
                -1L,
                LuoMailTrustVerifier.verifyStoredSnapshot(
                    restored, differentRootSpki(), accountId, 1L
                )
            )
            assertEquals(
                "The external generation floor must reject rollback",
                -1L,
                LuoMailTrustVerifier.verifyStoredSnapshot(restored, rootSpki, accountId, 2L)
            )
            assertEquals(
                "The envelope generation must match the generation decoded from signed CBOR",
                -1L,
                LuoMailTrustVerifier.verifyStoredSnapshot(
                    restored.copy(generation = 2L), rootSpki, accountId, 1L
                )
            )
            val changedBytes = restored.exactSnapshot.clone()
            changedBytes[changedBytes.lastIndex] = 0x01
            assertEquals(
                "Modified snapshot bytes must fail closed",
                -1L,
                LuoMailTrustVerifier.verifyStoredSnapshot(
                    restored.copy(exactSnapshot = changedBytes), rootSpki, accountId, 1L
                )
            )
        } finally {
            storageDirectory.deleteRecursively()
        }

        val differentRootGenerator = KeyPairGenerator.getInstance("EC")
        differentRootGenerator.initialize(ECGenParameterSpec("secp256r1"))
        val differentRootSpki = differentRootGenerator.generateKeyPair().public.encoded
        assertEquals(
            "An untrusted replacement root key must be rejected",
            -1L,
            LuoMailTrustVerifier.verifyStoredSnapshot(
                stored, rootSignature, differentRootSpki, accountId, 1L
            )
        )
        assertEquals(
            "The external generation floor must reject rollback",
            -1L,
            LuoMailTrustVerifier.verifyStoredSnapshot(
                stored, rootSignature, rootSpki, accountId, 2L
            )
        )
        assertEquals(
            "The envelope generation must match the generation decoded from signed CBOR",
            -1L,
            LuoMailTrustVerifier.verifyStoredSnapshot(
                stored.copy(generation = 2L), rootSignature, rootSpki, accountId, 1L
            )
        )
        val changedBytes = snapshot.clone()
        changedBytes[changedBytes.lastIndex] = 0x01
        assertEquals(
            "Modified snapshot bytes must fail closed",
            -1L,
            LuoMailTrustVerifier.verifyStoredSnapshot(
                stored.copy(exactSnapshot = changedBytes), rootSignature, rootSpki, accountId, 1L
            )
        )
    }
}
