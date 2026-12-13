package com.luo.apps

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import kotlin.math.sqrt

/**
 * Shared, memory-bounded PDF page renderer for Luo Files and Luo Notes.
 * The returned bitmap is owned by the caller and must be recycled when no longer displayed.
 */
internal data class LuoPdfPage(
    val bitmap: Bitmap,
    val pageIndex: Int,
    val pageCount: Int
)

internal fun renderLuoPdfPage(context: Context, uri: Uri, requestedPage: Int): LuoPdfPage {
    val descriptor = if (uri.scheme == "file") {
        ParcelFileDescriptor.open(
            File(uri.path ?: error("PDF file path is missing.")),
            ParcelFileDescriptor.MODE_READ_ONLY
        )
    } else {
        context.contentResolver.openFileDescriptor(uri, "r")
            ?: error("Unable to open this PDF.")
    }

    descriptor.use { pfd ->
        PdfRenderer(pfd).use { renderer ->
            require(renderer.pageCount > 0) { "This PDF has no readable pages." }
            val pageIndex = requestedPage.coerceIn(0, renderer.pageCount - 1)
            renderer.openPage(pageIndex).use { page ->
                require(page.width > 0 && page.height > 0) { "This PDF page has invalid dimensions." }

                // Cap both the longest edge and total pixels to avoid oversized bitmap allocations.
                val longestEdge = maxOf(page.width, page.height).toFloat()
                val sourcePixels = page.width.toDouble() * page.height.toDouble()
                val pixelBudgetScale = sqrt(MAX_PIXELS.toDouble() / sourcePixels).toFloat()
                val scale = minOf(MAX_SCALE, MAX_EDGE / longestEdge, pixelBudgetScale)
                val width = (page.width * scale).toInt().coerceAtLeast(1)
                val height = (page.height * scale).toInt().coerceAtLeast(1)
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                try {
                    bitmap.eraseColor(android.graphics.Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    LuoPdfPage(bitmap, pageIndex, renderer.pageCount)
                } catch (error: Throwable) {
                    bitmap.recycle()
                    throw error
                }
            }
        }
    }
}

private const val MAX_EDGE = 1800f
private const val MAX_PIXELS = 3_000_000.0
private const val MAX_SCALE = 1.5f
