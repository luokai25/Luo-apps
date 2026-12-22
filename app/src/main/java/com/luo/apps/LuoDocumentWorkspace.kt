package com.luo.apps

import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal object LuoDocumentWorkspace {
    const val EXTRA_DOCUMENT_ID = "com.luo.apps.extra.SCANNER_DOCUMENT_ID"
    const val EXTRA_PAGE_NUMBER = "com.luo.apps.extra.SCANNER_PAGE_NUMBER"

    data class Evidence(val page: Int?, val line: Int, val text: String, val score: Int)
    data class Answer(val text: String, val sources: List<Evidence>, val confidence: Int, val isSummary: Boolean)
    data class DiffLine(val prefix: String, val text: String)

    /**
     * Builds an answer only from matching OCR passages. This is intentionally extractive:
     * no model-generated facts are added, and the caller receives the exact source lines.
     */
    fun answerFromDocument(markdown: String, question: String): Answer? {
        if (question.isBlank() || markdown.isBlank()) return null
        val normalized = question.lowercase()
        val isSummary = normalized.contains("summar") || normalized.contains("ملخص")
        val evidence = findEvidence(markdown, question, if (isSummary) 12 else 8)
            .distinctBy { it.line }
            .let { matches ->
                if (isSummary) matches.take(8) else matches.take(4)
            }
        if (evidence.isEmpty()) return null
        val averageScore = evidence.map { it.score }.average().toInt()
        val confidence = (35 + averageScore * 12 + (evidence.size - 1).coerceAtLeast(0) * 3).coerceIn(35, 92)
        return Answer(
            text = evidence.joinToString("\n") { it.text },
            sources = evidence,
            confidence = confidence,
            isSummary = isSummary
        )
    }

    fun compareMarkdown(previous: String, current: String, limit: Int = 120): List<DiffLine> {
        val oldLines = previous.lines()
        val newLines = current.lines()
        val oldSet = oldLines.toSet()
        val newSet = newLines.toSet()
        val removed = oldLines.filter { it !in newSet }.map { DiffLine("−", it) }
        val added = newLines.filter { it !in oldSet }.map { DiffLine("+", it) }
        return (removed + added).take(limit)
    }

    fun openInAi(context: Context, documentId: String): Intent =
        Intent(context, LuoAiActivity::class.java).putExtra(EXTRA_DOCUMENT_ID, documentId)

    fun openInScanner(context: Context, documentId: String, pageNumber: Int? = null): Intent =
        Intent(context, LuoScannerActivity::class.java).apply {
            putExtra(EXTRA_DOCUMENT_ID, documentId)
            if (pageNumber != null && pageNumber > 0) putExtra(EXTRA_PAGE_NUMBER, pageNumber)
        }

    /**
     * Returns only literal source lines matching the user's terms. It never invents an answer.
     * Page labels are read from the OCR Markdown headings when present.
     */
    fun findEvidence(markdown: String, question: String, limit: Int = 8): List<Evidence> {
        val normalizedQuestion = question.lowercase()
        val stopWords = setOf("what", "when", "where", "which", "who", "how", "is", "are", "was", "were", "the", "a", "an", "to", "of", "in", "on", "for", "me", "my", "please", "summarize", "summary", "tell", "show")
        val terms = Regex("[\\p{L}\\p{N}]{2,}")
            .findAll(normalizedQuestion)
            .map { it.value }
            .filterNot { it in stopWords }
            .flatMap { term ->
                when (term) {
                    "payment" -> listOf("payment", "payable", "paid", "invoice")
                    "deadline", "due" -> listOf("deadline", "due", "expiry", "expires", "pay by")
                    "amount", "total" -> listOf("amount", "total", "balance", "subtotal")
                    "three" -> listOf("three", "3")
                    else -> listOf(term)
                }
            }
            .distinct()
            .take(18)
            .toList()
        val expanded = if (normalizedQuestion.contains("chapter three") || normalizedQuestion.contains("chapter 3")) terms + listOf("chapter three", "chapter 3") else terms
        if (expanded.isEmpty()) return emptyList()
        var page: Int? = null
        val chapterRequested = normalizedQuestion.contains("chapter three") || normalizedQuestion.contains("chapter 3")
        var requestedChapterActive = false
        return markdown.lines().mapIndexedNotNull { index, raw ->
            val trimmed = raw.trim()
            val pageHeading = Regex("(?i)^#+\\s*page\\s+(\\d+)").find(trimmed)
            if (pageHeading != null) page = pageHeading.groupValues[1].toIntOrNull()
            val chapterHeading = Regex("(?i)^(?:#+\\s*)?chapter\\s+(\\d+|three)\\b").find(trimmed)
            if (chapterHeading != null) {
                requestedChapterActive = chapterRequested &&
                    (chapterHeading.groupValues[1] == "3" || chapterHeading.groupValues[1].equals("three", true))
            } else if (trimmed.startsWith("##") && pageHeading == null) {
                requestedChapterActive = false
            }
            val normalized = raw.lowercase()
            val score = expanded.count { term -> normalized.contains(term) } +
                if (chapterRequested && requestedChapterActive && !trimmed.startsWith("#")) 1 else 0
            if (score == 0 || raw.isBlank() || raw.startsWith("#")) null
            else Evidence(page, index + 1, raw.trim().take(420), score)
        }.sortedWith(compareByDescending<Evidence> { it.score }.thenBy { it.line }).take(limit)
    }
}

internal data class LuoScannerVersion(
    val id: String,
    val title: String,
    val markdown: String,
    val pages: List<String>,
    val createdAt: Long,
    val tags: List<String> = emptyList(),
    val folder: String = "General"
)

internal object LuoScannerVersionStore {
    private const val MAX_VERSIONS = 200

    private fun file(context: Context, documentId: String) =
        File(File(context.filesDir, "luo-scanner-versions"), "$documentId.json")

    fun load(context: Context, documentId: String): List<LuoScannerVersion> = runCatching {
        val target = file(context, documentId)
        if (!target.exists()) return emptyList()
        val array = JSONArray(target.readText(Charsets.UTF_8))
        (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val pageArray = item.optJSONArray("pages") ?: JSONArray()
            LuoScannerVersion(
                id = item.optString("id"),
                title = item.optString("title", "Untitled document"),
                markdown = item.optString("markdown", ""),
                pages = (0 until pageArray.length()).mapNotNull { pageArray.optString(it).takeIf(String::isNotBlank) },
                createdAt = item.optLong("createdAt"),
                tags = (item.optJSONArray("tags")?.let { tags -> (0 until tags.length()).mapNotNull { tags.optString(it).takeIf(String::isNotBlank) } } ?: emptyList()),
                folder = item.optString("folder", "General")
            )
        }.sortedByDescending { it.createdAt }
    }.getOrDefault(emptyList())

    fun isPageReferenced(context: Context, pageUri: String): Boolean = runCatching {
        val directory = File(context.filesDir, "luo-scanner-versions")
        directory.listFiles()?.any { historyFile ->
            val array = JSONArray(historyFile.readText(Charsets.UTF_8))
            (0 until array.length()).any { index ->
                val pages = array.optJSONObject(index)?.optJSONArray("pages") ?: JSONArray()
                (0 until pages.length()).any { pages.optString(it) == pageUri }
            }
        } ?: false
    }.getOrDefault(false)

    fun clear(context: Context, documentId: String) {
        runCatching { file(context, documentId).delete() }
    }

    /** Store the previous state only when content actually changes; keep a bounded history. */
    fun captureBeforeChange(context: Context, previous: LuoScannerDocument, next: LuoScannerDocument) {
        if (previous.title == next.title && previous.folder == next.folder && previous.tags == next.tags && previous.markdown == next.markdown && previous.pages == next.pages) return
        val history = load(context, previous.id).toMutableList()
        val newest = history.firstOrNull()
        if (newest != null && newest.title == previous.title && newest.folder == previous.folder &&
            newest.tags == previous.tags && newest.markdown == previous.markdown && newest.pages == previous.pages) return
        history.add(0, LuoScannerVersion(
            id = java.util.UUID.randomUUID().toString(),
            title = previous.title,
            markdown = previous.markdown,
            pages = previous.pages,
            createdAt = System.currentTimeMillis(),
            tags = previous.tags,
            folder = previous.folder
        ))
        val directory = file(context, previous.id).parentFile ?: return
        if (!directory.exists() && !directory.mkdirs()) return
        val target = file(context, previous.id)
        val temp = File(directory, target.name + ".tmp")
        val array = JSONArray()
        history.take(MAX_VERSIONS).forEach { version ->
            array.put(JSONObject()
                .put("id", version.id)
                .put("title", version.title)
                .put("markdown", version.markdown)
                .put("pages", JSONArray(version.pages))
                .put("createdAt", version.createdAt)
                .put("tags", JSONArray(version.tags))
                .put("folder", version.folder))
        }
        runCatching {
            temp.writeText(array.toString(), Charsets.UTF_8)
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
        }
    }

    fun restore(document: LuoScannerDocument, version: LuoScannerVersion): LuoScannerDocument =
        document.copy(
            title = version.title,
            markdown = version.markdown,
            pages = version.pages,
            tags = version.tags,
            folder = version.folder,
            updatedAt = System.currentTimeMillis()
        )
}

