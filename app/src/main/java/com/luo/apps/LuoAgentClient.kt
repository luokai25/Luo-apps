package com.luo.apps

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

internal object LuoAgentClient {
    suspend fun testConnection(config: LuoAgentConfig): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val connection = URL(config.baseUrl.trimEnd('/') + "/health").openConnection() as HttpURLConnection
            connection.requestMethod = "GET"
            connection.connectTimeout = 7_000
            connection.readTimeout = 7_000
            connection.setRequestProperty("Accept", "application/json")
            try {
                val status = connection.responseCode
                check(status in 200..299) { "Agent Host returned HTTP $status." }
            } finally {
                connection.disconnect()
            }
        }
    }
}
