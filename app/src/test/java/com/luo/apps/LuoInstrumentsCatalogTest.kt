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
}
