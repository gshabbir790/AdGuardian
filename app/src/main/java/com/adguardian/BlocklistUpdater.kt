package com.adguardian

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL

object BlocklistUpdater {
    private const val LIST_URL = "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts"
    private const val DAY = 24L * 60 * 60 * 1000

    fun updateIfDue(context: Context, force: Boolean = false): Boolean {
        if (!force && System.currentTimeMillis() - Prefs.lastUpdate(context) < DAY) return false
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(LIST_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 12000; readTimeout = 20000
                setRequestProperty("User-Agent", "AdGuardian/1.1")
            }
            val parsed = connection.inputStream.bufferedReader().useLines { lines ->
                lines.mapNotNull { line ->
                    val clean = line.substringBefore("#").trim()
                    val parts = clean.split(Regex("\\s+"))
                    if (parts.size >= 2 && (parts[0] == "0.0.0.0" || parts[0] == "127.0.0.1" || parts[0] == "::")) {
                        Blocklist.normalize(parts[1])
                    } else null
                }.toSet()
            }
            if (parsed.isEmpty()) return false
            Blocklist.setDownloaded(parsed)
            Prefs.setLastUpdate(context, System.currentTimeMillis())
            true
        } catch (_: Exception) { false } finally { connection?.disconnect() }
    }
}
