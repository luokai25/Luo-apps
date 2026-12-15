package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GallerySlideshowTest {
    @Test fun emptyLibraryHasNoNextIndex() {
        assertNull(galleryNextSlideshowIndex(0, 0))
    }

    @Test fun missingCurrentItemStartsAtFirstPhoto() {
        assertEquals(0, galleryNextSlideshowIndex(-1, 4))
    }

    @Test fun advancesToNextPhoto() {
        assertEquals(2, galleryNextSlideshowIndex(1, 4))
    }

    @Test fun wrapsAtEnd() {
        assertEquals(0, galleryNextSlideshowIndex(3, 4))
    }
}
