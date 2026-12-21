package com.luo.apps

import java.util.Locale

/**
 * Produces a safe, provider-friendly display name and avoids overwriting names
 * on SAF providers that treat names case-insensitively.
 */
internal fun uniqueSafeDocumentName(originalName: String, existingNames: Set<String>): String {
    val cleaned = originalName
        .trim()
        .map { character ->
            if (character == '/' || character == '\\' || Character.isISOControl(character)) '_' else character
        }
        .joinToString("")
        .let { candidate -> if (candidate.isBlank() || candidate.all { it == '.' }) "" else candidate }
        .ifBlank { "Imported item" }

    // Keep a normal extension intact when shortening very long names.
    val dot = cleaned.lastIndexOf('.').takeIf { it > 0 }
    val rawBase = if (dot != null) cleaned.substring(0, dot) else cleaned
    val extension = if (dot != null) cleaned.substring(dot).take(40) else ""
    val base = rawBase.take((240 - extension.length).coerceAtLeast(1))
    val sanitized = base + extension

    // SAF providers commonly compare names without regard to locale-specific casing.
    val existing = existingNames.mapTo(mutableSetOf()) { it.lowercase(Locale.ROOT) }
    if (sanitized.lowercase(Locale.ROOT) !in existing) return sanitized

    for (suffixNumber in 1..9999) {
        val suffix = " ($suffixNumber)"
        val maxBaseLength = (240 - suffix.length - extension.length).coerceAtLeast(1)
        val candidate = base.take(maxBaseLength) + suffix + extension
        if (candidate.lowercase(Locale.ROOT) !in existing) return candidate
    }
    error("Couldn't create a unique destination name")
}
