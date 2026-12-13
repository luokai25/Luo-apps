package com.luo.apps

import android.content.Context
import android.util.Base64
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.ArrayDeque

internal object LuoAgentProjectSync {
    private const val MAX_FILES = 400
    private const val MAX_FILE_BYTES = 1_500_000
    private const val MAX_TOTAL_BYTES = 20_000_000
    private const val MAX_DEPTH = 20
    private val ignoredDirectories = setOf(".git", "node_modules", ".gradle", ".idea", ".venv", "build", "dist")

    private data class FolderNode(val folder: DocumentFile, val prefix: String, val depth: Int)

    suspend fun collect(context: Context, root: DocumentFile): List<LuoAgentProjectFile> =
        withContext(Dispatchers.IO) {
            require(root.exists() && root.isDirectory) { "Choose a project folder before starting Claude." }
            val queue = ArrayDeque<FolderNode>()
            queue.add(FolderNode(root, "", 0))
            val result = ArrayList<LuoAgentProjectFile>()
            var totalBytes = 0L

            while (queue.isNotEmpty()) {
                val node = queue.removeFirst()
                val children = node.folder.listFiles().sortedBy { it.name.orEmpty() }
                for (child in children) {
                    val name = child.name ?: continue
                    if (name.isBlank() || name == "." || name == ".." || name.contains("/") || name.contains("\\") || name.contains('\u0000')) {
                        throw IllegalArgumentException("Project contains an unsafe file or folder name.")
                    }
                    if (name == ".git" || name == ".DS_Store") continue
                    val relative = if (node.prefix.isEmpty()) name else node.prefix + "/" + name
                    if (relative.length > 512) throw IllegalArgumentException("Project path is too long: " + relative.take(80))

                    if (child.isDirectory) {
                        if (name in ignoredDirectories) continue
                        if (node.depth >= MAX_DEPTH) throw IllegalArgumentException("Project folder nesting exceeds the safe limit.")
                        queue.add(FolderNode(child, relative, node.depth + 1))
                    } else if (child.isFile) {
                        if (result.size >= MAX_FILES) throw IllegalArgumentException("Project has more than 400 files. Exclude generated folders and retry.")
                        val bytes = context.contentResolver.openInputStream(child.uri)?.use { it.readBytes() }
                            ?: throw IllegalStateException("Could not read project file: " + relative)
                        if (bytes.size > MAX_FILE_BYTES) {
                            throw IllegalArgumentException("File exceeds 1.5 MB and cannot be synced: " + relative)
                        }
                        totalBytes += bytes.size
                        if (totalBytes > MAX_TOTAL_BYTES) {
                            throw IllegalArgumentException("Project upload exceeds 20 MB. Exclude large assets and retry.")
                        }
                        result.add(LuoAgentProjectFile(relative, Base64.encodeToString(bytes, Base64.NO_WRAP)))
                    }
                }
            }
            result.sortedBy { it.path }
        }
}
