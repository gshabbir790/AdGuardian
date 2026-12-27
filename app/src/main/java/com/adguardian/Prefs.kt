package com.adguardian

import android.content.Context

object Prefs {
    private const val FILE = "adguardian_settings"
    private const val MODE = "mode"
    private const val SELECTED = "selected_packages"
    private const val ENABLED = "enabled"
    private const val ALLOW = "custom_allow"
    private const val BLOCK = "custom_block"
    private const val BLOCKED = "blocked_count"
    private const val ALLOWED = "allowed_count"
    private const val LAST_UPDATE = "last_blocklist_update"

    private fun p(c: Context) = c.getSharedPreferences(FILE, 0)
    fun mode(c: Context) = p(c).getString(MODE, "global") ?: "global"
    fun setMode(c: Context, value: String) { p(c).edit().putString(MODE, value).apply() }
    fun selected(c: Context) = p(c).getStringSet(SELECTED, emptySet())?.toSet() ?: emptySet()
    fun setSelected(c: Context, value: Set<String>) { p(c).edit().putStringSet(SELECTED, value).apply() }
    fun enabled(c: Context) = p(c).getBoolean(ENABLED, false)
    fun setEnabled(c: Context, value: Boolean) { p(c).edit().putBoolean(ENABLED, value).apply() }
    fun allow(c: Context) = p(c).getStringSet(ALLOW, emptySet())?.toSet() ?: emptySet()
    fun block(c: Context) = p(c).getStringSet(BLOCK, emptySet())?.toSet() ?: emptySet()
    fun setAllow(c: Context, v: Set<String>) { p(c).edit().putStringSet(ALLOW, v).apply() }
    fun setBlock(c: Context, v: Set<String>) { p(c).edit().putStringSet(BLOCK, v).apply() }
    fun blocked(c: Context) = p(c).getLong(BLOCKED, 0)
    fun allowed(c: Context) = p(c).getLong(ALLOWED, 0)
    @Synchronized fun incBlocked(c: Context) { p(c).edit().putLong(BLOCKED, blocked(c)+1).apply() }
    @Synchronized fun incAllowed(c: Context) { p(c).edit().putLong(ALLOWED, allowed(c)+1).apply() }
    fun resetStats(c: Context) { p(c).edit().putLong(BLOCKED,0).putLong(ALLOWED,0).apply() }
    fun lastUpdate(c: Context) = p(c).getLong(LAST_UPDATE, 0)
    fun setLastUpdate(c: Context, v: Long) { p(c).edit().putLong(LAST_UPDATE, v).apply() }
}
