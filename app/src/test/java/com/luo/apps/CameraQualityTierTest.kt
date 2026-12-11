package com.luo.apps

import android.hardware.camera2.CameraMetadata
import org.junit.Assert.assertEquals
import org.junit.Test

class CameraQualityTierTest {
    @Test fun rawAndManualSensorCapabilitiesEnableProfessionalTier() {
        assertEquals(
            CameraQualityTier.PROFESSIONAL,
            CameraQualityTier.from(
                hardwareLevel = CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED,
                supportsRaw = true,
                supportsManualSensor = true,
                supportsOpticalStabilization = false,
                supportsHardwareNoiseReduction = false,
                supportsBurstCapture = false
            )
        )
    }

    @Test fun fullHardwareLevelEnablesAdvancedTierWithoutRaw() {
        assertEquals(
            CameraQualityTier.ADVANCED,
            CameraQualityTier.from(
                hardwareLevel = CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_FULL,
                supportsRaw = false,
                supportsManualSensor = false,
                supportsOpticalStabilization = false,
                supportsHardwareNoiseReduction = false,
                supportsBurstCapture = false
            )
        )
    }

    @Test fun opticalStabilizationAndNoiseReductionCanEnableAdvancedTier() {
        assertEquals(
            CameraQualityTier.ADVANCED,
            CameraQualityTier.from(
                hardwareLevel = CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED,
                supportsRaw = false,
                supportsManualSensor = false,
                supportsOpticalStabilization = true,
                supportsHardwareNoiseReduction = true,
                supportsBurstCapture = true
            )
        )
    }

    @Test fun megapixelCountAloneDoesNotClaimAdvancedHardware() {
        assertEquals(
            CameraQualityTier.STANDARD,
            CameraQualityTier.from(
                hardwareLevel = CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED,
                supportsRaw = false,
                supportsManualSensor = false,
                supportsOpticalStabilization = false,
                supportsHardwareNoiseReduction = true,
                supportsBurstCapture = false
            )
        )
    }

    @Test fun legacySmallSensorRemainsStandard() {
        assertEquals(
            CameraQualityTier.STANDARD,
            CameraQualityTier.from(
                hardwareLevel = CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY,
                supportsRaw = false,
                supportsManualSensor = false,
                supportsOpticalStabilization = false,
                supportsHardwareNoiseReduction = true,
                supportsBurstCapture = true
            )
        )
    }
}
