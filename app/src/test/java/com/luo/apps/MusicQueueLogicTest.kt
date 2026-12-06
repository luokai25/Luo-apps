package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Test

class MusicQueueLogicTest {
    @Test
    fun removesUnavailableUrisAndDuplicateEntries() {
        assertEquals(
            listOf("a", "b"),
            normalizeMusicQueue(listOf("a", "missing", "a", "b"), setOf("a", "b"), null)
        )
    }

    @Test
    fun retainsCurrentTrackAtFrontWhenItWasRemovedFromUpcomingQueue() {
        assertEquals(
            listOf("current", "next"),
            normalizeMusicQueue(listOf("next", "next"), setOf("current", "next"), "current")
        )
    }

    @Test
    fun doesNotMoveCurrentTrackWhenItAlreadyExistsInQueue() {
        assertEquals(
            listOf("first", "current", "last"),
            normalizeMusicQueue(listOf("first", "current", "last"), setOf("first", "current", "last"), "current")
        )
    }

    @Test
    fun returnsEmptyQueueWhenNoRequestedTrackIsAvailable() {
        assertEquals(emptyList<String>(), normalizeMusicQueue(listOf("gone"), emptySet(), null))
    }

    @Test
    fun selectedIndexTracksCurrentItemAndSafelyDefaultsToFirst() {
        assertEquals(1, musicQueueSelectedIndex(listOf("a", "b", "c"), "b"))
        assertEquals(0, musicQueueSelectedIndex(listOf("a", "b", "c"), "missing"))
        assertEquals(0, musicQueueSelectedIndex(emptyList(), null))
    }
}
