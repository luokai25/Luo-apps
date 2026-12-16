package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LuoInstrumentsCatalogTest {
    @Test
    fun catalogueContainsOnlyPianoAndGuitar() {
        assertEquals(listOf("grand-piano", "acoustic-guitar"), luoInstruments.map { it.id })
        assertEquals(2, luoInstruments.map { it.id }.distinct().size)
        assertEquals(2, luoInstruments.map { it.name }.distinct().size)
    }

    @Test
    fun bothInstrumentsHavePlayableMetadata() {
        luoInstruments.forEach { instrument ->
            assertTrue(instrument.id.isNotBlank())
            assertTrue(instrument.name.isNotBlank())
            assertTrue(instrument.description.isNotBlank())
            assertTrue(instrument.range.isNotBlank())
            assertTrue(instrument.icon.isNotBlank())
        }
    }

    @Test
    fun catalogueContainsOnlyTheTwoRequestedFamilies() {
        assertEquals(setOf(InstrumentFamily.KEYS, InstrumentFamily.STRINGS), luoInstruments.map { it.family }.toSet())
    }

    @Test
    fun pianoKeyboardCoversTheRealA0ToC8Range() {
        assertEquals(21, pianoKeyPitch(0, 0))
        assertEquals(44, pianoKeyPitch(0, 23))
        assertEquals(93, pianoKeyPitch(6, 0))
        assertEquals(108, pianoKeyPitch(6, 15))
        assertEquals(21, pianoKeyPitch(-1, 0))
        assertEquals(93, pianoKeyPitch(7, 0))
    }

    @Test
    fun acousticGuitarUsesStandardSixStringTuningFromLowToHigh() {
        val guitar = luoInstruments.single { it.id == "acoustic-guitar" }
        assertEquals(listOf(40, 45, 50, 55, 59, 64), instrumentStringNotes(guitar))
    }

    @Test
    fun guitarBoardRowsRouteToTheCorrectPhysicalStringChannels() {
        assertEquals(listOf(7, 6, 5, 4, 3, 2), (0..5).map(::guitarSfzChannelForStringRow))
        assertEquals(2, guitarSfzChannelForStringRow(-1))
        assertEquals(7, guitarSfzChannelForStringRow(6))
    }

    @Test
    fun guitarFretPitchesRiseByOneSemitonePerFret() {
        val openStrings = listOf(40, 45, 50, 55, 59, 64)
        openStrings.forEach { open ->
            for (fret in 0..12) {
                assertEquals(open + fret, guitarFretPitch(open, fret))
            }
            assertEquals(open, guitarFretPitch(open, -1))
            assertEquals(open + 12, guitarFretPitch(open, 13))
        }
    }
}
