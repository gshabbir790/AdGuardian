package com.adguardian

import android.content.Context

object Blocklist {
    private val starter = setOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com",
        "adservice.google.com", "ads.yahoo.com", "adnxs.com", "advertising.com",
        "app-measurement.com", "adjust.com", "unityads.unity3d.com"
    )
    @Volatile private var downloaded: Set<String> = emptySet()

    fun normalize(value: String): String? {
        val v = value.trim().lowercase().removePrefix("https://").removePrefix("http://").substringBefore("/")
            .substringBefore(":").trim('.')
        if (v.isBlank() || v.length > 253 || !v.contains(".") ||
            !v.matches(Regex("[a-z0-9.-]+")) || v.split(".").any { it.isBlank() || it.length > 63 }) return null
        return v
    }

    fun isBlocked(context: Context, host: String): Boolean {
        val h = normalize(host) ?: return false
        if (Prefs.allow(context).any { h == it || h.endsWith(".$it") }) return false
        if (Prefs.block(context).any { h == it || h.endsWith(".$it") }) return true
        // Look up each parent domain; merging and scanning the big list per query is very slow.
        return generateSequence(h) { it.substringAfter('.', "").ifEmpty { null } }
            .any { it in starter || it in downloaded }
    }

    fun setDownloaded(domains: Set<String>) { downloaded = domains }
    fun downloaded() = downloaded
}
