package com.luo.apps

import android.content.Context
import android.util.Base64
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.ArrayDeque
import java.security.MessageDigest
import java.util.Locale
import java.io.ByteArrayOutputStream
import java.io.InputStream

internal fun matchesAgentReviewedHash(bytes: ByteArray, expectedHash: String?): Boolean {
    if (expectedHash.isNullOrBlank()) return false
    val actual = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }
    return actual.equals(expectedHash, ignoreCase = true)
}

internal fun validateAgentChangeBatch(changes: List<LuoAgentChange>) {
    require(changes.size <= 400) { "The change set exceeds the safe limit of 400 files. Refresh the review and split the changes." }
    val paths = HashSet<String>()
    require(changes.all { paths.add(it.path) }) {
        "The change set contains duplicate paths. Refresh the review before applying."
    }
}

internal object LuoAgentProjectSync {
    private const val MAX_FILES = 400
    private const val MAX_FILE_BYTES = 1_500_000
    private const val MAX_TOTAL_BYTES = 20_000_000
    private const val MAX_DEPTH = 20
    private val ignoredDirectories = setOf(".git", "node_modules", ".gradle", ".idea", ".venv", "build", "dist", ".ssh", ".aws", ".azure", ".gnupg")
    private val ignoredExactFiles = setOf(
        ".env", ".npmrc", ".pypirc", ".netrc", "local.properties",
        "keystore.properties", "key.properties", "credentials.json",
        "service-account.json", "secrets.json", "id_rsa", "id_ed25519"
    )
    private fun isSensitiveFile(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        return lower in ignoredExactFiles ||
            lower.startsWith(".env.") ||
            listOf(".pem", ".key", ".p12", ".pfx", ".jks", ".keystore", ".mobileprovision", ".gpg", ".asc").any { lower.endsWith(it) }
    }

    private fun readBounded(input: InputStream, maxBytes: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            require(total <= maxBytes) { "File exceeds the safe read limit." }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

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
                    if (name == ".git" || name == ".DS_Store" || isSensitiveFile(name)) continue
                    val relative = if (node.prefix.isEmpty()) name else node.prefix + "/" + name
                    if (relative.length > 512) throw IllegalArgumentException("Project path is too long: " + relative.take(80))

                    if (child.isDirectory) {
                        if (name in ignoredDirectories) continue
                        if (node.depth >= MAX_DEPTH) throw IllegalArgumentException("Project folder nesting exceeds the safe limit.")
                        queue.add(FolderNode(child, relative, node.depth + 1))
                    } else if (child.isFile) {
                        if (result.size >= MAX_FILES) throw IllegalArgumentException("Project has more than 400 files. Exclude generated folders and retry.")
                        val bytes = context.contentResolver.openInputStream(child.uri)?.use { readBounded(it, MAX_FILE_BYTES) }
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
    internal data class ApplySummary(val applied: List<String>, val conflicts: List<String>)

    private fun writeBytes(context: Context, target: DocumentFile, bytes: ByteArray) {
        context.contentResolver.openOutputStream(target.uri, "wt")?.use { stream ->
            stream.write(bytes)
            stream.flush()
        } ?: throw IllegalStateException("Storage provider refused the file write.")
    }

    private fun replaceWithRollback(context: Context, target: DocumentFile, original: ByteArray, replacement: ByteArray) {
        try {
            writeBytes(context, target, replacement)
        } catch (writeError: Exception) {
            try {
                writeBytes(context, target, original)
            } catch (rollbackError: Exception) {
                throw IllegalStateException(
                    "The update and automatic rollback both failed. Check this file before using it again.",
                    rollbackError
                )
            }
            throw IllegalStateException("The update failed; the original file was restored.", writeError)
        }
    }

    suspend fun applyChanges(
        context: Context,
        root: DocumentFile,
        changes: List<LuoAgentChange>,
        readRemote: suspend (String) -> ByteArray
    ): ApplySummary = withContext(Dispatchers.IO) {
        validateAgentChangeBatch(changes)
        val applied = ArrayList<String>()
        val conflicts = ArrayList<String>()
        var totalWritten = 0L

        for (change in changes.take(MAX_FILES)) {
            try {
                val parts = change.path.split("/")
                if (change.path.length > 512 || change.path.startsWith("/") || Regex("^[A-Za-z]:").containsMatchIn(change.path) || parts.isEmpty() || parts.any { it.isBlank() || it == "." || it == ".." || it in ignoredDirectories || isSensitiveFile(it) || it.contains("\\") || it.any { ch -> ch.code == 0 } }) {
                    conflicts.add(change.path + " — unsafe path")
                    continue
                }
                var parent = root
                var parentFailed = false
                for (segment in parts.dropLast(1)) {
                    val found = parent.findFile(segment)
                    parent = when {
                        found == null -> parent.createDirectory(segment)
                            ?: run { parentFailed = true; parent }
                        found.isDirectory -> found
                        else -> { parentFailed = true; parent }
                    }
                    if (parentFailed) break
                }
                if (parentFailed) {
                    conflicts.add(change.path + " — parent folder is not a directory")
                    continue
                }
                val name = parts.last()
                val existing = parent.findFile(name)
                when (change.status) {
                    "added" -> {
                        if (existing != null) {
                            conflicts.add(change.path + " — file already exists locally")
                            continue
                        }
                        val bytes = readRemote(change.path)
                        if (!matchesAgentReviewedHash(bytes, change.currentHash)) {
                            conflicts.add(change.path + " — remote output changed after review")
                            continue
                        }
                        if (bytes.size > 5_000_000 || totalWritten + bytes.size > MAX_TOTAL_BYTES) {
                            conflicts.add(change.path + " — output exceeds the safe download limit")
                            continue
                        }
                        val created = parent.createFile("application/octet-stream", name)
                        if (created == null) {
                            conflicts.add(change.path + " — could not create file")
                            continue
                        }
                        try {
                            context.contentResolver.openOutputStream(created.uri, "wt")?.use { it.write(bytes) }
                                ?: throw IllegalStateException("Could not write output file")
                            totalWritten += bytes.size
                            applied.add(change.path)
                        } catch (error: Exception) {
                            created.delete()
                            throw error
                        }
                    }
                    "modified" -> {
                        if (existing == null || !existing.isFile || change.baseHash.isNullOrBlank()) {
                            conflicts.add(change.path + " — original file is missing or changed")
                            continue
                        }
                        if (existing.length() > 5_000_000) {
                            conflicts.add(change.path + " — local file exceeds the safe comparison limit")
                            continue
                        }
                        val original = context.contentResolver.openInputStream(existing.uri)?.use { readBounded(it, 5_000_000) }
                            ?: throw IllegalStateException("Could not read local file")
                        if (!matchesAgentReviewedHash(original, change.baseHash)) {
                            conflicts.add(change.path + " — local file changed after sync")
                            continue
                        }
                        val bytes = readRemote(change.path)
                        if (!matchesAgentReviewedHash(bytes, change.currentHash)) {
                            conflicts.add(change.path + " — remote output changed after review")
                            continue
                        }
                        if (bytes.size > 5_000_000 || totalWritten + bytes.size > MAX_TOTAL_BYTES) {
                            conflicts.add(change.path + " — output exceeds the safe download limit")
                            continue
                        }
                        replaceWithRollback(context, existing, original, bytes)
                        totalWritten += bytes.size
                        applied.add(change.path)
                    }
                    "deleted" -> {
                        if (existing == null) {
                            applied.add(change.path + " (already absent)")
                            continue
                        }
                        if (!existing.isFile || change.baseHash.isNullOrBlank()) {
                            conflicts.add(change.path + " — cannot safely delete this item")
                            continue
                        }
                        if (existing.length() > 5_000_000) {
                            conflicts.add(change.path + " — local file exceeds the safe comparison limit")
                            continue
                        }
                        val original = context.contentResolver.openInputStream(existing.uri)?.use { readBounded(it, 5_000_000) }
                            ?: throw IllegalStateException("Could not read local file")
                        if (!matchesAgentReviewedHash(original, change.baseHash)) {
                            conflicts.add(change.path + " — local file changed after sync")
                            continue
                        }
                        if (existing.delete()) applied.add(change.path)
                        else conflicts.add(change.path + " — provider refused deletion")
                    }
                    else -> conflicts.add(change.path + " — unknown change type")
                }
            } catch (error: Exception) {
                conflicts.add(change.path + " — " + (error.message ?: "apply failed"))
            }
        }
        ApplySummary(applied, conflicts)
    }

}
