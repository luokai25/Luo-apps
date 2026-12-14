package com.luo.apps

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID

internal data class GallerySavedClip(
    val uri: String,
    val durationMs: Long,
    val startMs: Long,
    val endMs: Long
)

internal data class GallerySavedAudioTrack(
    val uri: String,
    val durationMs: Long,
    val startMs: Long,
    val endMs: Long,
    val timelineStartMs: Long = 0L,
    val volume: Float = 1f,
    val muted: Boolean = false
)

internal data class GalleryVideoProjectDraft(
    val sourceUri: String,
    val sourceDurationMs: Long,
    val sourceStartMs: Long,
    val sourceEndMs: Long,
    val clips: List<GallerySavedClip>,
    val audioTrack: GallerySavedAudioTrack? = null,
    val updatedAtEpochMs: Long = System.currentTimeMillis(),
    val projectId: String = UUID.randomUUID().toString(),
    val projectName: String = "Video project"
)

/** Versioned project snapshots. Video bytes stay in MediaStore; only URI references and edit decisions are saved. */
internal object GalleryVideoProjectStore {
    const val MAX_PROJECT_BYTES = 256 * 1024
    const val MAX_PROJECT_NAME_LENGTH = 80
    private const val FORMAT = "LuoGalleryVideoProject"
    private const val VERSION = 3
    private const val MAX_CLIPS = 64
    private const val MAX_URI_LENGTH = 4096

    fun encode(project: GalleryVideoProjectDraft): ByteArray {
        validate(project)
        val clips = JSONArray()
        project.clips.forEach { clip ->
            clips.put(JSONObject()
                .put("uri", clip.uri)
                .put("durationMs", clip.durationMs)
                .put("startMs", clip.startMs)
                .put("endMs", clip.endMs))
        }
        val root = JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("projectId", project.projectId)
            .put("projectName", project.projectName)
            .put("sourceUri", project.sourceUri)
            .put("sourceDurationMs", project.sourceDurationMs)
            .put("sourceStartMs", project.sourceStartMs)
            .put("sourceEndMs", project.sourceEndMs)
            .put("updatedAtEpochMs", project.updatedAtEpochMs)
            .put("clips", clips)
            .put("audioTrack", project.audioTrack?.let { audio ->
                JSONObject()
                    .put("uri", audio.uri)
                    .put("durationMs", audio.durationMs)
                    .put("startMs", audio.startMs)
                    .put("endMs", audio.endMs)
                    .put("timelineStartMs", audio.timelineStartMs)
                    .put("volume", audio.volume.toDouble())
                    .put("muted", audio.muted)
            } ?: JSONObject.NULL)
        val bytes = root.toString().toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_PROJECT_BYTES) throw IOException("Gallery project is too large")
        return bytes
    }

    fun decode(bytes: ByteArray): GalleryVideoProjectDraft {
        if (bytes.isEmpty() || bytes.size > MAX_PROJECT_BYTES) throw IOException("Invalid Gallery project size")
        try {
            val root = JSONObject(String(bytes, Charsets.UTF_8))
            if (requiredString(root, "format") != FORMAT) throw IOException("Unsupported Gallery project format")
            val version = requiredLong(root, "version")
            if (version !in 1L..VERSION.toLong()) throw IOException("Unsupported Gallery project version")
            val array = root.optJSONArray("clips") ?: throw IOException("Project clips are missing")
            if (array.length() > MAX_CLIPS) throw IOException("Too many Gallery project clips")
            val clips = (0 until array.length()).map { index ->
                val item = array.optJSONObject(index) ?: throw IOException("Invalid Gallery clip")
                GallerySavedClip(
                    requiredString(item, "uri"), requiredLong(item, "durationMs"),
                    requiredLong(item, "startMs"), requiredLong(item, "endMs")
                )
            }
            val sourceUri = requiredString(root, "sourceUri")
            val legacyId = "legacy-${digest(sourceUri).take(32)}"
            return GalleryVideoProjectDraft(
                sourceUri = sourceUri,
                sourceDurationMs = requiredLong(root, "sourceDurationMs"),
                sourceStartMs = requiredLong(root, "sourceStartMs"),
                sourceEndMs = requiredLong(root, "sourceEndMs"),
                clips = clips,
                audioTrack = if (version >= 3L) root.optJSONObject("audioTrack")?.let { audio ->
                    val volume = audio.optDouble("volume", Double.NaN)
                    if (!volume.isFinite() || volume > Float.MAX_VALUE || volume < -Float.MAX_VALUE) throw IOException("Invalid Gallery audio volume")
                    GallerySavedAudioTrack(
                        uri = requiredString(audio, "uri"),
                        durationMs = requiredLong(audio, "durationMs"),
                        startMs = requiredLong(audio, "startMs"),
                        endMs = requiredLong(audio, "endMs"),
                        timelineStartMs = requiredLong(audio, "timelineStartMs"),
                        volume = volume.toFloat(),
                        muted = audio.optBoolean("muted", false)
                    )
                } else null,
                updatedAtEpochMs = requiredLong(root, "updatedAtEpochMs"),
                projectId = if (version >= 2L) requiredString(root, "projectId") else legacyId,
                projectName = if (version >= 2L) requiredString(root, "projectName") else "Video project"
            ).also(::validate)
        } catch (error: IOException) {
            throw error
        } catch (error: JSONException) {
            throw IOException("Malformed Gallery project", error)
        } catch (error: RuntimeException) {
            throw IOException("Malformed Gallery project", error)
        }
    }

    @Synchronized
    fun save(filesDir: File, project: GalleryVideoProjectDraft) {
        val bytes = encode(project)
        if (!filesDir.exists() && !filesDir.mkdirs()) throw IOException("Cannot create Gallery project directory")
        val target = projectFile(filesDir, project.projectId)
        val temporary = File(filesDir, target.name + ".tmp")
        val backup = File(filesDir, target.name + ".bak")
        try {
            FileOutputStream(temporary).use { output ->
                output.write(bytes)
                output.fd.sync()
            }
            if (backup.exists() && !backup.delete()) throw IOException("Cannot clear old project backup")
            if (target.exists() && !target.renameTo(backup)) throw IOException("Cannot rotate previous Gallery project")
            if (!temporary.renameTo(target)) {
                if (backup.exists()) backup.renameTo(target)
                throw IOException("Cannot commit Gallery project snapshot")
            }
        } finally {
            temporary.delete()
        }
    }

    @Synchronized
    fun load(filesDir: File, sourceUri: String, projectId: String? = null): GalleryVideoProjectDraft? {
        if (projectId != null) {
            val target = projectFile(filesDir, projectId)
            val found = readWithBackup(target) ?: return null
            if (found.sourceUri != sourceUri || found.projectId != projectId) throw IOException("Gallery project identity mismatch")
            return found
        }
        return listProjects(filesDir).filter { it.sourceUri == sourceUri }.maxByOrNull { it.updatedAtEpochMs }
    }

    @Synchronized
    fun listProjects(filesDir: File): List<GalleryVideoProjectDraft> {
        if (!filesDir.exists()) return emptyList()
        return filesDir.listFiles()
            ?.filter {
                it.isFile && it.name.startsWith("gallery-video-") &&
                    (it.name.endsWith(".lgp") || it.name.endsWith(".lgp.bak"))
            }
            ?.map { file ->
                if (file.name.endsWith(".lgp.bak")) File(file.parentFile, file.name.removeSuffix(".bak")) else file
            }
            ?.distinctBy { it.name }
            ?.mapNotNull { file -> runCatching { readWithBackup(file) }.getOrNull() }
            ?.groupBy { it.projectId }
            ?.values
            ?.mapNotNull { versions -> versions.maxByOrNull { it.updatedAtEpochMs } }
            ?.sortedByDescending { it.updatedAtEpochMs }
            .orEmpty()
    }

    @Synchronized
    fun rename(filesDir: File, projectId: String, name: String): GalleryVideoProjectDraft {
        val cleanName = name.trim().take(MAX_PROJECT_NAME_LENGTH)
        if (cleanName.isBlank()) throw IOException("Project name cannot be empty")
        val current = findProject(filesDir, projectId)
        return current.copy(projectName = cleanName, updatedAtEpochMs = System.currentTimeMillis()).also { save(filesDir, it) }
    }

    @Synchronized
    fun duplicate(filesDir: File, projectId: String): GalleryVideoProjectDraft {
        val current = findProject(filesDir, projectId)
        val duplicate = current.copy(
            projectId = UUID.randomUUID().toString(),
            projectName = "Copy of ${current.projectName}".take(MAX_PROJECT_NAME_LENGTH),
            updatedAtEpochMs = System.currentTimeMillis()
        )
        save(filesDir, duplicate)
        return duplicate
    }

    @Synchronized
    fun relinkSource(filesDir: File, projectId: String, replacementUri: String, replacementDurationMs: Long): GalleryVideoProjectDraft {
        if (replacementUri.isBlank() || replacementUri.length > MAX_URI_LENGTH) throw IOException("Invalid replacement source URI")
        val current = findProject(filesDir, projectId)
        if (replacementDurationMs <= 0L || replacementDurationMs != current.sourceDurationMs) {
            throw IOException("Replacement source duration does not match the saved project")
        }
        return current.copy(sourceUri = replacementUri, updatedAtEpochMs = System.currentTimeMillis()).also { save(filesDir, it) }
    }

    @Synchronized
    fun delete(filesDir: File, projectId: String): Boolean {
        val current = listProjects(filesDir).firstOrNull { it.projectId == projectId } ?: return false
        val target = projectFile(filesDir, projectId)
        val backup = File(filesDir, target.name + ".bak")
        var success = true
        if (target.exists() && !target.delete()) success = false
        if (backup.exists() && !backup.delete()) success = false
        if (projectId.startsWith("legacy-")) {
            val legacy = legacyProjectFile(filesDir, current.sourceUri)
            if (legacy.exists() && !legacy.delete()) success = false
            val legacyBackup = File(filesDir, legacy.name + ".bak")
            if (legacyBackup.exists() && !legacyBackup.delete()) success = false
        }
        return success
    }

    private fun findProject(filesDir: File, projectId: String): GalleryVideoProjectDraft =
        listProjects(filesDir).firstOrNull { it.projectId == projectId } ?: throw IOException("Gallery project not found")

    private fun readWithBackup(target: File): GalleryVideoProjectDraft? {
        val backup = File(target.parentFile, target.name + ".bak")
        val candidates = listOf(target, backup).filter { it.exists() }
        if (candidates.isEmpty()) return null
        var lastError: IOException? = null
        candidates.forEach { candidate ->
            try {
                val bytes = candidate.readBytes()
                val project = decode(bytes)
                if (candidate == backup) {
                    val recovery = File(target.parentFile, target.name + ".recover.tmp")
                    runCatching {
                        FileOutputStream(recovery).use { output -> output.write(bytes); output.fd.sync() }
                        if (target.exists() && !target.delete()) throw IOException("Cannot replace corrupt Gallery project")
                        if (!recovery.renameTo(target)) throw IOException("Cannot restore Gallery project backup")
                    }.onFailure { recovery.delete() }
                }
                return project
            } catch (error: IOException) { lastError = error }
        }
        if (lastError != null) throw lastError
        return null
    }

    private fun projectFile(filesDir: File, projectId: String): File =
        File(filesDir, "gallery-video-${digest(projectId)}.lgp")

    private fun legacyProjectFile(filesDir: File, sourceUri: String): File =
        File(filesDir, "gallery-video-${digest(sourceUri)}.lgp")

    private fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private fun requiredString(obj: JSONObject, key: String): String =
        (obj.opt(key) as? String)?.takeIf { it.isNotBlank() && it.length <= MAX_URI_LENGTH }
            ?: throw IOException("Invalid Gallery project $key")

    private fun requiredLong(obj: JSONObject, key: String): Long {
        val value = obj.opt(key) as? Number ?: throw IOException("Invalid Gallery project $key")
        val number = value.toDouble()
        if (!number.isFinite() || number % 1.0 != 0.0 || number < 0.0 || number > Long.MAX_VALUE.toDouble()) {
            throw IOException("Invalid Gallery project $key")
        }
        return number.toLong()
    }

    private fun validate(project: GalleryVideoProjectDraft) {
        if (project.projectId.isBlank() || project.projectId.length > 80 || project.projectId.any { !(it.isLetterOrDigit() || it == '-' || it == '_') }) {
            throw IOException("Invalid Gallery project ID")
        }
        if (project.projectName.isBlank() || project.projectName.length > MAX_PROJECT_NAME_LENGTH) throw IOException("Invalid Gallery project name")
        if (project.sourceUri.isBlank() || project.sourceUri.length > MAX_URI_LENGTH) throw IOException("Invalid project source URI")
        if (project.sourceDurationMs <= 0L || project.sourceEndMs > project.sourceDurationMs ||
            project.sourceStartMs < 0L || project.sourceEndMs - project.sourceStartMs < 1L) {
            throw IOException("Invalid primary clip range")
        }
        if (project.updatedAtEpochMs < 0L || project.clips.size > MAX_CLIPS) throw IOException("Invalid Gallery project metadata")
        project.clips.forEach { clip ->
            if (clip.uri.isBlank() || clip.uri.length > MAX_URI_LENGTH || clip.durationMs <= 0L ||
                clip.startMs < 0L || clip.endMs > clip.durationMs || clip.endMs - clip.startMs < 1L) {
                throw IOException("Invalid Gallery clip range")
            }
        }
        project.audioTrack?.let { audio ->
            if (audio.uri.isBlank() || audio.uri.length > MAX_URI_LENGTH || audio.durationMs <= 0L ||
                audio.startMs < 0L || audio.endMs > audio.durationMs || audio.endMs <= audio.startMs ||
                audio.timelineStartMs < 0L || !audio.volume.isFinite() || audio.volume !in 0f..2f) {
                throw IOException("Invalid Gallery audio track")
            }
        }
    }
}
