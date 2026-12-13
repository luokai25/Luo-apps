package com.luo.apps

internal enum class LuoConversionOperation {
    IMAGE_TO_IMAGE,
    IMAGES_TO_PDF,
    PDF_TO_IMAGES,
    VIDEO_FRAME_TO_JPG,
    UNSUPPORTED
}

internal data class LuoConversionRoute(
    val sourceExtension: String,
    val targetFormat: String,
    val operation: LuoConversionOperation,
    val lossless: Boolean,
    val outputFormat: String
)

internal data class LuoConversionItemPlan(
    val sourceName: String,
    val sourceExtension: String,
    val route: LuoConversionRoute?,
    val unsupportedReason: String? = null
) {
    val supported: Boolean get() = route != null
}

/**
 * The registry intentionally contains only routes implemented by the current Android build.
 * Catalog recognition alone never creates a route.
 */
internal object LuoConversionCapabilityRegistry {
    private val imageInputs = setOf("jpg", "jpeg", "png", "webp", "bmp")
    private val imageOutputs = setOf("jpg", "png", "webp")
    private val videoInputs = setOf("mp4", "m4v", "3gp", "3g2", "webm", "mkv", "mov", "avi", "ts", "mts", "m2ts", "ogv")

    fun plan(sourceName: String, requestedTarget: String): LuoConversionItemPlan {
        val extension = sourceName
            .substringAfterLast('/', sourceName)
            .substringAfterLast('\\', sourceName)
            .substringAfterLast('.', "")
            .lowercase()
        val target = requestedTarget.trim().lowercase()

        val route = when {
            extension in imageInputs && target in imageOutputs ->
                LuoConversionRoute(extension, target, LuoConversionOperation.IMAGE_TO_IMAGE, target == "png" && extension in setOf("png", "bmp"), target)
            extension in imageInputs && target == "pdf" ->
                LuoConversionRoute(extension, "pdf", LuoConversionOperation.IMAGES_TO_PDF, false, "pdf")
            extension == "pdf" && target in imageOutputs ->
                LuoConversionRoute("pdf", target, LuoConversionOperation.PDF_TO_IMAGES, false, target)
            extension in videoInputs && target == "jpg" ->
                LuoConversionRoute(extension, "jpg", LuoConversionOperation.VIDEO_FRAME_TO_JPG, false, "jpg")
            else -> null
        }

        val reason = when {
            route != null -> null
            extension.isEmpty() -> "The file has no supported extension."
            extension == "pdf" && target == "pdf" -> "The source is already a PDF."
            extension in imageInputs && target !in imageOutputs && target != "pdf" ->
                "The requested image output format is not supported by this build."
            extension in videoInputs && target != "jpg" ->
                "Video frame extraction currently produces JPG only. Choose JPG to convert this video."
            extension !in imageInputs && extension != "pdf" && extension !in videoInputs ->
                "No verified conversion engine is available for this input format."
            else -> "No verified conversion route is available for this input and output."
        }
        return LuoConversionItemPlan(sourceName, extension, route, reason)
    }

    fun isVideoInput(extension: String): Boolean = extension.lowercase() in videoInputs

    fun supportedImageOutputs(): Set<String> = imageOutputs
}

