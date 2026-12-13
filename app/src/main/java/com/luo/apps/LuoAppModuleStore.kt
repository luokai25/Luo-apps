package com.luo.apps

import android.content.Context
import androidx.documentfile.provider.DocumentFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Locale

internal data class LuoAppModuleManifest(
    val id: String,
    val name: String,
    val version: String,
    val entry: String,
    val description: String,
    val icon: String?
)

internal object LuoAppModuleStore {
    private const val MANIFEST_FILE = "luo.app.json"
    private const val MAX_FILES = 300
    private const val MAX_FILE_BYTES = 3_000_000L
    private const val MAX_TOTAL_BYTES = 15_000_000L
    private val allowedExtensions = setOf("html", "htm", "css", "js", "json", "svg", "png", "jpg", "jpeg", "webp", "woff2", "txt")
    private val ignoredNames = setOf(
        ".git", "node_modules", ".gradle", ".idea", ".venv", "build", "dist",
        ".env", ".ssh", ".aws", "secrets", "credentials", "local.properties",
        "keystore.properties", "key.properties", "credentials.json",
        "service-account.json", "secrets.json", "id_rsa", "id_ed25519"
    )
    private val secretSuffixes = listOf(".pem", ".key", ".p12", ".pfx", ".jks", ".keystore", ".mobileprovision", ".gpg", ".asc")

    private fun isSensitiveName(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        return lower in ignoredNames || lower.startsWith(".env.") || secretSuffixes.any { lower.endsWith(it) }
    }

    private fun readBounded(input: InputStream, maxBytes: Long): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            require(total <= maxBytes) { "File exceeds the safe read limit." }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    private fun moduleRoot(context: Context) = File(context.filesDir, "luo_modules")

    fun parseManifest(text: String): LuoAppModuleManifest {
        require(text.toByteArray(Charsets.UTF_8).size <= 32_768) { "luo.app.json is too large." }
        val json = JSONObject(text)
        require(json.opt("id") is String && json.opt("name") is String && json.opt("version") is String) {
            "Module id, name and version must be JSON strings."
        }
        require(!json.has("entry") || json.opt("entry") is String) { "Module entry must be a string." }
        require(!json.has("description") || json.opt("description") is String) { "Module description must be a string." }
        require(!json.has("icon") || json.opt("icon") is String) { "Module icon must be a string." }
        val id = json.getString("id")
        val name = json.getString("name")
        val version = json.getString("version")
        val entry = json.optString("entry", "index.html")
        val description = if (json.has("description")) json.optString("description").take(240) else ""
        val icon = json.optString("icon").takeIf { it.isNotBlank() }
        if (icon != null) require(
            icon.length <= 160 && !icon.startsWith("/") && !icon.contains("\\") &&
                icon.split("/").all { Regex("^[A-Za-z0-9_-][A-Za-z0-9_.-]*$").matches(it) && it != "." && it != ".." } &&
                icon.substringAfterLast('.', "").lowercase(Locale.ROOT) in setOf("png", "jpg", "jpeg", "webp")
        ) { "Module icon must be a local PNG, JPG or WebP image path." }
        require(Regex("^[a-z0-9][a-z0-9-]{1,39}$").matches(id)) { "Module id must use 2–40 lowercase letters, numbers or hyphens." }
        require(name.isNotBlank() && name.length <= 40 && name.none { it.isISOControl() }) { "Module name must be 1–40 printable characters." }
        require(Regex("^\\d+\\.\\d+\\.\\d+(?:[-+][A-Za-z0-9.-]+)?$").matches(version)) { "Module version must use semantic versioning." }
        require(entry == "index.html") { "The entry file must be index.html." }
        val permissions = if (json.has("permissions")) json.optJSONArray("permissions")
            ?: throw IllegalArgumentException("Module permissions must be an array.") else JSONArray()
        require(permissions.length() == 0) { "This first module runtime is offline-only and does not grant device permissions." }
        return LuoAppModuleManifest(id, name, version, entry, description, icon)
    }

    fun list(context: Context): List<LuoAppModuleManifest> {
        val root = moduleRoot(context)
        if (!root.isDirectory) return emptyList()
        root.listFiles().orEmpty().filter { it.isDirectory && it.name.endsWith(".previous") }.forEach { backup ->
            val id = backup.name.removePrefix(".").removeSuffix(".previous")
            val destination = File(root, id)
            if (!destination.exists() && Regex("^[a-z0-9][a-z0-9-]{1,39}$").matches(id)) backup.renameTo(destination)
            else backup.deleteRecursively()
        }
        root.listFiles().orEmpty().filter { it.isDirectory && it.name.endsWith(".installing") }.forEach { it.deleteRecursively() }
        return root.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") }.mapNotNull { dir ->
            runCatching { parseManifest(File(dir, MANIFEST_FILE).readText(Charsets.UTF_8)) }.getOrNull()
        }.sortedBy { it.name.lowercase(Locale.ROOT) }
    }

    fun get(context: Context, id: String): LuoAppModuleManifest? {
        if (!Regex("^[a-z0-9][a-z0-9-]{1,39}$").matches(id)) return null
        val file = File(File(moduleRoot(context), id), MANIFEST_FILE)
        return runCatching { if (file.isFile) parseManifest(file.readText(Charsets.UTF_8)) else null }.getOrNull()
    }

    fun install(context: Context, sourceRoot: DocumentFile): LuoAppModuleManifest {
        require(sourceRoot.exists() && sourceRoot.isDirectory) { "Choose the generated app project folder." }
        val manifestFile = sourceRoot.findFile(MANIFEST_FILE)
            ?: throw IllegalArgumentException("Missing luo.app.json. Ask Claude to create a Luo App Module manifest first.")
        val manifestBytes = context.contentResolver.openInputStream(manifestFile.uri)?.use { readBounded(it, 32_768) }
            ?: throw IllegalStateException("Could not read luo.app.json.")
        val manifest = parseManifest(manifestBytes.toString(Charsets.UTF_8))
        val root = moduleRoot(context).canonicalFile
        if (!root.exists() && !root.mkdirs()) throw IllegalStateException("Could not create the Luo modules folder.")
        val staging = File(root, ".${manifest.id}.installing")
        val destination = File(root, manifest.id)
        val backup = File(root, ".${manifest.id}.previous")
        staging.deleteRecursively()
        backup.deleteRecursively()
        if (!staging.mkdirs()) throw IllegalStateException("Could not prepare module installation.")

        var count = 0
        var total = 0L
        var hasEntry = false
        return try {
            fun copyFolder(folder: DocumentFile, parent: File, relativePrefix: String) {
                for (child in folder.listFiles()) {
                    val name = child.name ?: throw IllegalArgumentException("A module file has no name.")
                    if (name.startsWith(".") || isSensitiveName(name)) continue
                    require(name.isNotBlank() && name != "." && name != ".." && !name.contains("/") && !name.contains("\\") && name.none { it.isISOControl() }) {
                        "Unsafe module path: $name"
                    }
                    val relative = if (relativePrefix.isEmpty()) name else "$relativePrefix/$name"
                    require(relative.length <= 240 && relative.split("/").none { it == "." || it == ".." }) { "Module path is too long or unsafe." }
                    if (child.isDirectory) {
                        val target = File(parent, name)
                        if (!target.mkdirs()) throw IllegalStateException("Could not create module folder: $relative")
                        copyFolder(child, target, relative)
                    } else if (child.isFile) {
                        val extension = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                        if (relative != MANIFEST_FILE && extension !in allowedExtensions) continue
                        count++
                        require(count <= MAX_FILES) { "A module can contain at most 300 files." }
                        val bytes = context.contentResolver.openInputStream(child.uri)?.use { readBounded(it, MAX_FILE_BYTES) }
                            ?: throw IllegalStateException("Could not read module file: $relative")
                        total += bytes.size
                        require(total <= MAX_TOTAL_BYTES) { "Module exceeds the 15 MB installed size limit." }
                        val target = File(parent, name).canonicalFile
                        require(target.path.startsWith(staging.canonicalPath + File.separator)) { "Module path escaped its installation folder." }
                        val output = if (relative == manifest.entry) {
                            hasEntry = true
                            injectPolicy(bytes.toString(Charsets.UTF_8)).toByteArray(Charsets.UTF_8)
                        } else bytes
                        FileOutputStream(target).use { it.write(output) }
                    }
                }
            }
            copyFolder(sourceRoot, staging, "")
            require(hasEntry && File(staging, manifest.entry).isFile) { "Missing index.html entry point." }
            if (manifest.icon != null) require(File(staging, manifest.icon).isFile) { "The manifest icon file was not found." }
            if (destination.exists() && !destination.renameTo(backup)) throw IllegalStateException("Could not preserve the previous module version.")
            if (!staging.renameTo(destination)) {
                if (backup.exists()) backup.renameTo(destination)
                throw IllegalStateException("Could not activate the new module version.")
            }
            backup.deleteRecursively()
            manifest
        } catch (error: Exception) {
            staging.deleteRecursively()
            if (backup.exists() && !destination.exists()) backup.renameTo(destination)
            throw error
        }
    }

    fun delete(context: Context, id: String): Boolean {
        if (!Regex("^[a-z0-9][a-z0-9-]{1,39}$").matches(id)) return false
        return File(moduleRoot(context), id).deleteRecursively()
    }

    fun moduleDirectory(context: Context): File = moduleRoot(context)

    fun iconFile(context: Context, manifest: LuoAppModuleManifest): File? {
        val relative = manifest.icon ?: return null
        val moduleDir = File(moduleRoot(context), manifest.id).canonicalFile
        val icon = File(moduleDir, relative).canonicalFile
        return icon.takeIf { it.path.startsWith(moduleDir.path + File.separator) && it.isFile }
    }

    private fun injectPolicy(html: String): String {
        require(html.length <= MAX_FILE_BYTES) { "index.html is too large." }
        val csp = """<meta http-equiv="Content-Security-Policy" content="default-src 'self' data:; img-src 'self' data: blob:; style-src 'self' 'unsafe-inline'; script-src 'self' 'unsafe-inline'; font-src 'self' data:; connect-src 'none'; worker-src 'none'; manifest-src 'none'; object-src 'none'; frame-src 'none'; form-action 'none'; base-uri 'none'">"""
        val head = Regex("(?i)<head[^>]*>").find(html)
        return if (head != null) html.replaceRange(head.range, head.value + csp) else csp + html
    }
}
