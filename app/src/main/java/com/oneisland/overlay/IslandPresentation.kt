package com.oneisland.overlay

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import com.oneisland.core.AppActions
import com.oneisland.core.diagnostics.DiagnosticsStore
import com.oneisland.core.events.EventRepository
import com.oneisland.core.events.IslandEligibility
import com.oneisland.core.events.IslandEvent
import com.oneisland.core.settings.AppSettings
import com.oneisland.ui.SystemPermissions

/**
 * Bridges live events to the transient self-drawn island service.
 *
 * The listener calls [sync] whenever events, media or settings change. If at least one
 * island-worthy activity exists and the required permissions are granted, the foreground
 * service starts. Otherwise a lightweight refresh broadcast lets a still-running service
 * animate out and stop itself. No idle pill and no permanent service are left behind.
 */
object IslandPresentation {
    fun eligibleEvents(context: Context, now: Long = System.currentTimeMillis()): List<IslandEvent> {
        val app = context.applicationContext
        return runCatching {
            IslandEligibility.eligible(EventRepository(app).active(now), AppSettings(app).mediaEnabled)
        }.getOrElse { emptyList() }
    }

    @Synchronized
    fun sync(context: Context) {
        val app = context.applicationContext
        val settings = AppSettings(app)
        val shouldShow = settings.islandEnabled &&
            SystemPermissions.hasOverlayAccess(app) &&
            SystemPermissions.hasNotificationListenerAccess(app) &&
            eligibleEvents(app).isNotEmpty()
        if (!shouldShow) {
            // If a service is still showing the island, it gets this broadcast, animates the
            // pill away, and stops. If it is not running, the broadcast simply has no receiver.
            runCatching { app.sendBroadcast(Intent(AppActions.ISLAND_SYNC).setPackage(app.packageName)) }
            return
        }
        try {
            app.startForegroundService(Intent(app, IslandOverlayService::class.java))
        } catch (error: Exception) {
            val message = "启动灵动岛服务失败：${error.javaClass.simpleName}"
            DiagnosticsStore(app).recordError(message)
            DiagnosticsStore(app).log(message, "W")
            OverlayRuntime.set(OverlayState.ERROR, message)
            runCatching { app.sendBroadcast(Intent(IslandOverlayService.ACTION_STATE_CHANGED).setPackage(app.packageName)) }
        }
    }

    /** Stop the island immediately (for example when the notification listener unbinds). */
    fun stop(context: Context) {
        val app = context.applicationContext
        runCatching { app.stopService(Intent(app, IslandOverlayService::class.java)) }
        if (OverlayRuntime.state == OverlayState.RUNNING || OverlayRuntime.state == OverlayState.STARTING) {
            OverlayRuntime.set(OverlayState.STOPPED)
        }
    }

    /**
     * v1.1.1 (and earlier v1.1.x) posted One Island system notifications. The chosen
     * presentation is now the self-drawn island only, so remove those old copies/channels
     * after an in-place upgrade. Source-app notifications are never touched.
     */
    fun cleanupLegacySystemNotifications(context: Context) {
        val app = context.applicationContext
        val manager = app.getSystemService(NotificationManager::class.java) ?: return
        runCatching {
            manager.cancel("one_island_live_activity", 4101)
            manager.activeNotifications
                ?.filter {
                    it.id == 4102 && it.tag?.startsWith("one_island_general:") == true
                }
                ?.forEach { manager.cancel(it.tag, it.id) }
            manager.deleteNotificationChannel("one_island_live_activity")
            manager.deleteNotificationChannel("one_island_general_notifications")
        }
    }
}
