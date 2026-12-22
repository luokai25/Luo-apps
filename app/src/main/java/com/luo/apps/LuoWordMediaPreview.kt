package com.luo.apps

import java.io.File
import java.util.zip.ZipFile

internal object LuoWordMediaPreview {
    val imageExtensions = setOf("png", "jpg", "jpeg", "webp", "bmp", "gif", "tif", "tiff", "heic", "avif", "svg")
    val audioExtensions = setOf("mp3", "m4a", "aac", "ogg", "oga", "wav", "flac", "opus")
    val videoExtensions = setOf("mp4", "m4v", "mov", "3gp", "webm", "mkv", "avi")
    val archiveExtensions = setOf("zip", "jar", "apk", "rar", "7z", "tar", "gz", "tgz")

    fun isMedia(extension: String): Boolean =
        extension in imageExtensions || extension in audioExtensions || extension in videoExtensions

    fun isArchive(extension: String): Boolean = extension in archiveExtensions

    fun mediaHtml(extension: String, displayName: String): String {
        val name = escapeHtml(displayName)
        val source = "../source.$extension"
        val body = when {
            extension in imageExtensions -> """
                <div class="media image"><img src="$source" alt="$name"></div>
            """.trimIndent()
            extension in audioExtensions -> """
                <div class="media audio">
                  <div class="symbol">♫</div>
                  <h2>$name</h2>
                  <audio controls preload="metadata"><source src="$source" type="\${mimeType(extension)}"></audio>
                  <p>Playback stays on this device.</p>
                </div>
            """.trimIndent()
            else -> """
                <div class="media video">
                  <video controls playsinline preload="metadata"><source src="$source" type="\${mimeType(extension)}"></video>
                  <h2>$name</h2>
                </div>
            """.trimIndent()
        }
        return pageHtml(name, body)
    }

    fun archiveHtml(file: File, displayName: String): String {
        val name = escapeHtml(displayName)
        val extension = displayName.substringAfterLast('.', "").lowercase()
        if (extension !in setOf("zip", "jar", "apk")) {
            return pageHtml(
                name,
                """<section class="archive"><div class="symbol">▤</div><h2>$name</h2><p>This archive type is recognized, but its contents are not extractable in this preview build.</p><p>File size: \${formatSize(file.length())}</p></section>"""
            )
        }

        val rows = runCatching {
            ZipFile(file).use { zip ->
                val entries = zip.entries().asSequence().take(MAX_ARCHIVE_ENTRIES + 1).toList()
                val shown = entries.take(MAX_ARCHIVE_ENTRIES)
                val htmlRows = shown.joinToString("") { entry ->
                    val kind = if (entry.isDirectory) "Folder" else "File"
                    val size = if (entry.isDirectory) "—" else formatSize(entry.size.coerceAtLeast(0L))
                    """<li><span class="kind">$kind</span><span class="entry">\${escapeHtml(entry.name.take(MAX_ENTRY_NAME))}</span><span class="size">$size</span></li>"""
                }
                val note = if (entries.size > MAX_ARCHIVE_ENTRIES) {
                    "<p class='note'>Showing the first $MAX_ARCHIVE_ENTRIES entries.</p>"
                } else {
                    "<p class='note'>\${entries.size} entries · Preview only; nothing has been extracted.</p>"
                }
                htmlRows + note
            }
        }.getOrElse { error ->
            return pageHtml(
                name,
                """<section class="archive"><div class="symbol">!</div><h2>$name</h2><p>The archive could not be listed: \${escapeHtml(error.message ?: "Invalid archive")}.</p></section>"""
            )
        }

        return pageHtml(
            name,
            """<section class="archive"><div class="archiveHead"><div><div class="eyebrow">LOCAL ARCHIVE</div><h2>$name</h2></div><span>\${formatSize(file.length())}</span></div><ul class="entries">$rows</ul></section>"""
        )
    }

    private fun pageHtml(title: String, body: String): String = """
        <!doctype html>
        <html>
        <head>
          <meta charset="utf-8">
          <meta name="viewport" content="width=device-width,initial-scale=1">
          <meta http-equiv="Content-Security-Policy" content="default-src 'none'; img-src 'self' data: blob:; media-src 'self' blob:; style-src 'unsafe-inline';">
          <style>
            *{box-sizing:border-box}
            html,body{margin:0;min-height:100%;background:#080b10;color:#e4ebf4;font:14px system-ui,sans-serif}
            body{padding:18px;display:flex;align-items:center;justify-content:center}
            .media,.archive{width:100%;max-width:980px;background:linear-gradient(145deg,#141d29,#0c1119);border:1px solid #2a394d;border-radius:18px;padding:18px;box-shadow:0 16px 50px #0008}
            .image{height:calc(100vh - 36px);display:flex;align-items:center;justify-content:center;padding:8px}
            img{max-width:100%;max-height:100%;object-fit:contain}
            .audio{text-align:center;max-width:640px;margin:auto;padding:32px}
            .audio audio{width:100%;margin:18px 0}
            .video video{display:block;width:100%;max-height:calc(100vh - 170px);background:#000;border-radius:12px}
            h2{font-size:17px;overflow-wrap:anywhere}
            p{color:#9eacbd}
            .symbol{font-size:54px;color:#78baff;text-align:center}
            .archiveHead{display:flex;align-items:center;justify-content:space-between;gap:12px;border-bottom:1px solid #2a394d;padding-bottom:12px}
            .archiveHead h2{margin:5px 0 0}
            .eyebrow,.kind,.size,.note{color:#91a0b3;font-size:11px}
            .entries{list-style:none;margin:12px 0 0;padding:0;max-height:65vh;overflow:auto}
            .entries li{display:grid;grid-template-columns:55px minmax(0,1fr) 70px;gap:10px;padding:9px 2px;border-bottom:1px solid #202c3b;align-items:center}
            .entry{overflow-wrap:anywhere;color:#dce5ef}
            .size{text-align:right}
            .note{margin-top:14px}
          </style>
        </head>
        <body>$body</body>
        </html>
    """.trimIndent()

    private fun mimeType(extension: String): String = when (extension) {
        "jpg", "jpeg" -> "image/jpeg"
        "svg" -> "image/svg+xml"
        "mp3" -> "audio/mpeg"
        "m4a" -> "audio/mp4"
        "aac" -> "audio/aac"
        "ogg", "oga" -> "audio/ogg"
        "wav" -> "audio/wav"
        "flac" -> "audio/flac"
        "opus" -> "audio/opus"
        "mp4", "m4v" -> "video/mp4"
        "mov" -> "video/quicktime"
        "3gp" -> "video/3gpp"
        "webm" -> "video/webm"
        "mkv" -> "video/x-matroska"
        "avi" -> "video/x-msvideo"
        else -> "application/octet-stream"
    }

    private fun escapeHtml(value: String): String =
        value.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&#39;")

    private fun formatSize(bytes: Long): String = when {
        bytes >= 1024L * 1024L -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> String.format("%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    private const val MAX_ARCHIVE_ENTRIES = 2000
    private const val MAX_ENTRY_NAME = 300
}
