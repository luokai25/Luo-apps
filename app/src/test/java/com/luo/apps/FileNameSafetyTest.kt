package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FileNameSafetyTest {
    @Test fun addsNumberBeforeExtensionWhenNameAlreadyExists() {
        assertEquals("report (1).pdf", uniqueSafeDocumentName("report.pdf", setOf("report.pdf")))
    }

    @Test fun avoidsCaseInsensitiveCollisionsAcrossProviders() {
        assertEquals("Photo (1).JPG", uniqueSafeDocumentName("Photo.JPG", setOf("photo.jpg")))
    }

    @Test fun sanitizesSeparatorsAndControlCharacters() {
        assertEquals("folder_name_.txt", uniqueSafeDocumentName("folder/name\u0001.txt", emptySet()))
    }

    @Test fun limitsVeryLongNames() {
        val result = uniqueSafeDocumentName("a".repeat(500) + ".txt", emptySet())
        assertTrue(result.length <= 240)
        assertTrue(result.endsWith(".txt"))
    }

    @Test fun fallsBackForEmptyNames() {
        assertEquals("Imported item", uniqueSafeDocumentName(" ... ", emptySet()))
    }
    @Test fun preservesHiddenFileNames() {
        assertEquals(".nomedia", uniqueSafeDocumentName(".nomedia", emptySet()))
    }

}
