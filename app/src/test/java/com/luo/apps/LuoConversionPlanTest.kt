package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LuoConversionPlanTest {
    @Test
    fun mixedSelectionWithPdfTargetPlansImagePdfAndVideoSeparately() {
        val plan = buildLuoConversionPlan(
            listOf("cover.jpg", "source.pdf", "clip.mp4", "notes.docx"),
            "pdf"
        )

        assertEquals(1, plan.imageCount)
        assertEquals(1, plan.pdfCount)
        assertEquals(1, plan.videoCount) // Count selected input even when its target is unsupported.
        assertEquals(3, plan.unsupportedCount) // Existing PDF + video target mismatch + unsupported DOCX
        assertTrue(plan.imagesToPdf)
        assertFalse(plan.convertImages)
        assertFalse(plan.rasterizePdfs)
        assertFalse(plan.extractVideoFrames) // MP4 frame extraction is not a PDF route.
    }

    @Test
    fun mixedSelectionWithImageTargetPlansEverySupportedInputType() {
        val plan = buildLuoConversionPlan(
            listOf("photo.png", "source.pdf", "clip.mov", "archive.zip"),
            "webp"
        )

        assertEquals(2, plan.unsupportedCount) // Unsupported video target + unsupported archive.
        assertTrue(plan.convertImages)
        assertTrue(plan.rasterizePdfs)
        assertFalse(plan.extractVideoFrames) // WEBP is not a supported video output.
        assertFalse(plan.imagesToPdf)
    }

    @Test
    fun pdfToPdfIsReportedAsSkippedRatherThanTreatedAsConversion() {
        val plan = buildLuoConversionPlan(listOf("already.pdf"), "pdf")

        assertEquals(1, plan.unsupportedCount)
        assertFalse(plan.imagesToPdf)
        assertFalse(plan.rasterizePdfs)
    }

    @Test
    fun extensionMatchingIsCaseInsensitiveAndHandlesMissingExtensions() {
        val plan = buildLuoConversionPlan(listOf("PHOTO.JPEG", "scan.PDF", "README"), "jpg")

        assertEquals(1, plan.imageCount)
        assertEquals(1, plan.pdfCount)
        assertEquals(1, plan.unsupportedCount)
        assertTrue(plan.convertImages)
        assertTrue(plan.rasterizePdfs)
    }

    @Test
    fun registryExposesOnlyImplementedRoutesAndExplainsUnsupportedFormats() {
        val plan = buildLuoConversionPlan(
            listOf("photo.heic", "document.pdf", "clip.mkv", "archive.7z"),
            "webp"
        )

        assertEquals(1, plan.pdfCount)
        assertEquals(1, plan.videoCount) // Count selected video input even when WEBP is unsupported.
        assertEquals(3, plan.unsupportedCount)
        assertEquals(LuoConversionOperation.PDF_TO_IMAGES, plan.itemPlans[1].route?.operation)
        assertFalse(plan.itemPlans[2].supported)
        assertTrue(plan.itemPlans[2].unsupportedReason!!.contains("JPG only"))
        assertFalse(plan.itemPlans[0].supported)
        assertFalse(plan.itemPlans[3].supported)
        assertTrue(plan.itemPlans[0].unsupportedReason!!.contains("No verified conversion engine"))
    }

    @Test
    fun pathLikeNamesAndTrailingDotsDoNotCreateFalseFormatMatches() {
        val plan = buildLuoConversionPlan(
            listOf("folder/photo.jpg", "folder\\\\clip.mp4", "README.", ".env"),
            "png"
        )

        assertEquals(LuoConversionOperation.IMAGE_TO_IMAGE, plan.itemPlans[0].route?.operation)
        assertFalse(plan.itemPlans[1].supported) // Video route only produces JPG, not PNG.
        assertTrue(plan.itemPlans[1].unsupportedReason!!.contains("JPG only"))
        assertFalse(plan.itemPlans[2].supported)
        assertFalse(plan.itemPlans[3].supported)
        assertEquals(3, plan.unsupportedCount)
    }


    @Test
    fun videoFrameExtractionIsAdvertisedOnlyForJpgOutput() {
        val jpg = LuoConversionCapabilityRegistry.plan("clip.mp4", "jpg")
        val png = LuoConversionCapabilityRegistry.plan("clip.mp4", "png")
        val pdf = LuoConversionCapabilityRegistry.plan("clip.mp4", "pdf")

        assertEquals(LuoConversionOperation.VIDEO_FRAME_TO_JPG, jpg.route?.operation)
        assertFalse(png.supported)
        assertFalse(pdf.supported)
        assertTrue(png.unsupportedReason!!.contains("JPG only"))
        assertTrue(pdf.unsupportedReason!!.contains("JPG only"))
    }

    @Test
    fun videoCountIncludesOnlyActuallySupportedFrameRoutes() {
        val jpgPlan = buildLuoConversionPlan(listOf("clip.mp4"), "jpg")
        val pngPlan = buildLuoConversionPlan(listOf("clip.mp4"), "png")

        assertEquals(1, jpgPlan.videoCount)
        assertEquals(1, pngPlan.videoCount) // Keep the unsupported source visible in the selection summary.
        assertEquals(1, pngPlan.unsupportedCount)
        assertFalse(pngPlan.extractVideoFrames)
    }

    @Test
    fun imageToPdfRouteIsExplicitlyLossyAndPdfRasterizationIsNotLossless() {
        val image = LuoConversionCapabilityRegistry.plan("scan.png", "pdf")
        val pdf = LuoConversionCapabilityRegistry.plan("source.pdf", "jpg")

        assertEquals(LuoConversionOperation.IMAGES_TO_PDF, image.route?.operation)
        assertFalse(image.route!!.lossless)
        assertEquals(LuoConversionOperation.PDF_TO_IMAGES, pdf.route?.operation)
        assertFalse(pdf.route!!.lossless)
    }
}
