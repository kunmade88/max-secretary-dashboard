package com.kunmade.maxsecretary

import org.json.JSONObject
import org.json.JSONTokener
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * Reads the public GitHub Pages dashboard data over HTTPS only.
 * 1) https://kunmade88.github.io/max-secretary-dashboard/data.json (small, primary)
 * 2) fallback / freshness check: the inline `const DATA = {...};` JSON inside index.html
 *    (used when data.json is missing, broken, or older than STALE_HOURS)
 * No tokens, no API keys.
 */
object DashboardRepository {
    private const val BASE = "https://kunmade88.github.io/max-secretary-dashboard/"
    const val WEB_URL = BASE
    private const val DATA_URL = BASE + "data.json"
    private const val INDEX_URL = BASE + "index.html"
    private const val STALE_HOURS = 3L
    private val UPDATED_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    fun fetch(now: ZonedDateTime = ZonedDateTime.now(Summary.KST)): JSONObject? {
        // ?t= cache-buster + no-store headers so a fresh data.json is never masked by an old cache
        val stamp = System.nanoTime().toString()
        val data = parseData(getText("$DATA_URL?t=$stamp&v=${now.toLocalDate()}"))
        if (data != null && !isStale(data, now)) return data

        val html = getText("$INDEX_URL?t=$stamp&v=${now.toLocalDate()}")
        val inline = if (html != null) extractInlineData(html) else null
        if (inline == null) return data
        if (data == null) return inline
        // both exist: keep whichever has the newer updated_at
        return if (updatedAtMillis(inline) >= updatedAtMillis(data)) inline else data
    }

    private fun updatedAtMillis(obj: JSONObject?): Long {
        val s = obj?.optString("updated_at", "")?.trim() ?: return 0L
        if (s.length < 16) return 0L
        return try {
            LocalDateTime.parse(s.substring(0, 16), UPDATED_FMT)
                .atZone(Summary.KST)
                .toInstant()
                .toEpochMilli()
        } catch (e: Exception) {
            0L
        }
    }

    private fun isStale(data: JSONObject, now: ZonedDateTime): Boolean {
        val updated = updatedAtMillis(data)
        if (updated <= 0L) return true
        return now.toInstant().toEpochMilli() - updated > STALE_HOURS * 3600L * 1000L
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
            conn.useCaches = false
            conn.setRequestProperty("Accept", "application/json, text/html;q=0.9, */*;q=0.5")
            conn.setRequestProperty("Cache-Control", "no-cache, no-store, must-revalidate")
            conn.setRequestProperty("Pragma", "no-cache")
            conn.setRequestProperty("Expires", "0")
            conn.setRequestProperty("User-Agent", "MaxSecretaryWidget/1.5")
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
