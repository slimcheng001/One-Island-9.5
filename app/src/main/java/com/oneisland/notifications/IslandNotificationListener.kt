package com.oneisland.notifications

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.oneisland.core.tasks.OrderProgress
import com.oneisland.core.tasks.TaskRepository
import com.oneisland.core.tasks.NotificationSourceSettings
import com.oneisland.core.tasks.TaskUpdate
import com.oneisland.overlay.IslandOverlayService
import android.content.Intent

class IslandNotificationListener : NotificationListenerService() {
    private lateinit var repository: TaskRepository

    override fun onCreate() {
        super.onCreate()
        repository = TaskRepository(applicationContext)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val sourceSettings = NotificationSourceSettings(applicationContext)
        if (!sourceSettings.isEnabled(sbn.packageName)) return
        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val content = listOf(title, text, bigText).filter { it.isNotBlank() }.distinct().joinToString("\n")
        if (content.isBlank()) return

        val code = PICKUP_CODE.find(content)?.groupValues?.getOrNull(1)
        val update = TaskUpdate(
            sourcePackage = sbn.packageName,
            providerOrderId = "notif-${sbn.key}",
            title = title.ifBlank { sbn.packageName },
            details = content,
            progress = inferProgress(content),
            pickupCode = code,
            receivedAtMillis = sbn.postTime
        )
        runCatching {
            repository.upsert(update)
            sendBroadcast(Intent(IslandOverlayService.ACTION_TASKS_CHANGED).setPackage(packageName))
        }.onFailure { Log.e("OneIsland", "Failed to store notification task", it) }
    }

    private fun inferProgress(content: String): OrderProgress {
        val s = content.lowercase()
        return when {
            listOf("已取餐", "已领取", "picked up", "collected").any(s::contains) -> OrderProgress.PICKED_UP
            listOf("可取餐", "取餐", "ready for pickup", "ready to collect").any(s::contains) -> OrderProgress.READY_FOR_PICKUP
            listOf("制作中", "正在准备", "preparing", "in progress").any(s::contains) -> OrderProgress.PREPARING
            listOf("已确认", "confirmed", "accepted").any(s::contains) -> OrderProgress.CONFIRMED
            listOf("已下单", "下单成功", "order placed").any(s::contains) -> OrderProgress.PLACED
            listOf("已送达", "delivered").any(s::contains) -> OrderProgress.DELIVERED
            listOf("已取消", "cancelled", "canceled").any(s::contains) -> OrderProgress.CANCELLED
            else -> OrderProgress.UNKNOWN
        }
    }

    private companion object {
        val PICKUP_CODE = Regex("(?:取餐码|pickup\\s*(?:code|number)|code)\\s*[:：#]?\\s*([A-Za-z0-9-]{3,12})", RegexOption.IGNORE_CASE)
    }
}
