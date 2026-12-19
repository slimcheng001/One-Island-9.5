package com.oneisland.core.settings

import android.content.Context

/** User preferences that affect event intake and system-notification presentation. */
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
     * Whether One Island posts its ongoing system notification for active order,
     * pickup, delivery and navigation activities. Does not affect source tracking.
     */
    val liveNotificationsEnabled: Boolean get() = prefs.getBoolean(KEY_LIVE_NOTIFICATIONS, true)
    fun setLiveNotificationsEnabled(value: Boolean) = prefs.edit().putBoolean(KEY_LIVE_NOTIFICATIONS, value).apply()

    companion object {
        private const val KEY_MEDIA = "media_enabled"
        private const val KEY_GENERAL = "general_enabled"
        private const val KEY_NAVIGATION = "navigation_enabled"
        private const val KEY_MUSIC_CONTROLS = "music_controls_enabled"
        private const val KEY_LIVE_NOTIFICATIONS = "live_notifications_enabled"
    }
}
