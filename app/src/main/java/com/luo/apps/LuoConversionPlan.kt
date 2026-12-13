package com.luo.apps

internal data class LuoConversionPlan(
    val imageCount: Int,
    val pdfCount: Int,
    val videoCount: Int,
    val unsupportedCount: Int,
    val imagesToPdf: Boolean,
    val convertImages: Boolean,
    val rasterizePdfs: Boolean,
    val extractVideoFrames: Boolean,
    val itemPlans: List<LuoConversionItemPlan>
)

/**
 * Builds an explicit per-item plan from routes actually implemented in this build.
 * Unsupported inputs are retained with a reason; they are never silently dropped.
 */
internal fun buildLuoConversionPlan(fileNames: List<String>, targetFormat: String): LuoConversionPlan {
    val itemPlans = fileNames.map { LuoConversionCapabilityRegistry.plan(it, targetFormat) }
    val images = itemPlans.count { it.sourceExtension in setOf("jpg", "jpeg", "png", "webp", "bmp") }
    val pdfs = itemPlans.count { it.sourceExtension == "pdf" }
    // Count selected video inputs independently from route availability so the UI
    // never makes an unsupported video disappear from the selection summary.
    val videos = itemPlans.count { LuoConversionCapabilityRegistry.isVideoInput(it.sourceExtension) }
    val imagesToPdf = itemPlans.any { it.route?.operation == LuoConversionOperation.IMAGES_TO_PDF }
    val convertImages = itemPlans.any { it.route?.operation == LuoConversionOperation.IMAGE_TO_IMAGE }
    val rasterizePdfs = itemPlans.any { it.route?.operation == LuoConversionOperation.PDF_TO_IMAGES }
    val extractFrames = itemPlans.any { it.route?.operation == LuoConversionOperation.VIDEO_FRAME_TO_JPG }

    return LuoConversionPlan(
        imageCount = images,
        pdfCount = pdfs,
        videoCount = videos,
        unsupportedCount = itemPlans.count { !it.supported },
        imagesToPdf = imagesToPdf,
        convertImages = convertImages,
        rasterizePdfs = rasterizePdfs,
        extractVideoFrames = extractFrames,
        itemPlans = itemPlans
    )
}
