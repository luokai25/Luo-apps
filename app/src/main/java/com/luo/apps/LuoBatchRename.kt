package com.luo.apps

import java.util.Locale

/**
 * Safe, preview-first batch rename planner for Luo Files.
 *
 * Supported placeholders:
 * - {name}: original filename without its extension
 * - {ext}: original extension without the dot
 * - {n}: sequence number (zero-padded to [numberWidth])
 *
 * If the pattern omits {ext}, the original extension is retained automatically.
 * This class only plans names; callers must still re-check destination collisions
 * immediately before committing through the Storage Access Framework.
 */
internal data class LuoBatchRenameItem(
    val originalName: String,
    val newName: String?,
    val error: String? = null
)

internal object LuoBatchRename {
    private val invalidNameChars = Regex("[\\u0000-\\u001F<>:\"/\\\\|?*]")

    fun preview(
        selectedNames: List<String>,
        allExistingNames: Collection<String>,
        pattern: String,
        startNumber: Int = 1,
        numberWidth: Int = 1
    ): List<LuoBatchRenameItem> {
        require(selectedNames.isNotEmpty()) { "Select at least one file." }
        require(startNumber >= 0) { "Starting number cannot be negative." }
        require(numberWidth in 1..6) { "Number width must be between 1 and 6." }
        require(pattern.isNotBlank()) { "Enter a rename pattern." }
        require(pattern.length <= 120) { "Rename pattern is too long." }
        require(Regex("\\{(?!name\\}|ext\\}|n\\})").containsMatchIn(pattern).not()) {
            "Only {name}, {ext}, and {n} placeholders are supported."
        }
        require(Regex("\\{(?:name|ext|n)\\}").containsMatchIn(pattern)) {
            "Use at least one placeholder: {name}, {ext}, or {n}."
        }

        val selectedKeys = selectedNames.map { it.lowercase(Locale.ROOT) }.toSet()
        require(selectedKeys.size == selectedNames.size) { "The selection contains duplicate filenames." }

        val existingKeys = allExistingNames.map { it.lowercase(Locale.ROOT) }.toSet()
        val generated = HashSet<String>()
        return selectedNames.mapIndexed { index, original ->
            val dot = original.lastIndexOf('.')
            val hasExtension = dot > 0 && dot < original.lastIndex
            val base = if (hasExtension) original.substring(0, dot) else original
            val ext = if (hasExtension) original.substring(dot + 1) else ""
            val number = (startNumber.toLong() + index).toString().padStart(numberWidth, '0')
            var candidate = pattern
                .replace("{name}", base)
                .replace("{ext}", ext)
                .replace("{n}", number)
                .trim()

            if (!pattern.contains("{ext}") && hasExtension) candidate += ".$ext"
            val candidateKey = candidate.lowercase(Locale.ROOT)
            val originalKey = original.lowercase(Locale.ROOT)
            val reason = when {
                candidate.isBlank() || candidate == "." || candidate == ".." -> "The generated name is empty or reserved."
                candidate.length > 240 -> "The generated name is too long."
                invalidNameChars.containsMatchIn(candidate) -> "The generated name contains unsupported characters."
                candidate.endsWith('.') || candidate.endsWith(' ') -> "The generated name cannot end with a dot or space."
                candidateKey in existingKeys && candidateKey != originalKey -> "Another file already uses this name."
                !generated.add(candidateKey) -> "Two selected files would receive the same name."
                else -> null
            }
            LuoBatchRenameItem(original, candidate.takeIf { reason == null }, reason)
        }
    }
}
