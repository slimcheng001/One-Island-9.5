package com.oneisland.notifications

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.oneisland.core.AppActions
import com.oneisland.core.diagnostics.DiagnosticsStore
import com.oneisland.core.diagnostics.ListenerRuntime
import com.oneisland.core.events.EventRepository
import com.oneisland.core.events.IslandEventDraft
import com.oneisland.core.settings.AppSettings
import com.oneisland.core.tasks.BrandResolver
import com.oneisland.core.tasks.NotificationSourceSettings
import com.oneisland.media.MediaSessionMonitor
import com.oneisland.overlay.IslandPresentation

/**
 * NotificationListenerService for all enabled sources. Orders, navigation and
 * general notifications become unified events; live media sessions are tracked
 * separately through MediaSessionManager so real track metadata and controls
 * are available without privileged permissions. Presentation is a transient, self-drawn
 * One UI 9.5-style island: only live activities appear, and it exists only while at least
 * one of them is active. Ordinary chats remain source-app notifications.
 */
class IslandNotificationListener : NotificationListenerService() {
    private lateinit var repository: EventRepository
    private lateinit var diagnostics: DiagnosticsStore
    private lateinit var sourceSettings: NotificationSourceSettings
    private lateinit var appSettings: AppSettings
    private var mediaMonitor: MediaSessionMonitor? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var batchSync = false

    private val expiryRunnable = Runnable {
        runCatching { repository.purgeExpired() }
            .onFailure { diagnostics.recordError("清理过期事件失败：${it.javaClass.simpleName}") }
        notifyEventsChanged()
    }

    private val settingsChanged = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            reloadSettings()
        }
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    override fun onCreate() {
        super.onCreate()
        repository = EventRepository(applicationContext)
        diagnostics = DiagnosticsStore(applicationContext)
        reloadSettings()
        val filter = IntentFilter(AppActions.SETTINGS_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(settingsChanged, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(settingsChanged, filter)
        }
        diagnostics.log("通知监听服务已创建")
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        ListenerRuntime.connected = true
        diagnostics.recordListenerConnected()
        diagnostics.log("通知访问已连接，开始同步")
        IslandPresentation.cleanupLegacySystemNotifications(applicationContext)
        notifyListenerState()
        ensureMediaMonitor()
        syncActiveNotifications()
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        ListenerRuntime.connected = false
        diagnostics.recordListenerDisconnected("系统解除绑定")
        notifyListenerState()
        mediaMonitor?.stop()
        IslandPresentation.stop(applicationContext)
        // Safe only after onListenerDisconnected; asks the system to rebind after an
        // update or transient disconnect. A revoked grant simply will not rebind.
        runCatching {
            requestRebind(ComponentName(this, IslandNotificationListener::class.java))
            diagnostics.log("已请求系统重新绑定通知监听")
        }.onFailure {
            diagnostics.recordError("请求重新绑定通知监听失败：${it.javaClass.simpleName}")
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        try {
            processNotification(sbn, System.currentTimeMillis(), logAccepted = true)
        } catch (error: Exception) {
            diagnostics.recordError("处理通知异常：${error.javaClass.simpleName}")
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.packageName == packageName) return
        try {
            val closed = repository.closeByNotification(
                sourcePackage = sbn.packageName,
                notificationKey = sbn.key,
                nowMillis = System.currentTimeMillis()
            )
            if (closed.isNotEmpty()) {
                notifyEventsChanged()
                diagnostics.log("通知已移除：${sbn.packageName}，关闭 ${closed.size} 个事件")
            }
        } catch (error: Exception) {
            diagnostics.recordError("处理通知移除失败：${error.javaClass.simpleName}")
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        runCatching { mediaMonitor?.stop() }
        runCatching { unregisterReceiver(settingsChanged) }
        ListenerRuntime.connected = false
        IslandPresentation.stop(applicationContext)
        diagnostics.log("通知监听服务已销毁")
        super.onDestroy()
    }

    private fun reloadSettings() {
        sourceSettings = NotificationSourceSettings(applicationContext)
        appSettings = AppSettings(applicationContext)
        if (ListenerRuntime.connected) {
            if (appSettings.mediaEnabled) {
                mediaMonitor?.refresh()
            } else {
                mediaMonitor?.stop()
                runCatching {
                    if (repository.removeMusicEvents() > 0) notifyEventsChanged()
                }.onFailure { diagnostics.recordError("清理音乐事件失败：${it.javaClass.simpleName}") }
            }
            // Settings can enable/disable the island or change media/navigation intake;
            // reconcile the transient island with the persisted events immediately.
            runCatching { IslandPresentation.sync(applicationContext) }
                .onFailure { diagnostics.recordError("同步灵动岛失败：${it.javaClass.simpleName}") }
        }
    }

    private fun ensureMediaMonitor() {
        if (mediaMonitor == null) {
            mediaMonitor = MediaSessionMonitor(
                context = applicationContext,
                sourceSettings = sourceSettings,
                appSettings = appSettings,
                diagnostics = diagnostics,
                onDraft = { draft -> handleMediaDraft(draft) },
                onActiveSessionIds = { ids -> handleMediaSessionIds(ids) }
            )
            mediaMonitor?.start()
        } else {
            mediaMonitor?.refresh()
        }
    }

    private fun handleMediaDraft(draft: IslandEventDraft) {
        try {
            repository.upsert(draft)
            notifyEventsChanged()
        } catch (error: Exception) {
            diagnostics.recordError("保存媒体事件失败：${error.javaClass.simpleName}")
            // Rethrow so MediaSessionMonitor keeps the previous content signature and
            // retries on the next update instead of treating the draft as published.
            throw error
        }
    }

    private fun handleMediaSessionIds(activeIds: Set<String>) {
        try {
            if (repository.syncMusicEvents(activeIds)) notifyEventsChanged()
        } catch (error: Exception) {
            diagnostics.recordError("同步媒体会话失败：${error.javaClass.simpleName}")
        }
    }

    private fun syncActiveNotifications() {
        val now = System.currentTimeMillis()
        val active = try {
            activeNotifications
        } catch (error: Exception) {
            diagnostics.recordError("读取当前通知失败：${error.javaClass.simpleName}")
            null
        }
        if (active != null) {
            var accepted = 0
            var ignored = 0
            val candidates = active.asSequence()
                .filter { it.packageName != packageName }
                .filter { sourceSettings.isAllowed(it.packageName) }
                .filter { it.isOngoing || now - it.postTime <= SYNC_MAX_AGE_MS }
                .sortedByDescending { it.postTime }
                .take(SYNC_MAX_COUNT)
                .toList()
            batchSync = true
            try {
                candidates.forEach { sbn ->
                    when (processNotification(sbn, now, logAccepted = false)) {
                        ProcessOutcome.ACCEPTED -> accepted++
                        ProcessOutcome.IGNORED -> ignored++
                        else -> Unit
                    }
                }
            } finally {
                batchSync = false
            }
            diagnostics.log("同步现有通知：接收 $accepted 条，忽略 $ignored 条")
        }
        notifyEventsChanged()
    }

    private fun processNotification(
        sbn: StatusBarNotification,
        nowMillis: Long,
        logAccepted: Boolean
    ): ProcessOutcome {
        if (sbn.packageName == packageName) return ProcessOutcome.SKIPPED
        if (!sourceSettings.isAllowed(sbn.packageName)) return ProcessOutcome.SKIPPED
        val label = sourceLabel(sbn.packageName)
        val snapshot = NotificationSnapshotFactory.from(sbn, label)
        val options = NotificationParseOptions(
            generalNotificationsEnabled = appSettings.generalNotificationsEnabled,
            navigationRecognitionEnabled = appSettings.navigationRecognitionEnabled,
            mediaSessionsEnabled = appSettings.mediaEnabled && (mediaMonitor?.isAccessible == true)
        )
        val parsed = NotificationEventParser.parse(snapshot, options, nowMillis)
        val draft = parsed.draft ?: return ProcessOutcome.IGNORED
        return try {
            repository.upsert(draft)
            diagnostics.incrementAccepted()
            if (logAccepted) {
                diagnostics.log("接收${parsed.type?.label ?: "事件"}：${sbn.packageName}")
            }
            if (!batchSync) notifyEventsChanged()
            ProcessOutcome.ACCEPTED
        } catch (error: Exception) {
            diagnostics.recordError("保存通知事件失败：${error.javaClass.simpleName}")
            ProcessOutcome.FAILED
        }
    }

    private fun sourceLabel(packageName: String): String = runCatching {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
    }.getOrElse { BrandResolver.resolve(packageName).label }

    private fun notifyEventsChanged() {
        runCatching { IslandPresentation.sync(applicationContext) }
            .onFailure { diagnostics.recordError("同步灵动岛失败：${it.javaClass.simpleName}") }
        scheduleExpiryRefresh()
        sendBroadcast(Intent(AppActions.EVENTS_CHANGED).setPackage(packageName))
    }

    private fun scheduleExpiryRefresh() {
        mainHandler.removeCallbacks(expiryRunnable)
        val now = System.currentTimeMillis()
        val nextExpiry = runCatching { repository.active(now) }.getOrNull()
            ?.mapNotNull { it.expiresAtMillis }
            ?.filter { it > now }
            ?.minOrNull()
            ?: return
        val delay = (nextExpiry - now + 250L).coerceIn(250L, MAX_EXPIRY_DELAY_MS)
        mainHandler.postDelayed(expiryRunnable, delay)
    }

    private fun notifyListenerState() {
        sendBroadcast(Intent(AppActions.LISTENER_STATE_CHANGED).setPackage(packageName))
    }

    private enum class ProcessOutcome { ACCEPTED, IGNORED, SKIPPED, FAILED }

    companion object {
        private const val SYNC_MAX_COUNT = 30
        private const val SYNC_MAX_AGE_MS = 30 * 60_000L
        private const val MAX_EXPIRY_DELAY_MS = 12 * 60 * 60_000L
    }
}
