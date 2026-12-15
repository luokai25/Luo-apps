package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LuoInstrumentsCatalogTest {
    @Test
    fun catalogueHasTwentyFiveDistinctInstruments() {
        assertEquals(25, luoInstruments.size)
        assertEquals(25, luoInstruments.map { it.id }.distinct().size)
        assertEquals(25, luoInstruments.map { it.name }.distinct().size)
    }

    @Test
    fun everyInstrumentHasPlayableMetadata() {
        luoInstruments.forEach { instrument ->
            assertTrue(instrument.id.isNotBlank())
            assertTrue(instrument.name.isNotBlank())
            assertTrue(instrument.description.isNotBlank())
            assertTrue(instrument.range.isNotBlank())
            assertTrue(instrument.icon.isNotBlank())
        }
    }

    @Test
    fun allFiveInstrumentFamiliesAreRepresented() {
        assertEquals(5, luoInstruments.map { it.family }.distinct().size)
    }
}
