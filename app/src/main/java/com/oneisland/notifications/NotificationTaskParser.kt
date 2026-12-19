package com.oneisland.notifications

import com.oneisland.core.tasks.OrderProgress

/** Deterministic text parser shared by the notification listener and JVM tests. */
object NotificationTaskParser {
    data class Parsed(
        val title: String,
        val details: String,
        val progress: OrderProgress,
        val pickupCode: String?
    )

    private val pickupCodePattern = Regex(
        "(?:取餐码|pickup\\s*(?:code|number)|code)\\s*[:：#]?\\s*([A-Za-z0-9-]{3,12})",
        RegexOption.IGNORE_CASE
    )

    fun parse(title: String, text: String, bigText: String): Parsed? {
        val details = listOf(title, text, bigText)
            .filter { it.isNotBlank() }.distinct().joinToString("\\n")
        if (details.isBlank()) return null
        val normalized = details.lowercase()
        val progress = when {
            listOf("已取餐", "已领取", "picked up", "collected").any(normalized::contains) -> OrderProgress.PICKED_UP
            listOf("可取餐", "取餐", "ready for pickup", "ready to collect").any(normalized::contains) -> OrderProgress.READY_FOR_PICKUP
            listOf("制作中", "正在准备", "preparing", "in progress").any(normalized::contains) -> OrderProgress.PREPARING
            listOf("已确认", "confirmed", "accepted").any(normalized::contains) -> OrderProgress.CONFIRMED
            listOf("已下单", "下单成功", "order placed").any(normalized::contains) -> OrderProgress.PLACED
            listOf("已送达", "delivered").any(normalized::contains) -> OrderProgress.DELIVERED
            listOf("已取消", "cancelled", "canceled").any(normalized::contains) -> OrderProgress.CANCELLED
            else -> OrderProgress.UNKNOWN
        }
        return Parsed(title.ifBlank { "Order" }, details, progress,
            pickupCodePattern.find(details)?.groupValues?.getOrNull(1))
    }
}
