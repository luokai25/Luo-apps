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

    /**
     * Ordered line diff using an LCS table. Context lines are retained so additions and
     * removals appear at their actual position instead of being grouped by operation.
     * The bounded matrix keeps large OCR documents from allocating unbounded memory.
     */
    fun compareMarkdown(previous: String, current: String, limit: Int = 240): List<DiffLine> {
        val oldLines = previous.lines()
        val newLines = current.lines()
        if (oldLines == newLines) return emptyList()
        val prefix = oldLines.zip(newLines).takeWhile { it.first == it.second }.size
        val suffix = oldLines.asReversed().zip(newLines.asReversed())
            .takeWhile { it.first == it.second }.size.coerceAtMost(minOf(oldLines.size, newLines.size) - prefix)
        val oldMiddle = oldLines.subList(prefix, oldLines.size - suffix)
        val newMiddle = newLines.subList(prefix, newLines.size - suffix)
        val result = ArrayList<DiffLine>()
        if (prefix > 0) result += DiffLine(" ", oldLines[prefix - 1])
        val cells = oldMiddle.size.toLong() * newMiddle.size.toLong()
        if (cells <= 4_000_000L) {
            val columns = newMiddle.size + 1
            val table = IntArray((oldMiddle.size + 1) * columns)
            for (i in oldMiddle.size - 1 downTo 0) {
                for (j in newMiddle.size - 1 downTo 0) {
                    val index = i * columns + j
                    table[index] = if (oldMiddle[i] == newMiddle[j]) {
                        1 + table[(i + 1) * columns + j + 1]
                    } else {
                        maxOf(table[(i + 1) * columns + j], table[i * columns + j + 1])
                    }
                }
            }
            var i = 0
            var j = 0
            while (i < oldMiddle.size || j < newMiddle.size) {
                when {
                    i < oldMiddle.size && j < newMiddle.size && oldMiddle[i] == newMiddle[j] -> {
                        result += DiffLine(" ", oldMiddle[i]); i++; j++
                    }
                    i < oldMiddle.size && (j >= newMiddle.size ||
                        table[(i + 1) * columns + j] >= table[i * columns + j + 1]) -> {
                        result += DiffLine("−", oldMiddle[i]); i++
                    }
                    j < newMiddle.size -> {
                        result += DiffLine("+", newMiddle[j]); j++
                    }
                }
                if (result.size >= limit) break
            }
        } else {
            // For exceptionally large edits, preserve sequence and bound work/memory.
            oldMiddle.take(limit / 2).forEach { result += DiffLine("−", it) }
            newMiddle.take(limit - result.size).forEach { result += DiffLine("+", it) }
        }
        if (suffix > 0 && result.size < limit) result += DiffLine(" ", oldLines.last())
        return result.take(limit)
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
            val score = if (chapterRequested) {
                if (requestedChapterActive && !trimmed.startsWith("#")) 1 else 0
            } else {
                expanded.count { term -> normalized.contains(term) }
            }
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

