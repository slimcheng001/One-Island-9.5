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
        "(?:取餐码|取餐号|取货码|提货码|pickup\\s*(?:code|number|pin)|collection\\s*code|order\\s*code)\\s*[:：#]?\\s*([A-Za-z0-9-]{3,12})",
        RegexOption.IGNORE_CASE
    )

    private val orderSignals = listOf(
        "订单", "取餐", "取货", "提货", "外卖", "配送", "order", "pickup", "delivery", "restaurant", "food is ready", "meal is ready"
    )

    fun parse(title: String, text: String, bigText: String): Parsed? {
        val details = listOf(title, text, bigText)
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString("\n")
        if (details.isBlank()) return null

        val normalized = details.lowercase()
        val pickupCode = pickupCodePattern.find(details)?.groupValues?.getOrNull(1)
        if (pickupCode == null && orderSignals.none(normalized::contains)) return null

        // Prioritize terminal states when one notification contains old and new status text.
        val progress = when {
            listOf("已取消", "取消订单", "cancelled", "canceled", "订单取消").any(normalized::contains) -> OrderProgress.CANCELLED
            listOf("已取餐", "已领取", "picked up", "collected").any(normalized::contains) -> OrderProgress.PICKED_UP
            listOf("已送达", "配送完成", "delivered").any(normalized::contains) -> OrderProgress.DELIVERED
            listOf("可取餐", "请取餐", "取餐准备好了", "ready for pickup", "ready to collect", "food is ready", "meal is ready").any(normalized::contains) -> OrderProgress.READY_FOR_PICKUP
            listOf("制作中", "正在准备", "正在制作", "preparing", "in progress").any(normalized::contains) -> OrderProgress.PREPARING
            listOf("已确认", "订单已接受", "confirmed", "accepted").any(normalized::contains) -> OrderProgress.CONFIRMED
            listOf("已下单", "下单成功", "order placed").any(normalized::contains) -> OrderProgress.PLACED
            else -> OrderProgress.UNKNOWN
        }

        return Parsed(title.ifBlank { "Order" }, details, progress, pickupCode)
    }
}
