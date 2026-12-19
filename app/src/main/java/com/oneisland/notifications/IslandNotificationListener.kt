package com.oneisland.notifications

import android.app.Notification
import android.content.Intent
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.oneisland.core.tasks.NotificationSourceSettings
import com.oneisland.core.tasks.OrderProgress
import com.oneisland.core.tasks.TaskRepository
import com.oneisland.core.tasks.TaskUpdate
import com.oneisland.overlay.IslandOverlayService

class IslandNotificationListener : NotificationListenerService() {
    private lateinit var repository: TaskRepository

    override fun onCreate() {
        super.onCreate()
        repository = TaskRepository(applicationContext)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        if (!NotificationSourceSettings(applicationContext).isEnabled(sbn.packageName)) return

        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()
        val summaryText = extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT)?.toString().orEmpty()
        val textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.joinToString("\n") { it.toString() }.orEmpty()
        // Order codes/status can be in expanded lines or subtext, not only EXTRA_TEXT.
        val richText = listOf(bigText, subText, summaryText, textLines)
            .filter { it.isNotBlank() }.distinct().joinToString("\n")
        val parsed = NotificationTaskParser.parse(title, text, richText) ?: return

        val update = TaskUpdate(
            sourcePackage = sbn.packageName,
            providerOrderId = "notif-${sbn.key}",
            title = parsed.title.ifBlank { sbn.packageName },
            details = parsed.details,
            progress = parsed.progress,
            pickupCode = parsed.pickupCode,
            receivedAtMillis = sbn.postTime
        )
        runCatching {
            repository.upsert(update)
            sendBroadcast(Intent(IslandOverlayService.ACTION_TASKS_CHANGED).setPackage(packageName))
        }.onFailure { Log.e("OneIsland", "Failed to store notification task", it) }
    }
}
