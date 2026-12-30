package com.kunmade.maxsecretary

import org.json.JSONObject
import org.json.JSONTokener
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * Reads the public GitHub Pages dashboard data over HTTPS only.
 * 1) https://kunmade88.github.io/max-secretary-dashboard/data.json
 * 2) fallback: the inline `const DATA = {...};` JSON inside index.html
 * No tokens, no API keys.
 */
object DashboardRepository {
    private const val BASE = "https://kunmade88.github.io/max-secretary-dashboard/"
    const val WEB_URL = BASE
    private const val DATA_URL = BASE + "data.json"
    private const val INDEX_URL = BASE + "index.html"

    fun fetch(): JSONObject? {
        val stamp = System.currentTimeMillis().toString()
        val dataText = getText("$DATA_URL?t=$stamp")
        parseData(dataText)?.let { return it }
        val html = getText("$INDEX_URL?t=$stamp") ?: return null
        return extractInlineData(html)
    }

    private fun parseData(text: String?): JSONObject? {
        if (text.isNullOrBlank()) return null
        return try {
            val obj = JSONTokener(text).nextValue() as? JSONObject ?: return null
            if (obj.has("calendar") || obj.has("weather") || obj.has("settlement")) obj else null
        } catch (e: Exception) {
            null
        }
    }

    fun extractInlineData(html: String): JSONObject? {
        val marker = "const DATA = "
        val markerIndex = html.indexOf(marker)
        if (markerIndex < 0) return null
        val start = html.indexOf('{', markerIndex)
        if (start < 0) return null
        return try {
            val obj = JSONTokener(html.substring(start)).nextValue() as? JSONObject
            if (obj != null && (obj.has("calendar") || obj.has("weather"))) obj else null
        } catch (e: Exception) {
            null
        }
    }

    private fun getText(url: String): String? {
        var connection: HttpURLConnection? = null
        try {
            val conn = URL(url).openConnection() as HttpURLConnection
            connection = conn
            conn.requestMethod = "GET"
            conn.connectTimeout = 10000
            conn.readTimeout = 15000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("Accept", "application/json, text/html;q=0.9, */*;q=0.5")
            conn.setRequestProperty("Cache-Control", "no-cache")
            conn.setRequestProperty("User-Agent", "MaxSecretaryWidget/1.0")
            if (conn.responseCode != 200) return null
            val sb = StringBuilder()
            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                var line = reader.readLine()
                while (line != null) {
                    sb.append(line).append('\n')
                    line = reader.readLine()
                }
            }
            return sb.toString()
        } catch (e: Exception) {
            return null
        } finally {
            try {
                connection?.disconnect()
            } catch (e: Exception) {
                // ignore
            }
        }
    }
}
