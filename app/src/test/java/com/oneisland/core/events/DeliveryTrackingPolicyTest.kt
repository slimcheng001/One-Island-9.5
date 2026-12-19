package com.oneisland.core.events

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeliveryTrackingPolicyTest {
    private fun deliveryDraft(progress: OrderProgress) = IslandEventDraft(
        identityKey = "delivery:food.app:order-1",
        type = IslandEventType.DELIVERY,
        sourcePackage = "food.app",
        sourceLabel = "Food App",
        title = "配送订单",
        body = "骑手已取餐，正在配送中",
        progress = progress,
        providerOrderId = "order-1",
        notificationKey = "notif-delivery-1",
        receivedAtMillis = 1_000L,
        nowMillis = 1_000L
    )

    @Test
    fun courierPickedUpDeliveryStaysActiveWhenSourceNotificationIsRemoved() {
        val created = EventMerger.upsert(emptyList(), deliveryDraft(OrderProgress.PICKED_UP))
        val removed = EventMerger.closeByNotification(created.events, "food.app", "notif-delivery-1", 5_000L)
        assertTrue(removed.closedIds.isEmpty())
        assertEquals(UserLifecycle.ACTIVE, removed.events.single().lifecycle)
        assertEquals(OrderProgress.PICKED_UP, removed.events.single().progress)
    }

    @Test
    fun deliveredDeliveryClosesAsCompletedWhenNotificationIsRemoved() {
        val created = EventMerger.upsert(emptyList(), deliveryDraft(OrderProgress.DELIVERED))
        val removed = EventMerger.closeByNotification(created.events, "food.app", "notif-delivery-1", 5_000L)
        assertEquals(setOf("delivery:food.app:order-1"), removed.closedIds)
        val event = removed.events.single()
        assertEquals(UserLifecycle.COMPLETED, event.lifecycle)
        assertEquals(CloseReason.COMPLETED, event.closeReason)
    }

    @Test
    fun cancelledDeliveryClosesAsNotificationRemoved() {
        val created = EventMerger.upsert(emptyList(), deliveryDraft(OrderProgress.CANCELLED))
        val removed = EventMerger.closeByNotification(created.events, "food.app", "notif-delivery-1", 5_000L)
        assertEquals(setOf("delivery:food.app:order-1"), removed.closedIds)
        assertEquals(CloseReason.NOTIFICATION_REMOVED, removed.events.single().closeReason)
    }

    @Test
    fun courierPickedUpDeliveryUsesInProgressTtlAndPriority() {
        assertEquals(
            EventPolicy.ORDER_TTL_MS,
            EventPolicy.ttlFor(IslandEventType.DELIVERY, OrderProgress.PICKED_UP, PlaybackStatus.UNKNOWN)
        )
        assertEquals(
            84,
            EventPolicy.priorityOf(IslandEventType.DELIVERY, OrderProgress.PICKED_UP, PlaybackStatus.UNKNOWN)
        )
        // A customer picking up a pickup order is terminal.
        assertEquals(
            2 * EventPolicy.HOUR_MS,
            EventPolicy.ttlFor(IslandEventType.ORDER, OrderProgress.PICKED_UP, PlaybackStatus.UNKNOWN)
        )
        assertEquals(
            74,
            EventPolicy.priorityOf(IslandEventType.ORDER, OrderProgress.PICKED_UP, PlaybackStatus.UNKNOWN)
        )
    }

    @Test
    fun deliveredDeliveryUsesTerminalTtlAndPriority() {
        assertEquals(
            2 * EventPolicy.HOUR_MS,
            EventPolicy.ttlFor(IslandEventType.DELIVERY, OrderProgress.DELIVERED, PlaybackStatus.UNKNOWN)
        )
        assertEquals(
            68,
            EventPolicy.priorityOf(IslandEventType.DELIVERY, OrderProgress.DELIVERED, PlaybackStatus.UNKNOWN)
        )
    }
}
