package com.oneisland.core.tasks

import android.content.Context

/**
 * User-controlled package allowlist for notification and media-session intake.
 *
 * Per-app opt-in remains the default (privacy first). "Allow all sources" is an
 * explicit master switch that lets any third-party package through without
 * discarding the individual selections, so turning it off restores the previous
 * allowlist exactly.
 */
class NotificationSourceSettings(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    val allowAll: Boolean
        get() = prefs.getBoolean(KEY_ALLOW_ALL, false)

    fun setAllowAll(value: Boolean) {
        prefs.edit().putBoolean(KEY_ALLOW_ALL, value).apply()
    }

    fun isEnabled(packageName: String): Boolean = prefs.getBoolean(packageName, false)

    /**
     * Used by services to decide whether a source may be processed. When the
     * master switch is on, core OS/System UI packages still stay opt-in so normal
     * system noises do not flood the island; any app can be enabled individually.
     */
    fun isAllowed(packageName: String): Boolean =
        isEnabled(packageName) ||
            (allowAll && packageName != "android" && packageName != "com.android.systemui")

    fun setEnabled(packageName: String, enabled: Boolean) {
        prefs.edit().putBoolean(packageName, enabled).apply()
    }

    fun enabledPackages(): Set<String> = prefs.all
        .filter { (key, value) -> key != KEY_ALLOW_ALL && value == true }
        .keys
        .toSet()

    fun clearSelection() {
        val editor = prefs.edit()
        prefs.all.keys.filter { it != KEY_ALLOW_ALL }.forEach { editor.remove(it) }
        editor.apply()
    }

    private companion object {
        const val PREFS_NAME = "one_island_sources_v1"
        const val KEY_ALLOW_ALL = "__allow_all_sources__"
    }
}
