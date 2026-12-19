package com.oneisland.notifications

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Icon
import android.os.Build
import android.util.LruCache
import com.oneisland.MainActivity
import com.oneisland.R
import com.oneisland.core.AppActions
import com.oneisland.core.diagnostics.DiagnosticsStore
import com.oneisland.core.events.EventRepository
import com.oneisland.core.notifications.LiveActivityNotificationComposer
import com.oneisland.core.notifications.LiveActivityNotificationContent
import com.oneisland.core.settings.AppSettings

/**
 * Posts the single system notification that represents One Island's live activities.
 *
 * No overlay window is created and no foreground service is required. On Android 16
 * QPR2+ (API 36.1+) the notification requests promotion to an Android Live Update when
 * the user allows it; on Android 17 / One UI 9.5 the system can therefore surface it
 * through the notification-driven status island / Now Bar. If promotion is unavailable
 * the same notification remains a normal ongoing notification.
 *
 * Android's Live Updates guidance limits promoted notifications to ongoing, user-tracked
 * activities: active navigation and active delivery/pickup tracking are included; chats,
 * alerts and media are deliberately left to their native notification/MediaSession.
 */
object EventNotificationPublisher {
    const val CHANNEL_ID = "one_island_live_activity"
    const val NOTIFICATION_TAG = "one_island_live_activity"
    const val NOTIFICATION_ID = 4101
    const val NOTIFICATION_CHANNEL_NAME = "实时活动"

    private const val PREFS_NAME = "one_island_live_notification_state_v1"
    private const val KEY_SIGNATURE = "last_signature"
    private const val KEY_SUPPRESSED_IDS = "dismissed_event_ids"

    private const val REQ_CONTENT = 9401
    private const val REQ_COMPLETE = 9402
    private const val REQ_DISMISS = 9403
    private const val REQ_DELETE = 9404
    private const val REQ_OPEN_SOURCE = 9405

    private val iconCache = LruCache<String, Bitmap>(8)

    @Synchronized
    fun sync(context: Context, clearDismissal: Boolean = false) {
        val app = context.applicationContext
        val manager = app.getSystemService(NotificationManager::class.java)
        val diagnostics = DiagnosticsStore(app)
        if (manager == null) {
            fail(app, diagnostics, "系统 NotificationManager 不可用")
            return
        }
        val settings = AppSettings(app)
        val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (clearDismissal) {
            prefs.edit().remove(KEY_SUPPRESSED_IDS).apply()
        }
        if (!settings.liveNotificationsEnabled) {
            cancelNotification(manager, app, prefs)
            LiveNotificationRuntime.update(LiveNotificationState.DISABLED)
            return
        }
        val repository = EventRepository(app)
        val active = runCatching { repository.active() }.getOrElse {
            fail(app, diagnostics, "读取活动事件失败：${it.javaClass.simpleName}")
            return
        }
        val eligible = LiveActivityNotificationComposer.eligibleEvents(active)
        if (eligible.isEmpty()) {
            cancelNotification(manager, app, prefs)
            LiveNotificationRuntime.update(LiveNotificationState.EMPTY)
            return
        }
        val dismissed = prefs.getStringSet(KEY_SUPPRESSED_IDS, emptySet()).orEmpty()
        if (LiveActivityNotificationComposer.isSuppressedByDismissal(active, dismissed)) {
            cancelNotification(manager, app, prefs)
            LiveNotificationRuntime.update(
                LiveNotificationState.SUPPRESSED,
                eligible = eligible.size
            )
            return
        }
        if (dismissed.isNotEmpty()) {
            // A new live activity id appeared; the old "don't repost" state is no longer relevant.
            prefs.edit().remove(KEY_SUPPRESSED_IDS).apply()
        }

        ensureChannel(app, manager)
        checkNotificationPosting(app, manager)?.let { state ->
            cancelNotification(manager, app, prefs)
            LiveNotificationRuntime.update(state, eligible = eligible.size)
            return
        }
        val channel = manager.getNotificationChannel(CHANNEL_ID)
        if (channel?.importance == NotificationManager.IMPORTANCE_NONE) {
            cancelNotification(manager, app, prefs)
            LiveNotificationRuntime.update(LiveNotificationState.CHANNEL_BLOCKED, eligible = eligible.size)
            return
        }

        val content = LiveActivityNotificationComposer.compose(active) ?: run {
            cancelNotification(manager, app, prefs)
            LiveNotificationRuntime.update(LiveNotificationState.EMPTY)
            return
        }
        val promotionAllowed = LiveUpdatesSupport.canPostPromotedNotifications(app)
        val sourceLaunchIntent = sourceLaunchIntent(app, content.topSourcePackage)
        val notification = buildNotification(
            app = app,
            content = content,
            promotionAllowed = promotionAllowed,
            sourceLaunchIntent = sourceLaunchIntent
        )
        if (promotionAllowed && !LiveUpdatesSupport.hasPromotableCharacteristics(notification)) {
            diagnostics.log("实时活动通知已发布，但不满足系统 Live Update 的结构条件", "W")
        }
        val signature = contentSignature(content, promotionAllowed, sourceLaunchIntent != null)
        val existing = findPostedNotification(manager)
        val previousSignature = prefs.getString(KEY_SIGNATURE, null)
        if (existing != null && previousSignature == signature) {
            val promoted = LiveUpdatesSupport.wasPromoted(existing.notification)
            LiveNotificationRuntime.update(
                LiveNotificationState.POSTED,
                eligible = content.includedEventIds.size,
                requestedPromotion = promotionAllowed,
                observedPromotion = promoted
            )
            return
        }
        try {
            manager.notify(NOTIFICATION_TAG, NOTIFICATION_ID, notification)
            prefs.edit().putString(KEY_SIGNATURE, signature).apply()
            val posted = findPostedNotification(manager)?.notification
            val promoted = posted?.let(LiveUpdatesSupport::wasPromoted) ?: false
            LiveNotificationRuntime.update(
                LiveNotificationState.POSTED,
                eligible = content.includedEventIds.size,
                requestedPromotion = promotionAllowed,
                observedPromotion = promoted
            )
            diagnostics.log(
                "实时活动通知已发布：${content.includedEventIds.size} 项" +
                    if (promotionAllowed) "（已请求 Live Update）" else "（标准通知）"
            )
        } catch (error: Exception) {
            fail(app, diagnostics, "发布实时活动通知失败：${error.javaClass.simpleName}")
        }
    }

    /** Called from the notification deleteIntent; does not close events. */
    @Synchronized
    fun markSystemNotificationDismissed(context: Context) {
        val app = context.applicationContext
        val repository = EventRepository(app)
        val active = runCatching { repository.active() }.getOrElse { emptyList() }
        val ids = LiveActivityNotificationComposer.eligibleIds(active)
        val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().apply {
            remove(KEY_SIGNATURE)
            if (ids.isEmpty()) remove(KEY_SUPPRESSED_IDS) else putStringSet(KEY_SUPPRESSED_IDS, ids.toSet())
        }.apply()
        if (ids.isEmpty()) {
            LiveNotificationRuntime.update(LiveNotificationState.EMPTY)
        } else {
            LiveNotificationRuntime.update(LiveNotificationState.SUPPRESSED, eligible = ids.size)
            DiagnosticsStore(app).log("实时活动通知已被用户从通知栏移除；相同活动暂不自动重发")
        }
    }

    /** Creates the notification channel and returns whether it is usable. */
    fun channelEnabled(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        ensureChannel(context.applicationContext, manager)
        val channel = manager.getNotificationChannel(CHANNEL_ID) ?: return false
        return channel.importance != NotificationManager.IMPORTANCE_NONE
    }

    private fun checkNotificationPosting(app: Context, manager: NotificationManager): LiveNotificationState? {
        if (Build.VERSION.SDK_INT >= 33 &&
            app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return LiveNotificationState.NO_NOTIFICATION_PERMISSION
        }
        if (!manager.areNotificationsEnabled()) {
            return LiveNotificationState.SYSTEM_NOTIFICATIONS_OFF
        }
        return null
    }

    private fun ensureChannel(app: Context, manager: NotificationManager) {
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            NOTIFICATION_CHANNEL_NAME,
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "外卖、取餐与导航的进行中状态；Android 16.1+ 可提升为 Live Updates"
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            setShowBadge(true)
        }
        manager.createNotificationChannel(channel)
    }

    @SuppressLint("NewApi") // Live Updates builder calls are guarded by isPlatformSupported() (API 36.1+/37+)
    private fun buildNotification(
        app: Context,
        content: LiveActivityNotificationContent,
        promotionAllowed: Boolean,
        sourceLaunchIntent: Intent?
    ): Notification {
        val builder = Notification.Builder(app, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_island)
            .setContentTitle(content.title)
            .setContentText(content.text)
            .setStyle(Notification.BigTextStyle().bigText(content.bigText))
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setCategory(
                if (content.category == LiveActivityNotificationComposer.CATEGORY_NAVIGATION) {
                    Notification.CATEGORY_NAVIGATION
                } else {
                    Notification.CATEGORY_PROGRESS
                }
            )
            .setContentIntent(contentPendingIntent(app))
            .setDeleteIntent(deletePendingIntent(app))

        loadSourceIcon(app, content.topSourcePackage)?.let { builder.setLargeIcon(it) }

        if (LiveUpdatesSupport.isPlatformSupported()) {
            content.shortCriticalText?.takeIf { it.isNotBlank() }?.let { builder.setShortCriticalText(it) }
            if (promotionAllowed) {
                builder.setRequestPromotedOngoing(true)
            }
        }

        val actions = mutableListOf<Notification.Action>()
        actions += Notification.Action.Builder(
            Icon.createWithResource(app, R.drawable.ic_check),
            content.completeActionLabel,
            broadcastPendingIntent(app, AppActions.ACTION_EVENT_COMPLETE, content.topEventId, REQ_COMPLETE)
        ).build()
        actions += Notification.Action.Builder(
            Icon.createWithResource(app, R.drawable.ic_close),
            "关闭",
            broadcastPendingIntent(app, AppActions.ACTION_EVENT_DISMISS, content.topEventId, REQ_DISMISS)
        ).build()
        if (sourceLaunchIntent != null) {
            val openIntent = PendingIntent.getActivity(
                app,
                REQ_OPEN_SOURCE,
                sourceLaunchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            actions += Notification.Action.Builder(
                Icon.createWithResource(app, R.drawable.ic_chevron_right),
                content.sourceOpenLabel ?: "打开",
                openIntent
            ).build()
        }
        builder.setActions(*actions.toTypedArray())

        val now = System.currentTimeMillis()
        content.maxExpiresAtMillis?.let { expiresAt ->
            val timeout = (expiresAt - now).coerceAtLeast(1_000L)
            builder.setTimeoutAfter(timeout)
        }
        return builder.build()
    }

    private fun contentPendingIntent(app: Context): PendingIntent {
        val intent = Intent(app, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        return PendingIntent.getActivity(
            app,
            REQ_CONTENT,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun deletePendingIntent(app: Context): PendingIntent {
        val intent = Intent(app, EventNotificationActionReceiver::class.java).apply {
            action = AppActions.ACTION_LIVE_NOTIFICATION_DISMISSED
        }
        return PendingIntent.getBroadcast(
            app,
            REQ_DELETE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun broadcastPendingIntent(app: Context, action: String, eventId: String, requestCode: Int): PendingIntent {
        val intent = Intent(app, EventNotificationActionReceiver::class.java).apply {
            this.action = action
            putExtra(AppActions.EXTRA_EVENT_ID, eventId)
        }
        return PendingIntent.getBroadcast(
            app,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun sourceLaunchIntent(app: Context, packageName: String): Intent? {
        if (packageName.isBlank() || packageName == app.packageName) return null
        val launch = runCatching { app.packageManager.getLaunchIntentForPackage(packageName) }.getOrNull() ?: return null
        return launch.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
    }

    private fun loadSourceIcon(app: Context, packageName: String): Bitmap? {
        if (packageName.isBlank()) return null
        iconCache.get(packageName)?.let { return it }
        val drawable = runCatching { app.packageManager.getApplicationIcon(packageName) }.getOrNull() ?: return null
        val size = (app.resources.displayMetrics.density * 48f).toInt().coerceAtLeast(96)
        val bitmap = runCatching {
            Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { target ->
                val canvas = Canvas(target)
                drawable.setBounds(0, 0, size, size)
                drawable.draw(canvas)
            }
        }.getOrNull() ?: return null
        iconCache.put(packageName, bitmap)
        return bitmap
    }

    private fun findPostedNotification(manager: NotificationManager): android.service.notification.StatusBarNotification? =
        runCatching {
            manager.activeNotifications.firstOrNull { it.tag == NOTIFICATION_TAG && it.id == NOTIFICATION_ID }
        }.getOrNull()

    private fun cancelNotification(
        manager: NotificationManager,
        app: Context,
        prefs: android.content.SharedPreferences
    ) {
        val had = findPostedNotification(manager) != null
        runCatching { manager.cancel(NOTIFICATION_TAG, NOTIFICATION_ID) }
        prefs.edit().remove(KEY_SIGNATURE).apply()
        if (had) {
            DiagnosticsStore(app).log("实时活动通知已移除")
        }
    }

    private fun fail(app: Context, diagnostics: DiagnosticsStore, message: String) {
        LiveNotificationRuntime.update(LiveNotificationState.ERROR, error = message)
        diagnostics.recordError(message)
        diagnostics.log(message, "W")
    }

    private fun contentSignature(
        content: LiveActivityNotificationContent,
        promotionAllowed: Boolean,
        openSource: Boolean
    ): String = buildString {
        append(content.topEventId).append('|')
        append(content.title).append('|')
        append(content.text).append('|')
        append(content.bigText).append('|')
        append(content.shortCriticalText).append('|')
        append(content.includedEventIds.joinToString(",")).append('|')
        append(content.completeActionLabel).append('|')
        append(content.category).append('|')
        append(promotionAllowed).append('|')
        append(content.maxExpiresAtMillis).append('|')
        append(openSource)
    }
}
