package com.luo.apps

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

internal data class GallerySavedClip(
    val uri: String,
    val durationMs: Long,
    val startMs: Long,
    val endMs: Long
)

internal data class GalleryVideoProjectDraft(
    val sourceUri: String,
    val sourceDurationMs: Long,
    val sourceStartMs: Long,
    val sourceEndMs: Long,
    val clips: List<GallerySavedClip>,
    val updatedAtEpochMs: Long = System.currentTimeMillis()
)

/** Versioned project snapshots. Video bytes stay in MediaStore; only URI references and edit decisions are saved. */
internal object GalleryVideoProjectStore {
    const val MAX_PROJECT_BYTES = 256 * 1024
    private const val FORMAT = "LuoGalleryVideoProject"
    private const val VERSION = 1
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
            .put("sourceUri", project.sourceUri)
            .put("sourceDurationMs", project.sourceDurationMs)
            .put("sourceStartMs", project.sourceStartMs)
            .put("sourceEndMs", project.sourceEndMs)
            .put("updatedAtEpochMs", project.updatedAtEpochMs)
            .put("clips", clips)
        val bytes = root.toString().toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_PROJECT_BYTES) throw IOException("Gallery project is too large")
        return bytes
    }

    fun decode(bytes: ByteArray): GalleryVideoProjectDraft {
        if (bytes.isEmpty() || bytes.size > MAX_PROJECT_BYTES) throw IOException("Invalid Gallery project size")
        try {
            val root = JSONObject(String(bytes, Charsets.UTF_8))
            if (requiredString(root, "format") != FORMAT) throw IOException("Unsupported Gallery project format")
            if (requiredLong(root, "version") != VERSION.toLong()) throw IOException("Unsupported Gallery project version")
            val array = root.optJSONArray("clips") ?: throw IOException("Project clips are missing")
            if (array.length() > MAX_CLIPS) throw IOException("Too many Gallery project clips")
            val clips = (0 until array.length()).map { index ->
                val item = array.optJSONObject(index) ?: throw IOException("Invalid Gallery clip")
                GallerySavedClip(
                    requiredString(item, "uri"), requiredLong(item, "durationMs"),
                    requiredLong(item, "startMs"), requiredLong(item, "endMs")
                )
            }
            return GalleryVideoProjectDraft(
                requiredString(root, "sourceUri"), requiredLong(root, "sourceDurationMs"),
                requiredLong(root, "sourceStartMs"), requiredLong(root, "sourceEndMs"),
                clips, requiredLong(root, "updatedAtEpochMs")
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
        val target = projectFile(filesDir, project.sourceUri)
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
            // Keep the previous valid snapshot until the next successful save.
        } finally {
            temporary.delete()
        }
    }

    @Synchronized
    fun load(filesDir: File, sourceUri: String): GalleryVideoProjectDraft? {
        val target = projectFile(filesDir, sourceUri)
        val backup = File(filesDir, target.name + ".bak")
        val candidates = listOf(target, backup).filter { it.exists() }
        if (candidates.isEmpty()) return null
        var lastError: IOException? = null
        candidates.forEach { candidate ->
            try {
                val bytes = candidate.readBytes()
                val project = decode(bytes)
                if (project.sourceUri != sourceUri) throw IOException("Gallery project source mismatch")
                if (candidate == backup) {
                    val recovery = File(filesDir, target.name + ".recover.tmp")
                    runCatching {
                        FileOutputStream(recovery).use { output ->
                            output.write(bytes)
                            output.fd.sync()
                        }
                        if (target.exists() && !target.delete()) throw IOException("Cannot replace corrupt Gallery project")
                        if (!recovery.renameTo(target)) throw IOException("Cannot restore Gallery project backup")
                    }.onFailure { recovery.delete() }
                }
                return project
            } catch (error: IOException) {
                lastError = error
            }
        }
        throw lastError ?: IOException("Gallery project could not be recovered")
    }

    private fun projectFile(filesDir: File, sourceUri: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(sourceUri.toByteArray(Charsets.UTF_8))
        val key = digest.joinToString("") { "%02x".format(it) }
        return File(filesDir, "gallery-video-$key.lgp")
    }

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
    }
}
