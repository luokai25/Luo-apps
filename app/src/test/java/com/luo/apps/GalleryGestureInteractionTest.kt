package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GalleryGestureInteractionTest {
    @Test fun dropTargetsMapAcrossTheTransientDock() {
        val width = 1000f
        val y = 800f
        val height = 1000f
        assertEquals(GalleryGestureDropTarget.GROUP, galleryGestureDropTarget(50f, y, width, height))
        assertEquals(GalleryGestureDropTarget.FAVORITES, galleryGestureDropTarget(250f, y, width, height))
        assertEquals(GalleryGestureDropTarget.ALBUMS, galleryGestureDropTarget(450f, y, width, height))
        assertEquals(GalleryGestureDropTarget.VAULT, galleryGestureDropTarget(650f, y, width, height))
        assertEquals(GalleryGestureDropTarget.PEOPLE, galleryGestureDropTarget(950f, y, width, height))
    }

    @Test fun dropsOutsideDockAreCancelled() {
        assertNull(galleryGestureDropTarget(500f, 500f, 1000f, 1000f))
        assertNull(galleryGestureDropTarget(500f, 900f, 0f, 1000f))
    }
}
