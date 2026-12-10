package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Test

class Sha256DigestTest {
    @Test fun matchesTheKnownSha256VectorForAbc() {
        val digest = Sha256Digest()
        digest.update("abc".toByteArray(Charsets.UTF_8))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", digest.finishHex())
    }

    @Test fun incrementalChunksMatchSingleChunkHash() {
        val bytes = "Luo Files integrity check".toByteArray(Charsets.UTF_8)
        val single = Sha256Digest().apply { update(bytes) }.finishHex()
        val chunked = Sha256Digest().apply {
            update(bytes, 0, 4)
            update(bytes, 4, 7)
            update(bytes, 11, bytes.size - 11)
        }.finishHex()
        assertEquals(single, chunked)
    }

    @Test fun emptyInputHasTheStandardSha256Digest() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", Sha256Digest().finishHex())
    }
}
