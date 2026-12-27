package com.adguardian

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object BackupManager {
    fun export(context: Context): String = JSONObject().apply {
        put("format", "AdGuardianBackup")
        put("version", 1)
        put("mode", Prefs.mode(context))
        put("selectedPackages", JSONArray(Prefs.selected(context).sorted()))
        put("allowDomains", JSONArray(Prefs.allow(context).sorted()))
        put("blockDomains", JSONArray(Prefs.block(context).sorted()))
        put("createdAt", System.currentTimeMillis())
    }.toString(2)

    fun import(context: Context, json: String) {
        val obj = JSONObject(json)
        require(obj.optString("format") == "AdGuardianBackup") { "Invalid backup file" }
        require(obj.optInt("version") == 1) { "Unsupported backup version" }
        fun strings(key: String): Set<String> {
            val a = obj.optJSONArray(key) ?: JSONArray()
            return (0 until a.length()).mapNotNull { Blocklist.normalize(a.optString(it)) }.toSet()
        }
        Prefs.setMode(context, if (obj.optString("mode") == "individual") "individual" else "global")
        val packages = obj.optJSONArray("selectedPackages") ?: JSONArray()
        Prefs.setSelected(context, (0 until packages.length()).map { packages.getString(it) }.toSet())
        Prefs.setAllow(context, strings("allowDomains"))
        Prefs.setBlock(context, strings("blockDomains"))
    }
}
