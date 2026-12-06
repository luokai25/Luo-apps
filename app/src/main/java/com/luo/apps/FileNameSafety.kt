package com.luo.apps

/**
 * Produces a safe, provider-friendly display name and avoids overwriting names
 * on SAF providers that treat names case-insensitively.
 */
internal fun uniqueSafeDocumentName(originalName: String, existingNames: Set<String>): String {
    val sanitized = originalName
        .trim()
        .map { character ->
            if (character == '/' || character == '\\' || Character.isISOControl(character)) '_' else character
        }
        .joinToString("")
        .take(240)
        .let { if (it == "." || it == "..") "" else it }
        .ifBlank { "Imported item" }

    val existing = existingNames.mapTo(mutableSetOf()) { it.lowercase() }
    if (sanitized.lowercase() !in existing) return sanitized

    val dot = sanitized.lastIndexOf('.').takeIf { it > 0 }
    val base = if (dot != null) sanitized.substring(0, dot) else sanitized
    val extension = if (dot != null) sanitized.substring(dot).take(40) else ""
    for (suffixNumber in 1..9999) {
        val suffix = " ($suffixNumber)"
        val maxBaseLength = (240 - suffix.length - extension.length).coerceAtLeast(1)
        val candidate = base.take(maxBaseLength) + suffix + extension
        if (candidate.lowercase() !in existing) return candidate
    }
    error("Couldn't create a unique destination name")
}
