package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Test

class CameraExposureTest {
    @Test fun convertsPositiveAndNegativeCompensationStepsToEv() {
        assertEquals(1.5f, cameraExposureIndexToEv(3, 1, 2), 0.0001f)
        assertEquals(-2.0f, cameraExposureIndexToEv(-4, 1, 2), 0.0001f)
    }

    @Test fun zeroIndexIsNeutralExposure() {
        assertEquals(0f, cameraExposureIndexToEv(0, 1, 3), 0.0001f)
    }

    @Test fun invalidRationalDenominatorDoesNotCrash() {
        assertEquals(0f, cameraExposureIndexToEv(4, 1, 0), 0.0001f)
    }
}
