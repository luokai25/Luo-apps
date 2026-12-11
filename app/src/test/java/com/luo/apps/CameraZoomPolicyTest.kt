package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Test

class CameraZoomPolicyTest {
    @Test fun pinchInMultipliesCurrentGestureZoom() {
        assertEquals(2.4f, nextCameraZoom(2f, 1.2f, 1f, 8f), 0.001f)
    }

    @Test fun pinchOutMultipliesCurrentGestureZoom() {
        assertEquals(1.5f, nextCameraZoom(3f, 0.5f, 1f, 8f), 0.001f)
    }

    @Test fun clampsToCameraZoomRange() {
        assertEquals(8f, nextCameraZoom(7f, 2f, 1f, 8f), 0.001f)
        assertEquals(1f, nextCameraZoom(1.2f, 0.5f, 1f, 8f), 0.001f)
    }

    @Test fun ignoresNonFiniteGestureAndInvalidRange() {
        assertEquals(2f, nextCameraZoom(2f, Float.NaN, 1f, 8f), 0.001f)
        assertEquals(2f, nextCameraZoom(2f, 1.5f, 9f, 1f), 0.001f)
    }

    @Test fun fallsBackForNonFiniteCurrentZoom() {
        assertEquals(1.2f, nextCameraZoom(Float.NaN, 1.2f, 1f, 8f), 0.001f)
    }
}


class CameraExposureLabelTest {
    @Test fun formatsPositiveExposureInEv() {
        assertEquals("+1.0 EV", cameraExposureEvLabel(2, 0.5f))
    }

    @Test fun formatsNegativeExposureInEv() {
        assertEquals("-1.5 EV", cameraExposureEvLabel(-3, 0.5f))
    }

    @Test fun formatsZeroAndUnsupportedStepsSafely() {
        assertEquals("0.0 EV", cameraExposureEvLabel(0, 0.5f))
        assertEquals("0.0 EV", cameraExposureEvLabel(3, 0f))
        assertEquals("0.0 EV", cameraExposureEvLabel(3, Float.NaN))
    }
}
