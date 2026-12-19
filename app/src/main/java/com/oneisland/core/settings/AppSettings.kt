package com.oneisland.core.settings

import android.content.Context

/** User preferences that affect event intake and the self-drawn dynamic island. */
class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("one_island_settings_v1", Context.MODE_PRIVATE)

    val mediaEnabled: Boolean get() = prefs.getBoolean(KEY_MEDIA, true)
    fun setMediaEnabled(value: Boolean) = prefs.edit().putBoolean(KEY_MEDIA, value).apply()

    val generalNotificationsEnabled: Boolean get() = prefs.getBoolean(KEY_GENERAL, true)
    fun setGeneralNotificationsEnabled(value: Boolean) = prefs.edit().putBoolean(KEY_GENERAL, value).apply()

    val navigationRecognitionEnabled: Boolean get() = prefs.getBoolean(KEY_NAVIGATION, true)
    fun setNavigationRecognitionEnabled(value: Boolean) = prefs.edit().putBoolean(KEY_NAVIGATION, value).apply()

    val musicControlsEnabled: Boolean get() = prefs.getBoolean(KEY_MUSIC_CONTROLS, true)
    fun setMusicControlsEnabled(value: Boolean) = prefs.edit().putBoolean(KEY_MUSIC_CONTROLS, value).apply()

    /**
     * Master switch for the transient self-drawn One UI 9.5-style island. When true it
     * appears automatically only while there is at least one active island-worthy event
     * (order/delivery/pickup/navigation/music), and disappears completely when idle.
     */
    val islandEnabled: Boolean get() = prefs.getBoolean(KEY_ISLAND_ENABLED, true)
    fun setIslandEnabled(value: Boolean) = prefs.edit().putBoolean(KEY_ISLAND_ENABLED, value).apply()

    companion object {
        private const val KEY_MEDIA = "media_enabled"
        private const val KEY_GENERAL = "general_enabled"
        private const val KEY_NAVIGATION = "navigation_enabled"
        private const val KEY_MUSIC_CONTROLS = "music_controls_enabled"
        private const val KEY_ISLAND_ENABLED = "island_enabled"
    }
}
