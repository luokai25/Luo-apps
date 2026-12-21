package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class FileNameSafetyTest {
    @Test fun replacesPathSeparatorsAndControlCharacters() {
        assertEquals("folder_name_.txt", uniqueSafeDocumentName("folder/name\u0000.txt", emptySet()))
    }

    @Test fun createsCaseInsensitiveUniqueNameUsingRootLocale() {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale("tr", "TR"))
        try {
            assertEquals("file (1).txt", uniqueSafeDocumentName("file.txt", setOf("FILE.TXT")))
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test fun preservesExtensionWhenShorteningLongNames() {
        val result = uniqueSafeDocumentName("a".repeat(300) + ".document", emptySet())
        assertEquals(240, result.length)
        assertEquals(".document", result.takeLast(9))
    }

    @Test fun replacesBlankAndDotOnlyNames() {
        assertEquals("Imported item", uniqueSafeDocumentName(" ... ", emptySet()))
    }
}
