package com.luo.apps

import org.junit.Assert.assertThrows
import org.junit.Test

class LuoScanSharpnessInputTest {
    @Test fun rejectsDimensionsWhoseProductWouldOverflowAnInt() {
        assertThrows(IllegalArgumentException::class.java) {
            LuoScanSharpness.analyze(ByteArray(0), 65_536, 65_536)
        }
    }

    @Test fun rejectsInputsAboveTheAnalysisWorkBudget() {
        assertThrows(IllegalArgumentException::class.java) {
            LuoScanSharpness.analyze(ByteArray(0), 16_385, 3)
        }
    }

    @Test fun rejectsMismatchedPixelBufferLength() {
        assertThrows(IllegalArgumentException::class.java) {
            LuoScanSharpness.analyze(ByteArray(8), 3, 3)
        }
    }
}
