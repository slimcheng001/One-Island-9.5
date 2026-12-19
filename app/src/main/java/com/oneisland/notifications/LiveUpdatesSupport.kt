package com.oneisland.notifications

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Build

/**
 * Android 16 QPR2 (API 36.1) introduced the public promoted-ongoing "Live Updates"
 * APIs; they are absent on base API 36. The minor version must be checked rather than
 * only [Build.VERSION.SDK_INT], otherwise a base Android 16 device would crash with
 * NoSuchMethodError. Android 17+ (API 37+) supports the same APIs.
 */
object LiveUpdatesSupport {
    /** True on Android 16 QPR2+ / Android 17+. Safe to call on every API level. */
    fun isPlatformSupported(): Boolean {
        if (Build.VERSION.SDK_INT < 36) return false
        val full = Build.VERSION.SDK_INT_FULL
        val major = Build.getMajorSdkVersion(full)
        val minor = Build.getMinorSdkVersion(full)
        return major > 36 || (major == 36 && minor >= 1)
    }

    /** Checks the install permission and the user's Live Updates setting. */
    @SuppressLint("NewApi") // guarded by isPlatformSupported(): API 36.1+ (and 37+)
    fun canPostPromotedNotifications(context: Context): Boolean {
        if (!isPlatformSupported()) return false
        return runCatching {
            context.getSystemService(NotificationManager::class.java)?.canPostPromotedNotifications() == true
        }.getOrDefault(false)
    }

    @SuppressLint("NewApi") // guarded by isPlatformSupported(): API 36.1+ (and 37+)
    fun hasPromotableCharacteristics(notification: Notification): Boolean {
        if (!isPlatformSupported()) return false
        return runCatching { notification.hasPromotableCharacteristics() }.getOrDefault(false)
    }

    @SuppressLint("NewApi") // guarded by isPlatformSupported(): API 36.1+ (and 37+)
    fun wasPromoted(notification: Notification): Boolean {
        if (!isPlatformSupported()) return false
        return (notification.flags and Notification.FLAG_PROMOTED_ONGOING) != 0
    }
}
