package com.luo.apps

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/** Applies a profile without silently reducing the captured pixel dimensions. */
internal suspend fun applyCameraEmulation(
    context: Context,
    uri: Uri,
    profile: CameraEmulationProfile
): Boolean = withContext(Dispatchers.IO) {
    val resolver = context.contentResolver
    var temp: File? = null
    var backup: File? = null
    var replacementStarted = false
    var bitmap: Bitmap? = null

    fun restoreOriginalIfNeeded() {
        if (!replacementStarted) return
        backup?.takeIf { it.isFile && it.length() > 0L }?.let { originalFile ->
            runCatching {
                resolver.openOutputStream(uri, "wt")?.use { output ->
                    FileInputStream(originalFile).use { input ->
                        copyCameraEmulationStreamBounded(input, output)
                    }
                    output.flush()
                } ?: error("Could not restore original image")
            }
        }
    }

    try {
        val renderedFile = File.createTempFile("luo-emulation-", ".jpg", context.cacheDir)
        temp = renderedFile
        val originalFile = File.createTempFile("luo-original-", ".jpg", context.cacheDir)
        backup = originalFile
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val boundsInput = resolver.openInputStream(uri) ?: error("Capture unavailable")
        boundsInput.use { BitmapFactory.decodeStream(it, null, bounds) }
        require(cameraEmulationFitsMemory(
            width = bounds.outWidth,
            height = bounds.outHeight,
            maxHeapBytes = Runtime.getRuntime().maxMemory()
        )) {
            "Full-resolution image exceeds safe processing memory; original preserved."
        }
        resolver.openInputStream(uri)?.use { input ->
            FileOutputStream(originalFile).use { output ->
                copyCameraEmulationStreamBounded(input, output)
            }
        } ?: error("Capture unavailable")
        val sourceExif = resolver.openInputStream(uri)?.use { ExifInterface(it) }
        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = true
        }
        bitmap = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            ?: error("Capture decode failed")
        val originalWidth = bitmap.width
        val originalHeight = bitmap.height
        CameraEmulationRenderer.render(bitmap, profile)
        FileOutputStream(renderedFile).use { output ->
            val bounded = CameraEmulationBoundedOutputStream(output)
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 96, bounded))
            bounded.flush()
            output.fd.sync()
        }
        sourceExif?.let { source ->
            val target = ExifInterface(renderedFile.absolutePath)
            val tags = arrayOf(
                ExifInterface.TAG_ORIENTATION, ExifInterface.TAG_DATETIME,
                ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED,
                ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_FOCAL_LENGTH,
                ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER,
                ExifInterface.TAG_ISO_SPEED_RATINGS, ExifInterface.TAG_FLASH,
                ExifInterface.TAG_WHITE_BALANCE, ExifInterface.TAG_GPS_LATITUDE,
                ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE,
                ExifInterface.TAG_GPS_LONGITUDE_REF, ExifInterface.TAG_GPS_ALTITUDE,
                ExifInterface.TAG_GPS_ALTITUDE_REF, ExifInterface.TAG_GPS_TIMESTAMP,
                ExifInterface.TAG_GPS_DATESTAMP
            )
            tags.forEach { tag -> source.getAttribute(tag)?.let { target.setAttribute(tag, it) } }
            target.saveAttributes()
        }
        check(bitmap.width == originalWidth && bitmap.height == originalHeight)
        replacementStarted = true
        resolver.openOutputStream(uri, "wt")?.use { output ->
            FileInputStream(renderedFile).use { input -> copyCameraEmulationStreamBounded(input, output) }
            output.flush()
        } ?: error("Could not write emulated image")
        true
    } catch (cancelled: CancellationException) {
        // Cancellation must not leave a partially replaced photo behind.
        restoreOriginalIfNeeded()
        throw cancelled
    } catch (_: Exception) {
        // Restore original bytes if replacing the provider item failed part-way through.
        restoreOriginalIfNeeded()
        false
    } finally {
        bitmap?.recycle()
        temp?.delete()
        backup?.delete()
    }
}
