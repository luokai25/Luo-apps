package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.Locale

class LuoBatchRenameTest {
    @Test fun expandsPlaceholdersAndPreservesExtensionsByDefault() {
        val result = LuoBatchRename.preview(
            selectedNames = listOf("scan.jpg", "receipt.pdf"),
            allExistingNames = listOf("scan.jpg", "receipt.pdf", "other.png"),
            pattern = "Luo-{n}-{name}",
            startNumber = 7,
            numberWidth = 3
        )
        assertEquals(listOf("Luo-007-scan.jpg", "Luo-008-receipt.pdf"), result.map { it.newName })
        assertTrue(result.all { it.error == null })
    }

    @Test fun explicitExtensionPlaceholderDoesNotDuplicateExtension() {
        val result = LuoBatchRename.preview(
            listOf("photo.jpeg"),
            listOf("photo.jpeg"),
            "{name}-{n}.{ext}",
            startNumber = 2
        ).single()
        assertEquals("photo-2.jpeg", result.newName)
    }

    @Test fun reportsExistingAndGeneratedNameCollisions() {
        val existing = LuoBatchRename.preview(
            listOf("a.jpg", "b.jpg"),
            listOf("a.jpg", "b.jpg", "Luo-1.jpg"),
            "Luo-{n}",
        )
        assertEquals("Another file already uses this name.", existing[0].error)
        assertEquals("Luo-2.jpg", existing[1].newName)

        val duplicate = LuoBatchRename.preview(
            listOf("same.jpg", "other.jpg"),
            listOf("same.jpg", "other.jpg"),
            "{ext}"
        )
        assertEquals("Two selected files would receive the same name.", duplicate[1].error)
    }

    @Test fun doesNotRenameIntoAnotherSelectedFilesOriginalName() {
        val result = LuoBatchRename.preview(
            selectedNames = listOf("1.jpg", "2.jpg"),
            allExistingNames = listOf("1.jpg", "2.jpg"),
            pattern = "{n}",
            startNumber = 2
        )
        assertEquals("Another file already uses this name.", result[0].error)
    }

    @Test fun rejectsUnsupportedPlaceholdersAndUnsafeNames() {
        assertThrows(IllegalArgumentException::class.java) {
            LuoBatchRename.preview(listOf("a.txt"), listOf("a.txt"), "{name}-{date}")
        }
        val unsafe = LuoBatchRename.preview(
            listOf("a.txt"), listOf("a.txt"), "{name}/../escape"
        ).single()
        assertTrue(unsafe.error!!.contains("unsupported characters"))
        assertNull(unsafe.newName)
    }

    @Test fun rejectsDuplicateSelectionAndInvalidNumberSettings() {
        assertThrows(IllegalArgumentException::class.java) {
            LuoBatchRename.preview(listOf("a.txt", "A.TXT"), listOf("a.txt", "A.TXT"), "{name}-{n}")
        }
        assertThrows(IllegalArgumentException::class.java) {
            LuoBatchRename.preview(listOf("a.txt"), listOf("a.txt"), "{name}-{n}", numberWidth = 7)
        }
    }

    @Test fun collisionChecksDoNotDependOnDeviceLocale() {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale("tr", "TR"))
        try {
            val result = LuoBatchRename.preview(
                selectedNames = listOf("I.txt"),
                allExistingNames = listOf("I.txt", "i-1.txt"),
                pattern = "{name}-{n}"
            ).single()
            assertEquals("Another file already uses this name.", result.error)
            assertNull(result.newName)
        } finally {
            Locale.setDefault(previous)
        }
    }
}
