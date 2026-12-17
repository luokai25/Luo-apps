package com.luo.apps

/**
 * Builds a predictable, editable Markdown document while retaining the original page sequence.
 * OCR text is intentionally preserved verbatim; formatting heuristics must not rewrite content.
 */
internal fun buildLuoMarkdown(pageTexts: List<String?>): String =
    pageTexts.mapIndexed { index, text ->
        "## Page ${index + 1}\n\n" +
            when {
                text == null -> "_OCR failed on this page. Re-scan or retry this page._"
                text.isBlank() -> "_No readable text detected on this page._"
                else -> text.trim()
            }
    }.joinToString("\n\n")
