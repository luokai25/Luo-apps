package com.luo.apps

internal data class LuoConversionPlan(
    val imageCount: Int,
    val pdfCount: Int,
    val videoCount: Int,
    val unsupportedCount: Int,
    val imagesToPdf: Boolean,
    val convertImages: Boolean,
    val rasterizePdfs: Boolean,
    val extractVideoFrames: Boolean
)

private val planImageExtensions = setOf("jpg", "jpeg", "png", "webp", "bmp")
private val planVideoExtensions = setOf("mp4", "m4v", "3gp", "3g2", "webm", "mkv", "mov", "avi", "ts", "mts", "m2ts", "ogv")
private val planOutputFormats = setOf("jpg", "png", "webp")

/** Builds an explicit per-selection conversion plan; unsupported inputs are counted, never silently dropped. */
internal fun buildLuoConversionPlan(fileNames: List<String>, targetFormat: String): LuoConversionPlan {
    val format = targetFormat.trim().lowercase()
    var images = 0
    var pdfs = 0
    var videos = 0
    var unsupported = 0
    fileNames.forEach { name ->
        when (name.substringAfterLast('.', "").lowercase()) {
            in planImageExtensions -> images++
            "pdf" -> pdfs++
            in planVideoExtensions -> videos++
            else -> unsupported++
        }
    }
    val validOutput = format in planOutputFormats
    val imagesToPdf = format == "pdf" && images > 0
    val convertImages = validOutput && images > 0
    val rasterizePdfs = validOutput && pdfs > 0
    val extractFrames = videos > 0
    if (format == "pdf") unsupported += pdfs
    if (!validOutput && format != "pdf") unsupported += images + pdfs
    return LuoConversionPlan(
        imageCount = images,
        pdfCount = pdfs,
        videoCount = videos,
        unsupportedCount = unsupported,
        imagesToPdf = imagesToPdf,
        convertImages = convertImages,
        rasterizePdfs = rasterizePdfs,
        extractVideoFrames = extractFrames
    )
}
