package com.oneisland.notifications

import com.oneisland.core.events.EventPolicy
import com.oneisland.core.events.IslandEventDraft
import com.oneisland.core.events.IslandEventType
import com.oneisland.core.events.OrderProgress
import com.oneisland.core.tasks.BrandResolver

data class NotificationParseOptions(
    val generalNotificationsEnabled: Boolean = true,
    val navigationRecognitionEnabled: Boolean = true,
    val mediaSessionsEnabled: Boolean = true
)

data class ParsedNotification(
    val draft: IslandEventDraft?,
    val type: IslandEventType? = null,
    val ignoredReason: String? = null
)

/**
 * Routes each notification to order/pickup, navigation or a general notification
 * event instead of silently dropping non-order content.
 */
object NotificationEventParser {
    fun parse(
        snapshot: NotificationSnapshot,
        options: NotificationParseOptions = NotificationParseOptions(),
        nowMillis: Long = System.currentTimeMillis()
    ): ParsedNotification {
        if (snapshot.isGroupSummary) {
            return ParsedNotification(draft = null, ignoredReason = "group_summary")
        }
        if (options.mediaSessionsEnabled && snapshot.hasMediaSession) {
            return ParsedNotification(draft = null, ignoredReason = "media_session_managed")
        }
        if (snapshot.title.isBlank() && snapshot.contentText.isBlank()) {
            return ParsedNotification(draft = null, ignoredReason = "empty")
        }
        if (snapshot.packageName.isBlank()) {
            return ParsedNotification(draft = null, ignoredReason = "missing_package")
        }

        val sourceLabel = snapshot.sourceLabel.trim().ifBlank {
            BrandResolver.resolve(snapshot.packageName).label
        }
        val key = snapshot.key.ifBlank {
            "${snapshot.packageName}:${snapshot.postTimeMillis}:${snapshot.title.hashCode()}"
        }
        val receivedAt = snapshot.postTimeMillis.takeIf { it in 1..nowMillis } ?: nowMillis
        val knownNavigation = BrandResolver.isNavigationSource(snapshot.packageName, sourceLabel)
        val knownFood = BrandResolver.isFoodSource(snapshot.packageName, sourceLabel)

        // A navigation app's notification must not be mistaken for a food order
        // just because it contains the word "order" (e.g. "Order food nearby").
        val order = if (knownNavigation) {
            null
        } else {
            OrderNotificationParser.parse(snapshot.title, snapshot.contentText, knownFood)
        }
        if (order != null) {
            val type = when {
                order.pickupCode != null -> IslandEventType.PICKUP
                knownFood && order.progress == OrderProgress.READY_FOR_PICKUP -> IslandEventType.PICKUP
                order.isDelivery -> IslandEventType.DELIVERY
                else -> IslandEventType.ORDER
            }
            val identity = order.providerOrderId?.takeIf { it.isNotBlank() }
                ?.let { "order:${snapshot.packageName}:$it" }
                ?: "notif:${snapshot.packageName}:$key"
            return ParsedNotification(
                draft = IslandEventDraft(
                    identityKey = identity,
                    type = type,
                    sourcePackage = snapshot.packageName,
                    sourceLabel = sourceLabel,
                    title = snapshot.title.trim().ifBlank { sourceLabel.ifBlank { "订单通知" } },
                    body = snapshot.contentText,
                    progress = order.progress,
                    pickupCode = order.pickupCode,
                    providerOrderId = order.providerOrderId,
                    notificationKey = key,
                    receivedAtMillis = receivedAt,
                    nowMillis = nowMillis
                ),
                type = type
            )
        }

        if (options.navigationRecognitionEnabled) {
            val navigation = NavigationNotificationParser.parse(snapshot)
            if (navigation != null) {
                return ParsedNotification(
                    draft = IslandEventDraft(
                        identityKey = "notif:${snapshot.packageName}:$key",
                        type = IslandEventType.NAVIGATION,
                        sourcePackage = snapshot.packageName,
                        sourceLabel = sourceLabel,
                        title = snapshot.title.trim().ifBlank { "导航" },
                        body = snapshot.contentText,
                        destination = navigation.destination,
                        navigationInstruction = navigation.instruction,
                        navigationDistance = navigation.distance,
                        navigationEta = navigation.eta,
                        notificationKey = key,
                        receivedAtMillis = receivedAt,
                        nowMillis = nowMillis
                    ),
                    type = IslandEventType.NAVIGATION
                )
            }
        }

        if (!options.generalNotificationsEnabled) {
            return ParsedNotification(draft = null, type = IslandEventType.GENERAL, ignoredReason = "general_disabled")
        }
        val draft = IslandEventDraft(
            identityKey = "notif:${snapshot.packageName}:$key",
            type = IslandEventType.GENERAL,
            sourcePackage = snapshot.packageName,
            sourceLabel = sourceLabel,
            title = snapshot.title.trim().ifBlank { sourceLabel.ifBlank { "通知" } },
            body = snapshot.contentText,
            notificationKey = key,
            receivedAtMillis = receivedAt,
            nowMillis = nowMillis
        )
        return ParsedNotification(draft = draft, type = IslandEventType.GENERAL)
    }

    /** Deterministic default lifetime; exposed for diagnostics and tests. */
    fun defaultTtl(draft: IslandEventDraft): Long = EventPolicy.ttlFor(draft)
}
