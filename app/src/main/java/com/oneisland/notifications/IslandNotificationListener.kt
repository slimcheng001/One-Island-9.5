package com.oneisland.notifications

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

/**
 * Initial listener scaffold. Android only exposes notification content posted by apps;
 * it cannot scrape private app screens or guarantee live-order access.
 */
class IslandNotificationListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val extras = sbn.notification.extras
        val title = extras.getCharSequence("android.title")?.toString().orEmpty()
        val text = extras.getCharSequence("android.text")?.toString().orEmpty()
        val bigText = extras.getCharSequence("android.bigText")?.toString().orEmpty()
        val content = listOf(title, text, bigText).filter { it.isNotBlank() }.distinct().joinToString("\n")
        if (content.isNotBlank()) {
            Log.d("OneIsland", "Notification from ${sbn.packageName}: ${content.take(400)}")
            // TODO: parse provider/order status and send normalized TaskUpdate to repository.
        }
    }
}
