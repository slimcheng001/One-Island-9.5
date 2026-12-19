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
import android.net.Uri
import android.os.Build
import android.util.LruCache
import com.oneisland.MainActivity
import com.oneisland.R
import com.oneisland.core.AppActions
import com.oneisland.core.diagnostics.DiagnosticsStore
import com.oneisland.core.events.EventRepository
import com.oneisland.core.events.IslandEvent
import com.oneisland.core.events.IslandEventType
import com.oneisland.core.events.UserLifecycle
import com.oneisland.core.notifications.LiveActivityNotificationComposer
import com.oneisland.core.notifications.LiveActivityNotificationContent
import com.oneisland.core.settings.AppSettings

/**
 * Posts the system notifications that represent One Island's active events.
 *
 * No overlay window is created and no foreground service is required.
 * - Live activities (ongoing order/delivery/pickup/navigation) are aggregated into one
 *   ongoing notification. On Android 16 QPR2+/17+ it requests promotion to an Android
 *   Live Update when the user allows it; otherwise it stays a normal ongoing notification.
 * - Ordinary chats/alerts are mirrored as regular, non-promoted One Island notifications on
 *   a separate channel (default on). This is what makes the notification-first app visible
 *   for ordinary notifications too. Music stays with the player's own media notification.
 */
object EventNotificationPublisher {
    const val CHANNEL_ID = "one_island_live_activity"
    const val NOTIFICATION_TAG = "one_island_live_activity"
    const val NOTIFICATION_ID = 4101
    const val NOTIFICATION_CHANNEL_NAME = "实时活动"

    const val GENERAL_CHANNEL_ID = "one_island_general_notifications"
    const val GENERAL_NOTIFICATION_TAG_PREFIX = "one_island_general:"
    const val GENERAL_NOTIFICATION_ID = 4102
    const val GENERAL_CHANNEL_NAME = "普通通知"

    private const val PREFS_NAME = "one_island_live_notification_state_v1"
    private const val KEY_SIGNATURE = "last_signature"
    private const val KEY_SUPPRESSED_IDS = "dismissed_event_ids"

    private const val REQ_CONTENT = 9401
    private const val REQ_COMPLETE = 9402
    private const val REQ_DISMISS = 9403
    private const val REQ_DELETE = 9404
    private const val REQ_OPEN_SOURCE = 9405
    private const val REQ_GENERAL_DISMISS = 9410
    private const val REQ_GENERAL_DELETE = 9411
    private const val REQ_GENERAL_OPEN = 9412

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

        // Ordinary notifications are independent of the live-activity aggregate and of
        // its user-dismissal suppression. Always reconcile them first, so disabling live
        // activities or having no eligible live activity still shows general mirror copies.
        runCatching { syncGeneralNotifications(app, manager, settings, diagnostics) }
            .onFailure { diagnostics.recordError("同步普通通知失败：${it.javaClass.simpleName}") }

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

        // Build/notify failures on an OEM build that advertises Live Updates but rejects
        // them must not make One Island silent. Retry as a plain ongoing notification.
        var requestedPromotion = promotionAllowed
        var notification: Notification = try {
            buildNotification(app, content, requestedPromotion, sourceLaunchIntent)
        } catch (error: Exception) {
            if (!requestedPromotion) {
                fail(app, diagnostics, "构建实时活动通知失败：${error.javaClass.simpleName}")
                return
            }
            diagnostics.recordError("构建 Live Update 通知失败，回退标准通知：${error.javaClass.simpleName}")
            requestedPromotion = false
            try {
                buildNotification(app, content, requestedPromotion, sourceLaunchIntent)
            } catch (fallbackError: Exception) {
                fail(app, diagnostics, "构建实时活动通知失败：${fallbackError.javaClass.simpleName}")
                return
            }
        }
        if (requestedPromotion && !LiveUpdatesSupport.hasPromotableCharacteristics(notification)) {
            diagnostics.log("实时活动通知不满足系统 Live Update 的结构条件，仍会以常驻通知显示", "W")
        }
        var signature = contentSignature(content, requestedPromotion, sourceLaunchIntent != null)
        val existing = findPostedNotification(manager)
        val previousSignature = prefs.getString(KEY_SIGNATURE, null)
        if (existing != null && previousSignature == signature) {
            val promoted = LiveUpdatesSupport.wasPromoted(existing.notification)
            LiveNotificationRuntime.update(
                LiveNotificationState.POSTED,
                eligible = content.includedEventIds.size,
                requestedPromotion = requestedPromotion,
                observedPromotion = promoted
            )
            return
        }
        try {
            try {
                manager.notify(NOTIFICATION_TAG, NOTIFICATION_ID, notification)
            } catch (error: Exception) {
                if (!requestedPromotion) throw error
                diagnostics.recordError("Live Update 通知被系统拒绝，回退标准通知：${error.javaClass.simpleName}")
                requestedPromotion = false
                notification = buildNotification(app, content, requestedPromotion, sourceLaunchIntent)
                manager.notify(NOTIFICATION_TAG, NOTIFICATION_ID, notification)
                signature = contentSignature(content, requestedPromotion, sourceLaunchIntent != null)
            }
            prefs.edit().putString(KEY_SIGNATURE, signature).apply()
            val posted = findPostedNotification(manager)?.notification
            val promoted = posted?.let(LiveUpdatesSupport::wasPromoted) ?: false
            LiveNotificationRuntime.update(
                LiveNotificationState.POSTED,
                eligible = content.includedEventIds.size,
                requestedPromotion = requestedPromotion,
                observedPromotion = promoted
            )
            diagnostics.log(
                "实时活动通知已发布：${content.includedEventIds.size} 项" +
                    if (requestedPromotion) "（已请求 Live Update）" else "（标准通知）"
            )
        } catch (error: Exception) {
            fail(app, diagnostics, "发布实时活动通知失败：${error.javaClass.simpleName}")
        }
    }

    /** Called from the live notification deleteIntent; does not close events. */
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

    /** Creates the live activity channel and returns whether it is usable. */
    fun channelEnabled(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        ensureChannel(context.applicationContext, manager)
        val channel = manager.getNotificationChannel(CHANNEL_ID) ?: return false
        return channel.importance != NotificationManager.IMPORTANCE_NONE
    }

    /**
     * Mirrors active GENERAL events as ordinary, dismissible system notifications.
     * They are never ongoing and never request Live Update promotion. Music is excluded;
     * the source player's media notification is already the system media surface.
     */
    private fun syncGeneralNotifications(
        app: Context,
        manager: NotificationManager,
        settings: AppSettings,
        diagnostics: DiagnosticsStore
    ) {
        val generalEvents = if (settings.generalSystemNotificationsEnabled) {
            runCatching { EventRepository(app).active() }.getOrElse { error ->
                diagnostics.recordError("读取普通通知事件失败：${error.javaClass.simpleName}")
                emptyList()
            }.filter { it.type == IslandEventType.GENERAL && it.lifecycle == UserLifecycle.ACTIVE }
        } else {
            emptyList()
        }
        val desiredTags = generalEvents.mapTo(mutableSetOf()) { generalTag(it.id) }
        val blocked = checkNotificationPosting(app, manager) != null
        if (desiredTags.isNotEmpty() && !blocked) {
            ensureGeneralChannel(app, manager)
            val channel = manager.getNotificationChannel(GENERAL_CHANNEL_ID)
            if (channel != null && channel.importance != NotificationManager.IMPORTANCE_NONE) {
                generalEvents.forEach { event ->
                    val tag = generalTag(event.id)
                    runCatching {
                        manager.notify(tag, GENERAL_NOTIFICATION_ID, buildGeneralNotification(app, event))
                    }.onFailure { error ->
                        diagnostics.recordError("发布普通系统通知失败：${event.sourcePackage} ${error.javaClass.simpleName}")
                    }
                }
            }
        }
        // Remove copies for events that were closed, dismissed or expired. Never touch
        // the source app's notification; only our own tag-prefixed notifications.
        val active = runCatching { manager.activeNotifications }.getOrNull() ?: return
        active.forEach { sbn ->
            val tag = sbn.tag ?: return@forEach
            if (sbn.id == GENERAL_NOTIFICATION_ID &&
                tag.startsWith(GENERAL_NOTIFICATION_TAG_PREFIX) &&
                tag !in desiredTags
            ) {
                runCatching { manager.cancel(tag, GENERAL_NOTIFICATION_ID) }
            }
        }
    }

    private fun generalTag(eventId: String): String = GENERAL_NOTIFICATION_TAG_PREFIX + eventId

    private fun ensureGeneralChannel(app: Context, manager: NotificationManager) {
        if (manager.getNotificationChannel(GENERAL_CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            GENERAL_CHANNEL_ID,
            GENERAL_CHANNEL_NAME,
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "One Island 转发的普通聊天/提醒；普通通知，不会成为 Live Updates"
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            setShowBadge(true)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildGeneralNotification(app: Context, event: IslandEvent): Notification {
        val title = event.title.ifBlank { event.sourceLabel.ifBlank { "One Island" } }
        val body = event.body.trim().ifBlank { title }
        val builder = Notification.Builder(app, GENERAL_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_island)
            .setContentTitle(title)
            .setContentText(body.lineSequence().firstOrNull().orEmpty().take(150))
            .setStyle(Notification.BigTextStyle().bigText(body.take(1800)))
            .setWhen(event.updatedAtMillis)
            .setShowWhen(true)
            .setOngoing(false)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(contentPendingIntent(app))
            .setDeleteIntent(
                generalPendingIntent(app, AppActions.ACTION_EVENT_DISMISS, event.id, REQ_GENERAL_DELETE)
            )
        if (event.sourceLabel.isNotBlank()) builder.setSubText(event.sourceLabel.take(40))
        loadSourceIcon(app, event.sourcePackage)?.let { builder.setLargeIcon(it) }

        val actions = mutableListOf<Notification.Action>()
        actions += Notification.Action.Builder(
            Icon.createWithResource(app, R.drawable.ic_close),
            "关闭",
            generalPendingIntent(app, AppActions.ACTION_EVENT_DISMISS, event.id, REQ_GENERAL_DISMISS)
        ).build()
        val launch = sourceLaunchIntent(app, event.sourcePackage)
        if (launch != null) {
            val openIntent = PendingIntent.getActivity(
                app,
                REQ_GENERAL_OPEN,
                launch,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            actions += Notification.Action.Builder(
                Icon.createWithResource(app, R.drawable.ic_chevron_right),
                "打开",
                openIntent
            ).build()
        }
        builder.setActions(*actions.toTypedArray())
        event.expiresAtMillis?.let { expiresAt ->
            val timeout = (expiresAt - System.currentTimeMillis()).coerceAtLeast(1_000L)
            builder.setTimeoutAfter(timeout)
        }
        return builder.build()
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

    @SuppressLint("NewApi") // Live Updates builder calls are guarded by requestedPromotion -> isPlatformSupported()
    private fun buildNotification(
        app: Context,
        content: LiveActivityNotificationContent,
        requestedPromotion: Boolean,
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

        if (requestedPromotion && LiveUpdatesSupport.isPlatformSupported()) {
            content.shortCriticalText?.takeIf { it.isNotBlank() }?.let { builder.setShortCriticalText(it) }
            builder.setRequestPromotedOngoing(true)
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

    /** Per-event PendingIntent. The data URI makes otherwise identical general-action intents distinct. */
    private fun generalPendingIntent(
        app: Context,
        action: String,
        eventId: String,
        requestCode: Int
    ): PendingIntent {
        val intent = Intent(app, EventNotificationActionReceiver::class.java).apply {
            this.action = action
            data = Uri.parse("oneisland://event/" + Uri.encode(eventId))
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
        requestedPromotion: Boolean,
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
        append(requestedPromotion).append('|')
        append(content.maxExpiresAtMillis).append('|')
        append(openSource)
    }
}
