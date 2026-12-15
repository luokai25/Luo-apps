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

class GalleryViewerSwipeNavigationTest {
    @Test fun swipeLeftAdvancesToNextItem() {
        assertEquals(2, galleryViewerSwipeNextIndex(1, 4, -120f))
    }

    @Test fun swipeRightReturnsToPreviousItem() {
        assertEquals(0, galleryViewerSwipeNextIndex(1, 4, 120f))
    }

    @Test fun swipeLeftAtLastItemDoesNotWrap() {
        assertNull(galleryViewerSwipeNextIndex(3, 4, -120f))
    }

    @Test fun swipeRightAtFirstItemDoesNotWrap() {
        assertNull(galleryViewerSwipeNextIndex(0, 4, 120f))
    }

    @Test fun emptyLibraryHasNoSwipeTarget() {
        assertNull(galleryViewerSwipeNextIndex(0, 0, -120f))
    }

    @Test fun invalidCurrentIndexHasNoSwipeTarget() {
        assertNull(galleryViewerSwipeNextIndex(-1, 4, -120f))
        assertNull(galleryViewerSwipeNextIndex(4, 4, 120f))
    }

    @Test fun zeroDistanceDoesNotNavigate() {
        assertNull(galleryViewerSwipeNextIndex(1, 4, 0f))
    }

    @Test fun nonFiniteDistanceDoesNotNavigate() {
        assertNull(galleryViewerSwipeNextIndex(1, 4, Float.NaN))
        assertNull(galleryViewerSwipeNextIndex(1, 4, Float.POSITIVE_INFINITY))
        assertNull(galleryViewerSwipeNextIndex(1, 4, Float.NEGATIVE_INFINITY))
    }
}
