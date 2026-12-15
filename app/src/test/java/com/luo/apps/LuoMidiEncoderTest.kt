package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LuoMidiEncoderTest {
    @Test
    fun writesStandardMidiFormatZeroHeaderAndTrack() {
        val bytes = LuoMidiEncoder.encode(listOf(LuoMidiNote(60, 0, 500)), 120)
        assertEquals("MThd", String(bytes.copyOfRange(0, 4), Charsets.US_ASCII))
        assertEquals(0, bytes[8].toInt())
        assertEquals(1, bytes[11].toInt())
        assertEquals("MTrk", String(bytes.copyOfRange(14, 18), Charsets.US_ASCII))
        assertTrue(bytes.size > 24)
    }

    @Test
    fun exportsNoteOnAndNoteOffWithCorrectPitch() {
        val bytes = LuoMidiEncoder.encode(listOf(LuoMidiNote(64, 0, 500, 110)), 120)
        val payload = bytes.drop(22).map { it.toInt() and 0xFF }
        assertTrue(payload.contains(0x90))
        assertTrue(payload.contains(64))
        assertTrue(payload.contains(110))
        assertTrue(payload.contains(0x80))
    }

    @Test
    fun supportsPolyphonicNotesAndTempoValidation() {
        val bytes = LuoMidiEncoder.encode(
            listOf(LuoMidiNote(60, 0, 500), LuoMidiNote(64, 120, 360), LuoMidiNote(67, 240, 240)),
            96
        )
        assertEquals(3, bytes.count { (it.toInt() and 0xF0) == 0x90 })
        assertTrue(runCatching { LuoMidiEncoder.encode(listOf(LuoMidiNote(60, 0, 200)), 0) }.isFailure)
    }
}
