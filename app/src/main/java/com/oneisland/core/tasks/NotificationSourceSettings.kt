package com.oneisland.core.tasks

import android.content.Context

/** User-controlled package allowlist for notification-to-task parsing. */
class NotificationSourceSettings(context: Context) {
    private val prefs = context.getSharedPreferences("one_island_sources_v1", Context.MODE_PRIVATE)

    fun isEnabled(packageName: String): Boolean = prefs.getBoolean(packageName, false)

    fun setEnabled(packageName: String, enabled: Boolean) {
        prefs.edit().putBoolean(packageName, enabled).apply()
    }

    fun enabledPackages(): Set<String> = prefs.all
        .filterValues { it == true }
        .keys
}
