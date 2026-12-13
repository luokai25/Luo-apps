package com.luo.apps

/**
 * Parses only explicitly supported Luo Code slash commands.
 * Unknown commands are returned as null and must never be executed as shell input.
 */
internal fun parseClaudeCommand(raw: String): String? {
    val value = raw.trim()
    if (value == "/claude") return ""
    if (value.startsWith("/claude ") && value.length > "/claude ".length) {
        return value.removePrefix("/claude ").trim()
    }
    return null
}
