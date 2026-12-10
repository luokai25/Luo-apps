package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Test

class RecorderWaveformTest {
    @Test fun silenceProducesZero() = assertEquals(0f, normalizeRecorderAmplitude(0), 0.0001f)
    @Test fun fullScaleProducesOne() = assertEquals(1f, normalizeRecorderAmplitude(32767), 0.0001f)
    @Test fun amplitudeIsClampedToSupportedRange() {
        assertEquals(0f, normalizeRecorderAmplitude(-20), 0.0001f)
        assertEquals(1f, normalizeRecorderAmplitude(50000), 0.0001f)
    }
    @Test fun midpointUsesSmoothSquareRootScale() = assertEquals(kotlin.math.sqrt(0.5f), normalizeRecorderAmplitude(16383), 0.001f)
}
