package com.luo.apps

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

internal data class LuoSearchResult(
    val id: String,
    val url: String,
    val title: String,
    val snippet: String,
    val score: Double
)

/** Talks only to the configured Luo-owned HTTPS search API. No provider fallback exists. */
internal object LuoSearchClient {
    private const val MAX_RESPONSE_BYTES = 256 * 1024

    fun search(baseUrl: String, query: String, limit: Int = 10): List<LuoSearchResult> {
        require(query.isNotBlank() && query.length <= 512) { "Search query is invalid." }
        require(limit in 1..20) { "Search result limit is invalid." }
        val endpoint = searchEndpoint(baseUrl)
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 5_000
            readTimeout = 8_000
            instanceFollowRedirects = false
            doOutput = true
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Cache-Control", "no-store")
        }
        return try {
            val payload = JSONObject()
                .put("query", query)
                .put("limit", limit)
                .toString()
                .toByteArray(Charsets.UTF_8)
            connection.setFixedLengthStreamingMode(payload.size)
            connection.outputStream.use { it.write(payload) }

            val status = connection.responseCode
            if (status !in 200..299) {
                throw IllegalStateException(
                    if (status in 300..399) "Luo Search refused an unexpected redirect."
                    else "Luo Search is temporarily unavailable (HTTP $status)."
                )
            }
            if (connection.contentType?.substringBefore(';')?.trim() != "application/json") {
                throw IllegalStateException("Luo Search returned an unexpected response type.")
            }
            val declaredLength = connection.getHeaderFieldLong("Content-Length", -1L)
            if (declaredLength > MAX_RESPONSE_BYTES) {
                throw IllegalStateException("Luo Search returned an oversized response.")
            }
            val bytes = connection.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8 * 1024)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > MAX_RESPONSE_BYTES) {
                        throw IllegalStateException("Luo Search returned an oversized response.")
                    }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            val root = JSONObject(bytes.toString(Charsets.UTF_8))
            val array = root.optJSONArray("results")
                ?: throw IllegalStateException("Luo Search returned an invalid response.")
            buildList {
                for (index in 0 until minOf(array.length(), limit)) {
                    val item = array.optJSONObject(index) ?: continue
                    val resultUrl = item.optString("url")
                    if (!isSafeResultUrl(resultUrl)) continue
                    val title = item.optString("title").trim().take(240)
                    if (title.isEmpty()) continue
                    add(
                        LuoSearchResult(
                            id = item.optString("id").take(128),
                            url = resultUrl,
                            title = title,
                            snippet = item.optString("snippet").trim().take(600),
                            score = item.optDouble("score", 0.0).takeIf { it.isFinite() } ?: 0.0
                        )
                    )
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun searchEndpoint(baseUrl: String): String {
        require(baseUrl.isNotBlank()) { "Luo Search is not connected yet. Its first-party service must be deployed before results can appear." }
        val uri = try { URI(baseUrl.trim().trimEnd('/')) } catch (_: Exception) {
            throw IllegalArgumentException("Luo Search service address is invalid.")
        }
        val host = uri.host
        require(
            uri.scheme.equals("https", true) &&
                isPublicDnsHostname(host) &&
                uri.rawUserInfo == null &&
                uri.rawQuery == null &&
                uri.rawFragment == null &&
                uri.port in -1..65535
        ) { "Luo Search must use a valid public HTTPS service address." }
        return uri.toASCIIString() + "/v1/search"
    }

    internal fun isSafeResultUrl(value: String): Boolean = if (value.length > 8_192) {
        false
    } else try {
        val uri = URI(value)
        uri.scheme.equals("https", true) &&
            isPublicDnsHostname(uri.host) &&
            uri.rawUserInfo == null &&
            uri.port in -1..65535 &&
            uri.port != 0
    } catch (_: Exception) {
        false
    }

    private fun isPublicDnsHostname(host: String?): Boolean {
        if (host.isNullOrBlank() || host.length > 253 || !host.any(Char::isLetter)) return false
        val labels = host.removeSuffix(".").split('.')
        if (labels.size < 2 || labels.last().length < 2) return false
        return labels.all { label ->
            label.length in 1..63 &&
                label.first().isLetterOrDigit() &&
                label.last().isLetterOrDigit() &&
                label.all { it.isLetterOrDigit() || it == '-' }
        }
    }
}
