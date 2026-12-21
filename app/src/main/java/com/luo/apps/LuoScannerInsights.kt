package com.luo.apps

internal data class LuoScannerInsights(
    val dates: List<String>,
    val names: List<String>,
    val numbers: List<String>,
    val keyTerms: List<String>
) {
    companion object {
        fun analyze(text: String): LuoScannerInsights {
            val dates = Regex("(?<!\\d)(?:\\d{1,2}[/-]\\d{1,2}[/-]\\d{2,4}|\\d{4}-\\d{2}-\\d{2})(?!\\d)")
                .findAll(text).map { it.value }.distinct().take(30).toList()
            val numbers = Regex("(?<![\\p{L}\\d])\\d[\\d,]*(?:\\.\\d+)?(?!\\d)")
                .findAll(text).map { it.value }.distinct().filterNot { it in dates }.take(40).toList()
            val names = Regex("\\b[\\p{Lu}][\\p{L}'’-]+(?:\\s+[\\p{Lu}][\\p{L}'’-]+){1,2}\\b")
                .findAll(text).map { it.value }.distinct().take(30).toList()
            val stop = setOf("this", "that", "with", "from", "have", "were", "your", "their", "there", "which", "when", "what", "where", "then", "than", "page", "document", "also", "into", "about", "some", "more", "very", "will", "would", "could", "should", "been", "being", "such", "each", "only", "other", "these", "those", "the", "and", "for", "are", "was", "not", "but", "you", "all", "can", "has", "had", "its", "our", "they", "them", "his", "her", "she", "him", "one", "two")
            val terms = Regex("[\\p{L}]{4,}").findAll(text.lowercase())
                .map { it.value }.filterNot { it in stop }
                .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }
                .take(12).map { it.key }
            return LuoScannerInsights(dates, names, numbers, terms)
        }
    }
}
