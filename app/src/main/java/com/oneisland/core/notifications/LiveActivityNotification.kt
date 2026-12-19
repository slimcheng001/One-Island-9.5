package com.oneisland.core.notifications

import com.oneisland.core.events.IslandEvent
import com.oneisland.core.events.IslandEventType
import com.oneisland.core.events.OrderProgress
import com.oneisland.core.events.UserLifecycle
import com.oneisland.core.events.isTerminalFor

/**
 * Pure, Android-free description of the single One Island live-activity notification.
 *
 * The app no longer draws a floating window over other apps. Instead it posts one
 * ongoing system notification for active delivery/pickup/navigation activities and
 * asks Android 16 QPR2+ (API 36.1+) to promote it as a Live Update. One UI 9.5 can
 * surface these system live activities in its notification-driven island/Now Bar.
 */
data class LiveActivityNotificationContent(
    val topEventId: String,
    val topType: IslandEventType,
    val topSourcePackage: String,
    val title: String,
    val text: String,
    val bigText: String,
    val shortCriticalText: String?,
    val category: String,
    val includedEventIds: List<String>,
    val completeActionLabel: String,
    val sourceOpenLabel: String?,
    val maxExpiresAtMillis: Long?
)

object LiveActivityNotificationComposer {
    const val CATEGORY_NAVIGATION = "navigation"
    const val CATEGORY_PROGRESS = "progress"
    const val MAX_LISTED_EVENTS = 6
    const val MAX_SNIPPET_LENGTH = 72
    const val MAX_BIG_TEXT_LENGTH = 1800
    const val MAX_CRITICAL_LENGTH = 10

    /**
     * Active navigation and active food delivery / pickup / order tracking are the
     * live activities that Android and One UI treat as ongoing, glanceable state.
     * Chats/alerts and music are deliberately excluded: chats are not appropriate for
     * Live Updates and media is already owned by the system media notification/Now Bar.
     */
    fun isLiveEligible(event: IslandEvent): Boolean {
        if (event.lifecycle != UserLifecycle.ACTIVE) return false
        return when (event.type) {
            IslandEventType.NAVIGATION -> true
            IslandEventType.ORDER, IslandEventType.DELIVERY, IslandEventType.PICKUP ->
                !event.progress.isTerminalFor(event.type)
            IslandEventType.MUSIC, IslandEventType.GENERAL -> false
        }
    }

    fun eligibleEvents(activeEvents: List<IslandEvent>): List<IslandEvent> =
        activeEvents.filter(::isLiveEligible)
            .sortedWith(
                compareByDescending<IslandEvent> { it.priority }
                    .thenByDescending { it.updatedAtMillis }
                    .thenBy { it.id }
            )

    fun eligibleIds(activeEvents: List<IslandEvent>): List<String> =
        eligibleEvents(activeEvents).map { it.id }

    /**
     * A user who dismissed the system live update should not get it re-posted for the
     * same activities. A genuinely new activity (an id not in the dismissed set) gets
     * a new live update; updates to already-dismissed activities stay quiet until the
     * user manually re-syncs or enables notifications again.
     */
    fun isSuppressedByDismissal(activeEvents: List<IslandEvent>, dismissedIds: Set<String>): Boolean {
        val ids = eligibleIds(activeEvents)
        return ids.isNotEmpty() && ids.all { it in dismissedIds }
    }

    fun compose(activeEvents: List<IslandEvent>): LiveActivityNotificationContent? {
        val events = eligibleEvents(activeEvents)
        if (events.isEmpty()) return null
        val top = events.first()
        val title = titleFor(top)
        val text = detailFor(top).ifBlank { eventFallbackText(top) }
        val bigText = buildBigText(events)
        val shortCritical = shortCriticalFor(top)
        val remaining = events.size - 1
        val textWithCount = if (remaining > 0) {
            val suffix = " · 另有 $remaining 项"
            val available = (100 - suffix.length).coerceAtLeast(24)
            "${text.take(available)}$suffix"
        } else {
            text
        }
        return LiveActivityNotificationContent(
            topEventId = top.id,
            topType = top.type,
            topSourcePackage = top.sourcePackage,
            title = title,
            text = textWithCount,
            bigText = bigText,
            shortCriticalText = shortCritical,
            category = if (top.type == IslandEventType.NAVIGATION) CATEGORY_NAVIGATION else CATEGORY_PROGRESS,
            includedEventIds = events.map { it.id },
            completeActionLabel = if (top.type == IslandEventType.NAVIGATION) "结束" else "完成",
            sourceOpenLabel = "打开",
            maxExpiresAtMillis = events.mapNotNull { it.expiresAtMillis }.maxOrNull()
        )
    }

    fun titleFor(event: IslandEvent): String {
        val source = sourceName(event)
        return "$source · ${statusForTitle(event)}"
    }

    fun detailFor(event: IslandEvent): String = when (event.type) {
        IslandEventType.NAVIGATION -> navSummary(event)
        IslandEventType.ORDER, IslandEventType.DELIVERY, IslandEventType.PICKUP -> orderSummary(event)
        else -> event.displayTitle.ifBlank { sourceName(event) }
    }

    fun shortCriticalFor(event: IslandEvent): String? {
        val raw = when (event.type) {
            IslandEventType.NAVIGATION -> event.navigationEta?.takeIf { it.isNotBlank() }
                ?: event.navigationDistance?.takeIf { it.isNotBlank() }
                ?: event.destination?.takeIf { it.isNotBlank() }
                ?: "导航中"
            IslandEventType.ORDER, IslandEventType.DELIVERY, IslandEventType.PICKUP ->
                event.pickupCode?.takeIf { it.isNotBlank() } ?: shortStatus(event.progress)
            else -> null
        }
        return raw?.let(::compactCritical)
    }

    private fun buildBigText(events: List<IslandEvent>): String {
        val shown = events.take(MAX_LISTED_EVENTS)
        val lines = shown.map { event ->
            val detail = detailFor(event).ifBlank { eventFallbackText(event) }
            "• ${sourceName(event)} · $detail"
        }.toMutableList()
        if (events.size > shown.size) {
            lines += "另有 ${events.size - shown.size} 项实时活动"
        }
        val joined = lines.joinToString("\n")
        return if (joined.length <= MAX_BIG_TEXT_LENGTH) joined else joined.take(MAX_BIG_TEXT_LENGTH).trimEnd() + "…"
    }

    private fun statusForTitle(event: IslandEvent): String = when (event.type) {
        IslandEventType.NAVIGATION -> "导航中"
        IslandEventType.PICKUP -> when (event.progress) {
            OrderProgress.UNKNOWN -> "取餐信息"
            else -> IslandEvent.statusLabel(event.progress)
        }
        IslandEventType.ORDER -> when (event.progress) {
            OrderProgress.UNKNOWN -> "订单更新"
            else -> IslandEvent.statusLabel(event.progress)
        }
        IslandEventType.DELIVERY -> when (event.progress) {
            OrderProgress.UNKNOWN -> "外卖更新"
            else -> IslandEvent.statusLabel(event.progress)
        }
        else -> event.type.label
    }

    private fun orderSummary(event: IslandEvent): String {
        val code = event.pickupCode?.takeIf { it.isNotBlank() }
        val status = if (event.progress == OrderProgress.UNKNOWN) null else IslandEvent.statusLabel(event.progress)
        val bodyLine = firstBodyLine(event)
        val orderId = event.providerOrderId?.takeIf { it.isNotBlank() }?.let { "订单 $it" }
        if (code != null) {
            return if (event.type == IslandEventType.PICKUP) "取餐码 $code" else "取餐码 $code"
        }
        if (event.type == IslandEventType.DELIVERY && !bodyLine.isNullOrBlank()) {
            return listOfNotNull(bodyLine, orderId).distinct().joinToString(" · ")
        }
        return listOfNotNull(
            status,
            orderId,
            // The order number/status is already the meaningful summary; only include
            // the body line when it adds information (e.g. no order id was supplied).
            bodyLine?.takeIf {
                orderId == null && it != status && it.length <= MAX_SNIPPET_LENGTH
            }
        ).distinct().joinToString(" · ")
    }

    private fun navSummary(event: IslandEvent): String {
        val instruction = event.navigationInstruction?.takeIf { it.isNotBlank() }
            ?: event.destination?.takeIf { it.isNotBlank() }
        val distance = event.navigationDistance?.takeIf { it.isNotBlank() }
        val eta = event.navigationEta?.takeIf { it.isNotBlank() }
        val summary = listOfNotNull(instruction, distance, eta).distinct().joinToString(" · ")
        if (summary.isNotBlank()) return summary
        return firstBodyLine(event) ?: event.displayTitle.ifBlank { sourceName(event) }
    }

    private fun firstBodyLine(event: IslandEvent): String? =
        event.body.lineSequence()
            .map { it.trim() }
            .firstOrNull { line ->
                line.isNotBlank() &&
                    line != event.title.trim() &&
                    line != event.pickupCode?.trim() &&
                    line != event.navigationInstruction?.trim()
            }
            ?.take(MAX_SNIPPET_LENGTH)

    private fun eventFallbackText(event: IslandEvent): String =
        event.displayTitle.ifBlank { event.title }.ifBlank { sourceName(event) }

    private fun sourceName(event: IslandEvent): String =
        event.sourceLabel.ifBlank { event.sourcePackage.ifBlank { "One Island" } }.take(28)

    private fun shortStatus(progress: OrderProgress): String = when (progress) {
        OrderProgress.UNKNOWN -> "进行中"
        OrderProgress.PLACED -> "已下单"
        OrderProgress.CONFIRMED -> "已接单"
        OrderProgress.PREPARING -> "制作中"
        OrderProgress.READY_FOR_PICKUP -> "可取餐"
        OrderProgress.PICKED_UP -> "已取餐"
        OrderProgress.DELIVERED -> "已送达"
        OrderProgress.CANCELLED -> "已取消"
    }

    private fun compactCritical(raw: String): String {
        val normalized = raw.replace('\n', ' ').replace('\r', ' ').trim().replace(Regex("\\s+"), " ")
        if (normalized.codePointCount(0, normalized.length) <= MAX_CRITICAL_LENGTH) return normalized
        val end = normalized.offsetByCodePoints(0, MAX_CRITICAL_LENGTH - 1)
        return normalized.substring(0, end).trimEnd() + "…"
    }
}
