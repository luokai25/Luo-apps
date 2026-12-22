package com.luo.apps

internal data class LuoScannerInsights(
    val dates: List<String>,
    val names: List<String>,
    val numbers: List<String>,
    val keyTerms: List<String>,
    val addresses: List<String>,
    val amounts: List<String>,
    val tableRows: List<String>,
    val documentType: String,
    val typeConfidence: Int
) {
    companion object {
        fun analyze(text: String): LuoScannerInsights {
            val dates = Regex("(?<!\\d)(?:\\d{1,2}[/-]\\d{1,2}[/-]\\d{2,4}|\\d{4}-\\d{2}-\\d{2})(?!\\d)")
                .findAll(text).map { it.value }.distinct().take(30).toList()
            val numbers = Regex("(?<![\\p{L}\\d])\\d[\\d,]*(?:\\.\\d+)?(?!\\d)")
                .findAll(text).map { it.value }.distinct().filterNot { it in dates }.take(40).toList()
            val latinNames = Regex("\\b[\\p{Lu}][\\p{L}'’-]+(?:\\s+[\\p{Lu}][\\p{L}'’-]+){1,2}\\b")
                .findAll(text).map { it.value }
            val arabicNames = Regex("(?<![\\u0600-\\u06FF])[\\u0600-\\u06FF]{2,}(?:\\s+[\\u0600-\\u06FF]{2,}){1,2}(?![\\u0600-\\u06FF])")
                .findAll(text).map { it.value.trim() }
            val names = (latinNames + arabicNames).distinct().take(30).toList()
            val addresses = Regex("(?im)^.{0,45}(?:\\b(?:street|st\\.?|road|rd\\.?|avenue|ave\\.?|boulevard|blvd\\.?|lane|ln\\.?)\\b|شارع|طريق).{0,90}$")
                .findAll(text).map { it.value.trim() }.distinct().take(20).toList()
            val amounts = Regex("(?i)(?:[$€£₹]|\\b(?:USD|EUR|GBP|EGP|SAR|AED)\\b)\\s?\\d[\\d,]*(?:\\.\\d{1,2})?|\\d[\\d,]*(?:\\.\\d{1,2})?\\s?(?:USD|EUR|GBP|EGP|SAR|AED|جنيه|ريال)")
                .findAll(text).map { it.value.trim() }.distinct().take(30).toList()
            val markdownRows = text.lines().filter { it.trim().startsWith("|") && it.count { c -> c == '|' } >= 2 && !it.contains("---") }
            val alignedRows = text.lines().filter { it.count { c -> c == '\t' } >= 2 || Regex("\\S{2,}\\s{3,}\\S{2,}\\s{3,}\\S{2,}").containsMatchIn(it) }
            val tableRows = (markdownRows + alignedRows).distinct().take(60)
            val lower = text.lowercase()
            val types = listOf(
                "Invoice" to listOf("invoice", "amount due", "subtotal", "فاتورة"),
                "Receipt" to listOf("receipt", "paid", "change due", "إيصال"),
                "Certificate" to listOf("certificate", "certify", "awarded to", "شهادة"),
                "Form" to listOf("application form", "form", "please complete", "نموذج"),
                "Contract" to listOf("agreement", "contract", "hereby", "terms and conditions"),
                "Academic / report" to listOf("chapter", "abstract", "references", "conclusion")
            ).map { (name, tokens) -> name to tokens.count { lower.contains(it) } }
            val best = types.maxByOrNull { it.second } ?: ("General document" to 0)
            val confidence = if (best.second == 0) 0 else (35 + best.second * 15).coerceAtMost(95)
            val stop = setOf("this", "that", "with", "from", "have", "were", "your", "their", "there", "which", "when", "what", "where", "then", "than", "page", "document", "also", "into", "about", "some", "more", "very", "will", "would", "could", "should", "been", "being", "such", "each", "only", "other", "these", "those", "the", "and", "for", "are", "was", "not", "but", "you", "all", "can", "has", "had", "its", "our", "they", "them", "his", "her", "she", "him", "one", "two")
            val terms = Regex("[\\p{L}]{4,}").findAll(text.lowercase())
                .map { it.value }.filterNot { it in stop }
                .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }
                .take(12).map { it.key }
            return LuoScannerInsights(dates, names, numbers, terms, addresses, amounts, tableRows, best.first, confidence)
        }
    }
}
