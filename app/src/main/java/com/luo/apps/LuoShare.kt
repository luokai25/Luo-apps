package com.luo.apps

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * One safe Android sharing entry point for every Luo application.
 *
 * This first milestone unifies Android Sharesheet hand-off. Nearby device discovery
 * and authenticated Luo-to-Luo transfer are separate, not silently implied here.
 */
internal object LuoShare {
    private val mimePattern = Regex("^[a-z0-9!#$&^_.+-]+/[a-z0-9!#$&^_.+*-]+$")

    internal fun normalizeMimeType(value: String?): String {
        val candidate = value?.trim()?.lowercase().orEmpty()
        return candidate.takeIf { it == "*/*" || mimePattern.matches(it) } ?: "application/octet-stream"
    }

    /**
     * Share one or more content URIs while preserving read grants for every item.
     * File paths and file:// URIs are deliberately rejected: callers must share
     * provider-backed content URIs with explicit temporary read access.
     */
    fun shareUris(
        context: Context,
        uris: List<Uri>,
        mimeType: String? = null,
        chooserTitle: String = "Share with"
    ): Boolean {
        val safeUris = uris.distinct()
        if (safeUris.isEmpty() || safeUris.size > 100 ||
            safeUris.any { !it.scheme.equals("content", ignoreCase = true) }
        ) return false

        val intent = if (safeUris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = normalizeMimeType(mimeType)
                putExtra(Intent.EXTRA_STREAM, safeUris.first())
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = normalizeMimeType(mimeType)
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(safeUris))
            }
        }

        val clip = ClipData.newUri(context.contentResolver, "Luo Share", safeUris.first())
        safeUris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
        intent.clipData = clip
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

        return runCatching {
            context.startActivity(Intent.createChooser(intent, chooserTitle))
            true
        }.getOrDefault(false)
    }

    fun shareText(
        context: Context,
        text: String,
        subject: String? = null,
        chooserTitle: String = "Share with"
    ): Boolean {
        if (text.isBlank()) return false
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            subject?.takeIf { it.isNotBlank() }?.let { putExtra(Intent.EXTRA_SUBJECT, it) }
        }
        return runCatching {
            context.startActivity(Intent.createChooser(intent, chooserTitle))
            true
        }.getOrDefault(false)
    }
}
