package com.oneisland.ui

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import com.oneisland.notifications.IslandNotificationListener
import com.oneisland.notifications.LiveUpdatesSupport

/** Central helpers for reading and opening Android permission screens. */
object SystemPermissions {
    fun hasNotificationListenerAccess(context: Context): Boolean {
        val component = ComponentName(context, IslandNotificationListener::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            val manager = context.getSystemService(NotificationManager::class.java)
            return manager?.isNotificationListenerAccessGranted(component) == true
        }
        val enabled = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
            ?: return false
        return enabled.split(':').any { ComponentName.unflattenFromString(it) == component }
    }

    fun hasPostNotifications(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun areNotificationsEnabled(context: Context): Boolean = runCatching {
        context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true
    }.getOrDefault(false)

    /** True only when One Island can actually post a visible notification. */
    fun canPostSystemNotifications(context: Context): Boolean =
        hasPostNotifications(context) && areNotificationsEnabled(context)

    fun supportsLiveUpdates(): Boolean = LiveUpdatesSupport.isPlatformSupported()

    fun canPostPromotedNotifications(context: Context): Boolean =
        LiveUpdatesSupport.canPostPromotedNotifications(context)

    fun isIgnoringBatteryOptimizations(context: Context): Boolean = runCatching {
        val power = context.getSystemService(PowerManager::class.java)
        power?.isIgnoringBatteryOptimizations(context.packageName) == true
    }.getOrDefault(false)

    fun openNotificationListenerSettings(activity: Activity) {
        runCatching { activity.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            .onFailure { openAppDetails(activity) }
    }

    fun openAppNotificationSettings(activity: Activity) {
        runCatching {
            activity.startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName)
            )
        }.onFailure { openAppDetails(activity) }
    }

    /**
     * Opens the per-app Live Updates setting (Android 16 QPR2+/17+). Falls back to the
     * normal app notification settings when the OEM screen is unavailable.
     */
    fun openNotificationPromotionSettings(activity: Activity) {
        if (supportsLiveUpdates()) {
            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName)
            runCatching { activity.startActivity(intent) }
                .onSuccess { return }
        }
        openAppNotificationSettings(activity)
    }

    fun openAppDetails(activity: Activity) {
        runCatching {
            activity.startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:${activity.packageName}")
                )
            )
        }.onFailure {
            runCatching { activity.startActivity(Intent(Settings.ACTION_SETTINGS)) }
        }
    }

    /** Opens the system battery-optimisation list; One UI exposes the app-specific switch there. */
    fun openBatterySettings(activity: Activity) {
        runCatching { activity.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
            .onFailure { openAppDetails(activity) }
    }
}
