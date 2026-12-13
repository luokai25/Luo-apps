package com.luo.apps

internal object LuoCodeDiff {
    private const val MAX_LINES = 1_200
    private const val MAX_CELLS = 300_000
    private const val MAX_OUTPUT_LINES = 180

    fun preview(original: String?, updated: String?): String {
        if (original == null && updated == null) return "No content is available for this change."
        val oldLines = original?.replace("\r\n", "\n")?.replace('\r', '\n')?.split('\n').orEmpty()
        val newLines = updated?.replace("\r\n", "\n")?.replace('\r', '\n')?.split('\n').orEmpty()
        if (oldLines.size > MAX_LINES || newLines.size > MAX_LINES ||
            oldLines.size.toLong() * newLines.size.toLong() > MAX_CELLS
        ) {
            return "This file is too large for an in-app line diff. Review it in the editor after applying to a separate copy."
        }
        if (oldLines.any { it.length > 4_000 } || newLines.any { it.length > 4_000 }) {
            return "This file contains very long lines. A safe line-by-line preview is unavailable."
        }

        val lcs = Array(oldLines.size + 1) { IntArray(newLines.size + 1) }
        for (i in oldLines.size - 1 downTo 0) {
            for (j in newLines.size - 1 downTo 0) {
                lcs[i][j] = if (oldLines[i] == newLines[j]) {
                    1 + lcs[i + 1][j + 1]
                } else {
                    maxOf(lcs[i + 1][j], lcs[i][j + 1])
                }
            }
        }

        val output = ArrayList<String>()
        var i = 0
        var j = 0
        while ((i < oldLines.size || j < newLines.size) && output.size < MAX_OUTPUT_LINES) {
            when {
                i < oldLines.size && j < newLines.size && oldLines[i] == newLines[j] -> {
                    output.add("  " + oldLines[i])
                    i++
                    j++
                }
                j < newLines.size && (i == oldLines.size || lcs[i][j + 1] >= lcs[i + 1][j]) -> {
                    output.add("+ " + newLines[j])
                    j++
                }
                i < oldLines.size -> {
                    output.add("- " + oldLines[i])
                    i++
                }
            }
        }
        if (i < oldLines.size || j < newLines.size) output.add("… preview truncated …")
        return output.joinToString("\n").ifBlank { "No textual differences." }
    }
}
