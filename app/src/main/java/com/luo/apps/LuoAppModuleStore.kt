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

internal data class LuoAppModuleInstallPreview(
    val candidate: LuoAppModuleManifest,
    val installed: LuoAppModuleManifest?,
    val allowed: Boolean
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
            val count = readStreamChunkSafely(input, buffer)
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
        LuoAppModuleVersion.compare(version, version) // Strict SemVer 2.0 validation.
        require(entry == "index.html") { "The entry file must be index.html." }
        val permissions = if (json.has("permissions")) json.optJSONArray("permissions")
            ?: throw IllegalArgumentException("Module permissions must be an array.") else JSONArray()
        require(permissions.length() == 0) { "This first module runtime is offline-only and does not grant device permissions." }
        return LuoAppModuleManifest(id, name, version, entry, description, icon)
    }

    fun list(context: Context): List<LuoAppModuleManifest> {
        val root = moduleRoot(context)
        if (!root.isDirectory) return emptyList()
        val recoveryDirs = root.listFiles().orEmpty()
            .filter { it.isDirectory && listOf(".previous", ".rollback", ".failed").any(it.name::endsWith) }
            .sortedBy { dir ->
                when {
                    dir.name.endsWith(".previous") -> 0
                    dir.name.endsWith(".rollback") -> 1
                    else -> 2
                }
            }
        recoveryDirs.forEach { recovery ->
            val suffix = listOf(".previous", ".rollback", ".failed").firstOrNull(recovery.name::endsWith) ?: return@forEach
            val id = recovery.name.removePrefix(".").removeSuffix(suffix)
            if (!Regex("^[a-z0-9][a-z0-9-]{1,39}$").matches(id)) return@forEach
            val destination = File(root, id)
            val previous = File(root, ".$id.previous")
            if (!destination.exists()) {
                // Restore the best available package when an operation died mid-rename.
                recovery.renameTo(destination)
            } else if (suffix != ".previous" && !previous.exists()) {
                // Preserve a stranded rollback/failed package as the next rollback point.
                recovery.renameTo(previous)
            }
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

    /** Repairs interrupted install/rollback renames before applying version policy. */
    private fun recoverBeforeInstall(root: File, id: String): LuoAppModuleManifest? {
        require(Regex("^[a-z0-9][a-z0-9-]{1,39}$").matches(id)) { "Invalid module ID." }
        if (!root.exists() && !root.mkdirs()) throw IllegalStateException("Could not create the Luo modules folder.")
        val destination = File(root, id)
        val backup = File(root, ".$id.previous")
        val rollback = File(root, ".$id.rollback")
        val failed = File(root, ".$id.failed")
        if (!destination.exists()) {
            val recovery = listOf(backup, rollback, failed).firstOrNull { it.isDirectory }
            if (recovery != null && !recovery.renameTo(destination)) {
                throw IllegalStateException("Could not restore the interrupted module operation from " + recovery.name + ".")
            }
        } else {
            val activeManifest = File(destination, MANIFEST_FILE)
            val parsed = runCatching { parseManifest(activeManifest.readText(Charsets.UTF_8)) }
                .getOrElse { throw IllegalStateException("An installed app folder exists but its manifest is invalid. Remove or recover it before installing another version.", it) }
            require(parsed.id == id) { "Installed module folder does not match its manifest ID." }
            if (!backup.exists() && rollback.isDirectory && rollback.renameTo(backup)) Unit
            if (!backup.exists() && failed.isDirectory && failed.renameTo(backup)) Unit
        }
        return if (destination.exists()) {
            val manifestFile = File(destination, MANIFEST_FILE)
            runCatching { parseManifest(manifestFile.readText(Charsets.UTF_8)) }
                .getOrElse { throw IllegalStateException("Could not validate the recovered module package.", it) }
        } else null
    }

    fun preview(context: Context, sourceRoot: DocumentFile): LuoAppModuleInstallPreview {
        require(sourceRoot.exists() && sourceRoot.isDirectory) { "Choose the generated app project folder." }
        val manifestFile = sourceRoot.findFile(MANIFEST_FILE)
            ?: throw IllegalArgumentException("Missing luo.app.json. Ask Claude to create a Luo App Module manifest first.")
        val bytes = context.contentResolver.openInputStream(manifestFile.uri)?.use { readBounded(it, 32_768) }
            ?: throw IllegalStateException("Could not read luo.app.json.")
        val candidate = parseManifest(bytes.toString(Charsets.UTF_8))
        val installed = recoverBeforeInstall(moduleRoot(context).canonicalFile, candidate.id)
        val allowed = installed == null || LuoAppModuleVersion.isUpgrade(installed.version, candidate.version)
        return LuoAppModuleInstallPreview(candidate, installed, allowed)
    }

    fun install(context: Context, sourceRoot: DocumentFile): LuoAppModuleManifest {
        require(sourceRoot.exists() && sourceRoot.isDirectory) { "Choose the generated app project folder." }
        val manifestFile = sourceRoot.findFile(MANIFEST_FILE)
            ?: throw IllegalArgumentException("Missing luo.app.json. Ask Claude to create a Luo App Module manifest first.")
        val manifestBytes = context.contentResolver.openInputStream(manifestFile.uri)?.use { readBounded(it, 32_768) }
            ?: throw IllegalStateException("Could not read luo.app.json.")
        val manifest = parseManifest(manifestBytes.toString(Charsets.UTF_8))
        val root = moduleRoot(context).canonicalFile
        val installed = recoverBeforeInstall(root, manifest.id)
        if (installed != null) {
            require(LuoAppModuleVersion.isUpgrade(installed.version, manifest.version)) {
                "An app with this ID is already installed at v${installed.version}. Only a higher version can replace it with v${manifest.version}."
            }
        }
        if (!root.exists() && !root.mkdirs()) throw IllegalStateException("Could not create the Luo modules folder.")
        val staging = File(root, ".${manifest.id}.installing")
        val destination = File(root, manifest.id)
        val backup = File(root, ".${manifest.id}.previous")
        staging.deleteRecursively()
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
            // Replace the previous rollback point only after the candidate package is fully validated.
            if (backup.exists() && !backup.deleteRecursively()) {
                throw IllegalStateException("Could not clear the older rollback version.")
            }
            if (destination.exists() && !destination.renameTo(backup)) {
                throw IllegalStateException("Could not preserve the currently installed module version.")
            }
            if (!staging.renameTo(destination)) {
                if (backup.exists() && !backup.renameTo(destination)) {
                    throw IllegalStateException("Activation failed and automatic restore failed. Previous package is preserved in the recovery folder.")
                }
                throw IllegalStateException("Could not activate the new module version.")
            }
            // Keep .previous as the last known-good package until a later successful update or explicit rollback.
            manifest
        } catch (error: Exception) {
            staging.deleteRecursively()
            if (backup.exists() && !destination.exists()) backup.renameTo(destination)
            throw error
        }
    }

    /**
     * Restores the last known-good package. The current package is retained until
     * the backup has been moved into place, so a failed rename can be recovered.
     */
    fun rollback(context: Context, id: String): LuoAppModuleManifest {
        require(Regex("^[a-z0-9][a-z0-9-]{1,39}$").matches(id)) { "Invalid module ID." }
        val root = moduleRoot(context).canonicalFile
        val destination = File(root, id)
        val backup = File(root, ".$id.previous")
        require(destination.isDirectory && backup.isDirectory) { "No previous version is available to restore." }
        val failed = File(root, ".$id.rollback")
        failed.deleteRecursively()
        if (!destination.renameTo(failed)) throw IllegalStateException("Could not stage the current version for rollback.")
        if (!backup.renameTo(destination)) {
            failed.renameTo(destination)
            throw IllegalStateException("Could not activate the previous version.")
        }
        val restored = runCatching {
            parseManifest(File(destination, MANIFEST_FILE).readText(Charsets.UTF_8))
        }.getOrElse { error ->
            destination.renameTo(backup)
            failed.renameTo(destination)
            throw IllegalStateException("The saved previous version is invalid.", error)
        }
        if (!failed.renameTo(backup)) failed.renameTo(File(root, ".$id.failed"))
        return restored
    }

    fun hasRollback(context: Context, id: String): Boolean {
        if (!Regex("^[a-z0-9][a-z0-9-]{1,39}$").matches(id)) return false
        val root = moduleRoot(context)
        return File(root, id).isDirectory && File(root, ".$id.previous").isDirectory
    }

    fun previousVersion(context: Context, id: String): LuoAppModuleManifest? {
        if (!Regex("^[a-z0-9][a-z0-9-]{1,39}$").matches(id)) return null
        val manifest = File(File(moduleRoot(context), ".$id.previous"), MANIFEST_FILE)
        return runCatching {
            if (manifest.isFile) parseManifest(manifest.readText(Charsets.UTF_8)) else null
        }.getOrNull()
    }

    fun delete(context: Context, id: String): Boolean {
        if (!Regex("^[a-z0-9][a-z0-9-]{1,39}$").matches(id)) return false
        val root = moduleRoot(context)
        val active = File(root, id).deleteRecursively()
        val backup = File(root, ".$id.previous")
        val backupDeleted = backup.deleteRecursively()
        return active || backupDeleted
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
