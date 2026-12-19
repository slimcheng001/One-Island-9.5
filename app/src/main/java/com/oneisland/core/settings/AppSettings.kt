package com.oneisland.core.settings

import android.content.Context

/** User preferences that affect event intake and island behaviour. */
class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("one_island_settings_v1", Context.MODE_PRIVATE)

    val mediaEnabled: Boolean get() = prefs.getBoolean(KEY_MEDIA, true)
    fun setMediaEnabled(value: Boolean) = prefs.edit().putBoolean(KEY_MEDIA, value).apply()

    val generalNotificationsEnabled: Boolean get() = prefs.getBoolean(KEY_GENERAL, true)
    fun setGeneralNotificationsEnabled(value: Boolean) = prefs.edit().putBoolean(KEY_GENERAL, value).apply()

    val navigationRecognitionEnabled: Boolean get() = prefs.getBoolean(KEY_NAVIGATION, true)
    fun setNavigationRecognitionEnabled(value: Boolean) = prefs.edit().putBoolean(KEY_NAVIGATION, value).apply()

    /** 0 means the expanded island stays open until the user collapses it. */
    val autoCollapseSeconds: Int
        get() = prefs.getInt(KEY_AUTO_COLLAPSE_SECONDS, DEFAULT_AUTO_COLLAPSE_SECONDS)

    fun setAutoCollapseSeconds(value: Int) {
        prefs.edit().putInt(KEY_AUTO_COLLAPSE_SECONDS, value.coerceIn(0, 120)).apply()
    }

    val musicControlsEnabled: Boolean get() = prefs.getBoolean(KEY_MUSIC_CONTROLS, true)
    fun setMusicControlsEnabled(value: Boolean) = prefs.edit().putBoolean(KEY_MUSIC_CONTROLS, value).apply()

    companion object {
        const val DEFAULT_AUTO_COLLAPSE_SECONDS = 12
        private const val KEY_MEDIA = "media_enabled"
        private const val KEY_GENERAL = "general_enabled"
        private const val KEY_NAVIGATION = "navigation_enabled"
        private const val KEY_AUTO_COLLAPSE_SECONDS = "auto_collapse_seconds"
        private const val KEY_MUSIC_CONTROLS = "music_controls_enabled"
    }
}
