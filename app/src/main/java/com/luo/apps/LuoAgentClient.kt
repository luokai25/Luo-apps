package com.luo.apps

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

internal data class LuoAgentConfig(val baseUrl: String, val hostToken: String, val apiKey: String)
internal data class LuoAgentProjectFile(val path: String, val contentBase64: String)
internal data class LuoAgentSession(val id: String)
internal data class LuoAgentChange(val path: String, val status: String, val size: Long, val baseHash: String?, val currentHash: String?)

internal object LuoAgentClient {
    private fun connection(config: LuoAgentConfig, path: String, method: String, streaming: Boolean = false): HttpURLConnection {
        val connection = URL(config.baseUrl.trimEnd('/') + path).openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        connection.connectTimeout = 15_000
        connection.readTimeout = if (streaming) 0 else 120_000
        connection.setRequestProperty("Authorization", "Bearer " + config.hostToken)
        connection.setRequestProperty("Accept", if (streaming) "text/event-stream" else "application/json")
        return connection
    }

    private fun requestJson(
        config: LuoAgentConfig,
        path: String,
        method: String,
        body: JSONObject? = null
    ): JSONObject {
        val connection = connection(config, path, method)
        try {
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.setChunkedStreamingMode(64 * 1024)
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                val reason = runCatching { JSONObject(text).optString("error") }.getOrDefault("")
                throw IOException("Agent Host HTTP $status" + if (reason.isBlank()) "" else ": $reason")
            }
            return if (text.isBlank()) JSONObject() else JSONObject(text)
        } finally {
            connection.disconnect()
        }
    }

    suspend fun testConnection(config: LuoAgentConfig): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val connection = URL(config.baseUrl.trimEnd('/') + "/health").openConnection() as HttpURLConnection
            connection.requestMethod = "GET"
            connection.connectTimeout = 7_000
            connection.readTimeout = 7_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", "application/json")
            try {
                val status = connection.responseCode
                check(status in 200..299) { "Agent Host returned HTTP $status." }
            } finally {
                connection.disconnect()
            }
        }
    }

    suspend fun createSession(
        config: LuoAgentConfig,
        files: List<LuoAgentProjectFile>,
        prompt: String
    ): Result<LuoAgentSession> = withContext(Dispatchers.IO) {
        runCatching {
            val fileArray = JSONArray()
            files.forEach { file ->
                fileArray.put(JSONObject().put("path", file.path).put("contentBase64", file.contentBase64))
            }
            val body = JSONObject()
                .put("apiKey", config.apiKey)
                .put("files", fileArray)
                .put("prompt", prompt)
            val response = requestJson(config, "/v1/sessions", "POST", body)
            LuoAgentSession(response.getString("id"))
        }
    }

    suspend fun sendMessage(config: LuoAgentConfig, sessionId: String, prompt: String, mode: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                requestJson(
                    config,
                    "/v1/sessions/" + sessionId + "/messages",
                    "POST",
                    JSONObject().put("prompt", prompt).put("mode", mode)
                )
                Unit
            }
        }

    suspend fun resolvePermission(
        config: LuoAgentConfig,
        sessionId: String,
        requestId: String,
        allow: Boolean
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            requestJson(
                config,
                "/v1/sessions/" + sessionId + "/permissions/" + requestId,
                "POST",
                JSONObject().put("allow", allow)
            )
            Unit
        }
    }

    suspend fun cancel(config: LuoAgentConfig, sessionId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching { requestJson(config, "/v1/sessions/" + sessionId + "/cancel", "POST", JSONObject()); Unit }
    }

    suspend fun closeSession(config: LuoAgentConfig, sessionId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching { requestJson(config, "/v1/sessions/" + sessionId, "DELETE"); Unit }
    }

    suspend fun getChanges(config: LuoAgentConfig, sessionId: String): Result<List<LuoAgentChange>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val response = requestJson(config, "/v1/sessions/" + sessionId + "/changes", "GET")
                val items = response.optJSONArray("changes") ?: JSONArray()
                buildList {
                    for (index in 0 until items.length()) {
                        val item = items.optJSONObject(index) ?: continue
                        add(
                            LuoAgentChange(
                                path = item.optString("path"),
                                status = item.optString("status"),
                                size = item.optLong("size"),
                                baseHash = item.optString("baseHash").takeIf { it.isNotBlank() },
                                currentHash = item.optString("currentHash").takeIf { it.isNotBlank() }
                            )
                        )
                    }
                }
            }
        }

    suspend fun readFile(config: LuoAgentConfig, sessionId: String, path: String): Result<ByteArray> =
        withContext(Dispatchers.IO) {
            runCatching {
                val encoded = URLEncoder.encode(path, Charsets.UTF_8.name())
                val base64 = requestJson(config, "/v1/sessions/" + sessionId + "/file?path=" + encoded, "GET")
                    .getString("contentBase64")
                android.util.Base64.decode(base64, android.util.Base64.DEFAULT)
            }
        }

    suspend fun streamEvents(
        config: LuoAgentConfig,
        sessionId: String,
        after: Long = 0,
        onEvent: (String, JSONObject) -> Unit
    ) = withContext(Dispatchers.IO) {
        val connection = connection(config, "/v1/sessions/" + sessionId + "/events?after=" + after, "GET", streaming = true)
        val job = currentCoroutineContext()[kotlinx.coroutines.Job]
        val cancellation = job?.invokeOnCompletion { connection.disconnect() }
        try {
            val status = connection.responseCode
            if (status !in 200..299) throw IOException("Agent event stream returned HTTP $status.")
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                var eventName = "message"
                val data = StringBuilder()
                while (true) {
                    val line = reader.readLine() ?: break
                    when {
                        line.startsWith("event:") -> eventName = line.substringAfter("event:").trim()
                        line.startsWith("data:") -> {
                            if (data.isNotEmpty()) data.append('\n')
                            data.append(line.substringAfter("data:").trim())
                        }
                        line.isEmpty() -> {
                            if (data.isNotEmpty()) {
                                runCatching { onEvent(eventName, JSONObject(data.toString())) }
                                data.setLength(0)
                            }
                            eventName = "message"
                        }
                    }
                }
            }
        } finally {
            cancellation?.dispose()
            connection.disconnect()
        }
    }
}
