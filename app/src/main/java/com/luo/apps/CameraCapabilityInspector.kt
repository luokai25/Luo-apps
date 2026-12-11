package com.luo.apps

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.graphics.ImageFormat
import android.hardware.camera2.params.StreamConfigurationMap
import android.util.Size
import androidx.camera.core.CameraSelector

/**
 * Read-only description of what the physical camera actually exposes.
 *
 * This is deliberately capability-driven: Luo Camera must never advertise RAW,
 * optical stabilization, or manual capture when the device does not expose it.
 */
internal data class CameraCapabilitySnapshot(
    val cameraId: String,
    val lensFacing: Int,
    val hardwareLevel: Int,
    val sensorSize: Size?,
    val jpegOutputSizes: List<Size>,
    val focalLengthsMm: List<Float>,
    val maxDigitalZoom: Float,
    val hasFlash: Boolean,
    val supportsRaw: Boolean,
    val supportsManualSensor: Boolean,
    val supportsBurstCapture: Boolean,
    val supportsOpticalStabilization: Boolean,
    val supportsVideoStabilization: Boolean,
    val supportsHardwareNoiseReduction: Boolean,
    val supportsEdgeEnhancement: Boolean
) {
    val sensorMegapixels: Float
        get() = sensorSize?.let { it.width.toFloat() * it.height / 1_000_000f } ?: 0f

    val maxJpegSize: Size?
        get() = jpegOutputSizes.maxByOrNull { it.width.toLong() * it.height.toLong() }

    val qualityTier: CameraQualityTier
        get() = CameraQualityTier.from(
            hardwareLevel = hardwareLevel,
            supportsRaw = supportsRaw,
            supportsManualSensor = supportsManualSensor,
            supportsOpticalStabilization = supportsOpticalStabilization,
            supportsHardwareNoiseReduction = supportsHardwareNoiseReduction,
            supportsBurstCapture = supportsBurstCapture
        )
}

internal enum class CameraQualityTier {
    STANDARD,
    ADVANCED,
    PROFESSIONAL;

    companion object {
        fun from(
            hardwareLevel: Int,
            supportsRaw: Boolean,
            supportsManualSensor: Boolean,
            supportsOpticalStabilization: Boolean,
            supportsHardwareNoiseReduction: Boolean,
            supportsBurstCapture: Boolean
        ): CameraQualityTier {
            if (supportsRaw && supportsManualSensor) return PROFESSIONAL
            val fullOrBetter = hardwareLevel == CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_FULL ||
                hardwareLevel == CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_3
            if (fullOrBetter || (hardwareLevel != CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY &&
                    supportsOpticalStabilization && supportsHardwareNoiseReduction && supportsBurstCapture)) return ADVANCED
            return STANDARD
        }
    }
}

internal object CameraCapabilityInspector {
    @SuppressLint("MissingPermission")
    fun inspect(context: Context, lensFacing: Int): List<CameraCapabilitySnapshot> {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return emptyList()
        return runCatching {
            manager.cameraIdList.mapNotNull { id ->
                val c = manager.getCameraCharacteristics(id)
                val facing = c.get(CameraCharacteristics.LENS_FACING) ?: return@mapNotNull null
                if (facing != lensFacing) return@mapNotNull null

                val capabilities = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
                    ?.toSet().orEmpty()
                val stabilization = c.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)
                    ?.any { it != CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF } == true
                val noiseModes = c.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)
                val edgeModes = c.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES)

                CameraCapabilitySnapshot(
                    cameraId = id,
                    lensFacing = facing,
                    hardwareLevel = c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)
                        ?: CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY,
                    sensorSize = c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE),
                    jpegOutputSizes = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                        ?.getOutputSizes(ImageFormat.JPEG)?.toList().orEmpty(),
                    focalLengthsMm = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
                        ?.toList().orEmpty(),
                    maxDigitalZoom = (c.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f)
                        .coerceAtLeast(1f),
                    hasFlash = c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true,
                    supportsRaw = capabilities.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW),
                    supportsManualSensor = capabilities.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR),
                    supportsBurstCapture = capabilities.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BURST_CAPTURE),
                    supportsOpticalStabilization = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
                        ?.any { it != CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_OFF } == true,
                    supportsVideoStabilization = stabilization,
                    supportsHardwareNoiseReduction = noiseModes?.any {
                        it != CameraMetadata.NOISE_REDUCTION_MODE_OFF
                    } == true,
                    supportsEdgeEnhancement = edgeModes?.any {
                        it != CameraMetadata.EDGE_MODE_OFF
                    } == true
                )
            }.sortedWith(
                compareByDescending<CameraCapabilitySnapshot> { it.qualityTier.ordinal }
                    .thenByDescending { it.sensorMegapixels }
            )
        }.getOrDefault(emptyList())
    }

    @SuppressLint("MissingPermission")
    fun inspectCamera(context: Context, cameraId: String): CameraCapabilitySnapshot? {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return null
        return runCatching {
            val characteristics = manager.getCameraCharacteristics(cameraId)
            val facing = characteristics.get(CameraCharacteristics.LENS_FACING) ?: return null
            inspect(context, facing).firstOrNull { it.cameraId == cameraId }
        }.getOrNull()
    }

    fun lensFacingFor(selector: Int): Int = when (selector) {
        CameraSelector.LENS_FACING_FRONT -> CameraCharacteristics.LENS_FACING_FRONT
        else -> CameraCharacteristics.LENS_FACING_BACK
    }
}
