package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LuoAccountIdentityTest {
    @Test
    fun derivesStableAccountIdFromSameRootPublicKey() {
        val key = ByteArray(65) { it.toByte() }
        assertEquals(
            LuoAccountIdentity.deriveAccountId(key),
            LuoAccountIdentity.deriveAccountId(key.copyOf())
        )
    }

    @Test
    fun differentRootPublicKeysProduceDifferentAccountIds() {
        val first = ByteArray(65) { it.toByte() }
        val second = first.copyOf().also { it[it.lastIndex] = (it.last() + 1).toByte() }
        assertNotEquals(
            LuoAccountIdentity.deriveAccountId(first),
            LuoAccountIdentity.deriveAccountId(second)
        )
    }

    @Test
    fun accountIdHasVersionedPrefixAndCanonicalLowercaseHex() {
        val id = LuoAccountIdentity.deriveAccountId(ByteArray(65) { 7 })
        assertTrue(id.startsWith("luo-account:v1:"))
        assertTrue(LuoAccountIdentity.isValidAccountId(id))
        assertFalse(LuoAccountIdentity.isValidAccountId(id.uppercase()))
        assertFalse(LuoAccountIdentity.isValidAccountId(id.replace("v1:", "v2:")))
        assertFalse(LuoAccountIdentity.isValidAccountId(id + "0"))
    }

    @Test
    fun fingerprintIsStableAndGroupedForHumanComparison() {
        val key = ByteArray(65) { 3 }
        val fingerprint = LuoAccountIdentity.fingerprint(key)
        assertEquals(16, fingerprint.split(" ").size)
        assertEquals(fingerprint, LuoAccountIdentity.fingerprint(key.copyOf()))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsTooShortPublicKeyEncoding() {
        LuoAccountIdentity.deriveAccountId(ByteArray(31))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOversizedPublicKeyEncoding() {
        LuoAccountIdentity.deriveAccountId(ByteArray(4097))
    }
}
