package com.oneisland.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.oneisland.core.AppActions
import com.oneisland.core.diagnostics.DiagnosticsStore
import com.oneisland.core.events.EventRepository
import com.oneisland.core.events.UserLifecycle

/**
 * Handles actions and dismissal of the One Island live notification. Avoids starting an
 * activity for complete/close actions so the user can manage a live activity from the
 * notification shade without opening the app.
 */
class EventNotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent == null) return
        val app = context.applicationContext
        when (intent.action) {
            AppActions.ACTION_EVENT_COMPLETE -> handleLifecycle(app, intent, UserLifecycle.COMPLETED, "完成")
            AppActions.ACTION_EVENT_DISMISS -> handleLifecycle(app, intent, UserLifecycle.DISMISSED, "关闭")
            AppActions.ACTION_LIVE_NOTIFICATION_DISMISSED -> {
                runCatching { EventNotificationPublisher.markSystemNotificationDismissed(app) }
                    .onFailure { DiagnosticsStore(app).recordError("处理实时活动通知收起失败：${it.javaClass.simpleName}") }
                // Let an open control center show the "dismissed / re-show" state immediately.
                app.sendBroadcast(Intent(AppActions.EVENTS_CHANGED).setPackage(app.packageName))
            }
        }
    }

    private fun handleLifecycle(
        app: Context,
        intent: Intent,
        lifecycle: UserLifecycle,
        label: String
    ) {
        val eventId = intent.getStringExtra(AppActions.EXTRA_EVENT_ID).orEmpty()
        if (eventId.isBlank()) return
        val repository = EventRepository(app)
        val diagnostics = DiagnosticsStore(app)
        val updated = runCatching {
            repository.updateLifecycle(eventId, lifecycle, System.currentTimeMillis())
        }.getOrElse {
            diagnostics.recordError("通知操作失败：${it.javaClass.simpleName}")
            false
        }
        if (updated) {
            diagnostics.log("通过系统通知${label}事件")
        }
        runCatching { EventNotificationPublisher.sync(app) }
            .onFailure { diagnostics.recordError("同步实时活动通知失败：${it.javaClass.simpleName}") }
        app.sendBroadcast(Intent(AppActions.EVENTS_CHANGED).setPackage(app.packageName))
    }
}
