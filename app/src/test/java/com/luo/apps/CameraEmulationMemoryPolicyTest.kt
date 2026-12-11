package com.luo.apps

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraEmulationMemoryPolicyTest {
    @Test fun allowsModerateFullResolutionWhenHeapHasHeadroom() {
        assertTrue(cameraEmulationFitsMemory(4000, 3000, 256L * 1024L * 1024L))
    }

    @Test fun rejectsLargeImageThatWouldConsumeTooMuchHeap() {
        assertFalse(cameraEmulationFitsMemory(9248, 6936, 512L * 1024L * 1024L))
    }

    @Test fun rejectsInvalidDimensionsAndUnknownHeap() {
        assertFalse(cameraEmulationFitsMemory(0, 3000, 256L * 1024L * 1024L))
        assertFalse(cameraEmulationFitsMemory(4000, -1, 256L * 1024L * 1024L))
        assertFalse(cameraEmulationFitsMemory(4000, 3000, 0L))
    }

    @Test fun neverAppliesMinimumBudgetToTinyHeaps() {
        assertFalse(cameraEmulationFitsMemory(3000, 2000, 48L * 1024L * 1024L))
    }
}
