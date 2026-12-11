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
