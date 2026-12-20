package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LuoConversionCapabilityRegistryTest {
    @Test fun exposesOnlyImplementedImagePdfAndVideoRoutes() {
        val imageToPdf = LuoConversionCapabilityRegistry.plan("photos/scan.PNG", "pdf")
        assertTrue(imageToPdf.supported)
        assertEquals(LuoConversionOperation.IMAGES_TO_PDF, imageToPdf.route?.operation)
        val pdfToWebp = LuoConversionCapabilityRegistry.plan("document.pdf", "webp")
        assertTrue(pdfToWebp.supported)
        assertEquals(LuoConversionOperation.PDF_TO_IMAGES, pdfToWebp.route?.operation)
        val videoToJpg = LuoConversionCapabilityRegistry.plan("clip.MOV", "jpg")
        assertTrue(videoToJpg.supported)
        assertEquals(LuoConversionOperation.VIDEO_FRAME_TO_JPG, videoToJpg.route?.operation)
        val videoToPng = LuoConversionCapabilityRegistry.plan("clip.mov", "png")
        assertFalse(videoToPng.supported)
        assertNotNull(videoToPng.unsupportedReason)
    }

    @Test fun handlesWindowsPathsAndFailsClosedForUnknownFormats() {
        val image = LuoConversionCapabilityRegistry.plan("""C:\Users\Kai\PHOTO.JPEG""", "JPG")
        assertTrue(image.supported)
        assertEquals("jpeg", image.sourceExtension)
        val unknown = LuoConversionCapabilityRegistry.plan("archive.zip", "png")
        assertFalse(unknown.supported)
        assertNotNull(unknown.unsupportedReason)

        val extensionless = LuoConversionCapabilityRegistry.plan("folder.v2/README", "png")
        assertEquals("", extensionless.sourceExtension)
        assertFalse(extensionless.supported)
    }
}
