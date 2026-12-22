package com.luo.apps

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal data class LuoScannerDocument(
    val id: String,
    val title: String,
    val folder: String,
    val markdown: String,
    val pages: List<String>,
    val favorite: Boolean = false,
    val archived: Boolean = false,
    val trashed: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis(),
    val tags: List<String> = emptyList()
) {
    fun pageUris(): List<Uri> = pages.map(Uri::parse)
}

internal object LuoScannerLibrary {
    private fun file(context: Context) = File(context.filesDir, "luo-scanner-library.json")

    fun load(context: Context): List<LuoScannerDocument> = runCatching {
        val root = JSONArray(if (file(context).exists()) file(context).readText(Charsets.UTF_8) else "[]")
        (0 until root.length()).mapNotNull { index ->
            val item = root.optJSONObject(index) ?: return@mapNotNull null
            val pageArray = item.optJSONArray("pages") ?: JSONArray()
            LuoScannerDocument(
                id = item.optString("id").ifBlank { UUID.randomUUID().toString() },
                title = item.optString("title", "Untitled document"),
                folder = item.optString("folder", "General"),
                markdown = item.optString("markdown", ""),
                pages = (0 until pageArray.length()).mapNotNull { pageArray.optString(it).takeIf(String::isNotBlank) },
                favorite = item.optBoolean("favorite"),
                archived = item.optBoolean("archived"),
                trashed = item.optBoolean("trashed"),
                updatedAt = item.optLong("updatedAt", 0L),
                tags = (item.optJSONArray("tags")?.let { tags -> (0 until tags.length()).mapNotNull { tags.optString(it).takeIf(String::isNotBlank) } } ?: emptyList())
            )
        }
    }.getOrDefault(emptyList())

    fun save(context: Context, documents: List<LuoScannerDocument>) {
        val previousById = load(context).associateBy { it.id }
        documents.forEach { next ->
            previousById[next.id]?.let { previous ->
                LuoScannerVersionStore.captureBeforeChange(context, previous, next)
            }
        }
        val array = JSONArray()
        documents.forEach { doc ->
            array.put(JSONObject()
                .put("id", doc.id)
                .put("title", doc.title)
                .put("folder", doc.folder)
                .put("markdown", doc.markdown)
                .put("pages", JSONArray(doc.pages))
                .put("favorite", doc.favorite)
                .put("archived", doc.archived)
                .put("trashed", doc.trashed)
                .put("updatedAt", doc.updatedAt)
                .put("tags", JSONArray(doc.tags)))
        }
        val target = file(context)
        val temporary = File(context.filesDir, "luo-scanner-library.tmp")
        temporary.writeText(array.toString(), Charsets.UTF_8)
        if (target.exists() && !target.delete()) {
            temporary.delete()
            throw IllegalStateException("Could not replace the scanner library index.")
        }
        if (!temporary.renameTo(target)) {
            temporary.copyTo(target, overwrite = true)
            temporary.delete()
        }
    }

    fun create(title: String = "Untitled document", folder: String = "General") =
        LuoScannerDocument(UUID.randomUUID().toString(), title, folder, "", emptyList())

    fun upsert(context: Context, document: LuoScannerDocument) {
        val all = load(context).filterNot { it.id == document.id } + document.copy(updatedAt = System.currentTimeMillis())
        save(context, all)
    }
}
