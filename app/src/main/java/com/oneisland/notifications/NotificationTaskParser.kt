package com.oneisland.notifications

import com.oneisland.core.tasks.OrderProgress

/**
 * Legacy order-parser API kept for the v0.3.x tests and callers. New code uses
 * [NotificationEventParser] so order, navigation and general notifications all
 * become events. This facade now delegates to [OrderNotificationParser] instead
 * of maintaining a second, divergent set of regexes.
 */
object NotificationTaskParser {
    data class Parsed(
        val title: String,
        val details: String,
        val progress: OrderProgress,
        val pickupCode: String?
    )

    fun parse(title: String, text: String, bigText: String): Parsed? {
        val content = listOf(text, bigText)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString("\n")
        val parsed = OrderNotificationParser.parse(title, content, knownFoodSource = false) ?: return null
        val details = listOf(title, text, bigText)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString("\n")
        return Parsed(
            title = title.ifBlank { "Order" },
            details = details,
            progress = parsed.progress,
            pickupCode = parsed.pickupCode
        )
    }
}
