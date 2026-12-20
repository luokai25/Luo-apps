package com.luo.apps

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LuoPdfHeaderValidationTest {
    @Test fun acceptsPdfHeaderAtStart() {
        assertTrue(hasLuoPdfHeader("%PDF-1.7\n".toByteArray(Charsets.US_ASCII)))
    }

    @Test fun acceptsPermittedLeadingBytesWithinFirstKilobyte() {
        val prefix = ByteArray(100) { 0x20 }
        val header = "%PDF-1.4".toByteArray(Charsets.US_ASCII)
        header.copyInto(prefix, 92)
        assertTrue(hasLuoPdfHeader(prefix))
    }

    @Test fun rejectsMissingAndTruncatedHeaders() {
        assertFalse(hasLuoPdfHeader(ByteArray(0)))
        assertFalse(hasLuoPdfHeader("%PD".toByteArray(Charsets.US_ASCII)))
        assertFalse(hasLuoPdfHeader("not a pdf document".toByteArray(Charsets.US_ASCII)))
    }

    @Test fun rejectsHeaderBeyondFirstKilobyte() {
        val bytes = ByteArray(1032) { 0x20 }
        "%PDF-1.7".toByteArray(Charsets.US_ASCII).copyInto(bytes, 1024)
        assertFalse(hasLuoPdfHeader(bytes))
    }
}
