package com.luo.apps

import java.util.Locale

/** Deterministic, on-device navigation intent. No model, network request, or telemetry is involved. */
internal data class LuoAiRoute(val target: String, val title: String)

internal object LuoAiCommandRouter {
    private data class Command(val target: String, val title: String, val aliases: List<String>)
    private val commands = listOf(
        Command("Gallery", "Open Gallery", listOf("gallery", "photos", "pictures", "videos", "معرض", "صور", "فيديو")),
        Command("Camera", "Open Camera", listOf("camera", "take photo", "take a picture", "record video", "كاميرا", "التقط صورة")),
        Command("Files", "Open Files", listOf("files", "file manager", "documents", "downloads", "ملفات", "مستندات")),
        Command("Music", "Open Music", listOf("music", "songs", "audio player", "موسيقى", "اغاني", "أغاني")),
        Command("Notes", "Open Notes", listOf("notes", "write a note", "quick note", "ملاحظات", "اكتب ملاحظة")),
        Command("Planner", "Open Calendar", listOf("planner", "calendar", "schedule", "tasks", "تقويم", "جدول", "مهام")),
        Command("Recorder", "Open Recorder", listOf("recorder", "voice recorder", "record audio", "مسجل", "تسجيل صوت")),
        Command("Network", "Open Network Monitor", listOf("network", "monitor", "device health", "wifi", "wi-fi", "cpu", "battery", "storage", "شبكة", "بطارية", "واي فاي")),
        Command("Vault", "Open Vault", listOf("vault", "private files", "password vault", "خزنة", "ملفات خاصة")),
        Command("Browser", "Open Browser", listOf("browser", "internet", "web", "متصفح", "انترنت", "إنترنت")),
        Command("Mail", "Open Mail", listOf("mail", "email", "inbox", "البريد", "ايميل", "إيميل")),
        Command("Paint", "Open Paint Studio", listOf("paint", "draw", "drawing", "painting", "art studio", "رسم", "ارسم", "لوحة")),
        Command("Settings", "Open Settings", listOf("settings", "permissions", "updates", "app lock", "إعدادات", "الاعدادات", "الإعدادات", "الصلاحيات"))
    )

    fun matchingRoutes(input: String): List<LuoAiRoute> {
        val query = normalize(input)
        if (query.isBlank()) return emptyList()
        return commands.filter { command -> command.aliases.any { alias ->
            val normalizedAlias = normalize(alias)
            query == normalizedAlias || query.contains(" $normalizedAlias ") || query.startsWith("$normalizedAlias ") || query.endsWith(" $normalizedAlias")
        } }.map { LuoAiRoute(it.target, it.title) }.distinctBy { it.target }
    }

    /** Returns a route only when the request maps to exactly one app. */
    fun route(input: String): LuoAiRoute? = matchingRoutes(input).singleOrNull()

    private fun normalize(value: String): String {
        val cleaned = value.lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()
            .replace(Regex("\\s+"), " ")
        return cleaned.split(' ').joinToString(" ") { token ->
            if (token.startsWith("ال") && token.length > 4) token.drop(2) else token
        }
    }

}
