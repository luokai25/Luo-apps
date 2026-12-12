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
        assertEquals(1, plan.videoCount)
        assertEquals(2, plan.unsupportedCount) // Existing PDF + unsupported DOCX
        assertTrue(plan.imagesToPdf)
        assertFalse(plan.convertImages)
        assertFalse(plan.rasterizePdfs)
        assertTrue(plan.extractVideoFrames)
    }

    @Test
    fun mixedSelectionWithImageTargetPlansEverySupportedInputType() {
        val plan = buildLuoConversionPlan(
            listOf("photo.png", "source.pdf", "clip.mov", "archive.zip"),
            "webp"
        )

        assertEquals(1, plan.unsupportedCount)
        assertTrue(plan.convertImages)
        assertTrue(plan.rasterizePdfs)
        assertTrue(plan.extractVideoFrames)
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
}

    @Test
    fun registryExposesOnlyImplementedRoutesAndExplainsUnsupportedFormats() {
        val plan = buildLuoConversionPlan(
            listOf("photo.heic", "document.pdf", "clip.mkv", "archive.7z"),
            "webp"
        )

        assertEquals(1, plan.pdfCount)
        assertEquals(1, plan.videoCount)
        assertEquals(2, plan.unsupportedCount)
        assertEquals(LuoConversionOperation.PDF_TO_IMAGES, plan.itemPlans[1].route?.operation)
        assertEquals(LuoConversionOperation.VIDEO_FRAME_TO_JPG, plan.itemPlans[2].route?.operation)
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
        assertEquals(LuoConversionOperation.VIDEO_FRAME_TO_JPG, plan.itemPlans[1].route?.operation)
        assertFalse(plan.itemPlans[2].supported)
        assertFalse(plan.itemPlans[3].supported)
        assertEquals(2, plan.unsupportedCount)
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
