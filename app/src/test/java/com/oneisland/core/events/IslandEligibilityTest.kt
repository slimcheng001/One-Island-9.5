package com.oneisland.core.events

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IslandEligibilityTest {
    private fun event(
        id: String,
        type: IslandEventType,
        progress: OrderProgress = OrderProgress.UNKNOWN,
        lifecycle: UserLifecycle = UserLifecycle.ACTIVE,
        priority: Int = 40,
        updatedAt: Long = 1_000L
    ) = IslandEvent(
        id = id,
        identityKey = "identity:$id",
        type = type,
        sourcePackage = "com.example.source",
        sourceLabel = "Source",
        title = id,
        body = "",
        progress = progress,
        priority = priority,
        createdAtMillis = 1_000L,
        updatedAtMillis = updatedAt,
        lifecycle = lifecycle
    )

    @Test fun onlyLiveActivityTypesAreEligible() {
        assertTrue(IslandEligibility.isEligible(event("order", IslandEventType.ORDER, OrderProgress.PREPARING)))
        assertTrue(IslandEligibility.isEligible(event("delivery", IslandEventType.DELIVERY, OrderProgress.PICKED_UP)))
        assertTrue(IslandEligibility.isEligible(event("nav", IslandEventType.NAVIGATION)))
        assertTrue(IslandEligibility.isEligible(event("music", IslandEventType.MUSIC)))
        assertFalse(IslandEligibility.isEligible(event("chat", IslandEventType.GENERAL)))
    }

    @Test fun finishedPickupAndDeliveredDeliveryLeaveTheIsland() {
        assertFalse(IslandEligibility.isEligible(event("picked-up", IslandEventType.PICKUP, OrderProgress.PICKED_UP)))
        assertFalse(IslandEligibility.isEligible(event("delivered", IslandEventType.DELIVERY, OrderProgress.DELIVERED)))
        assertFalse(IslandEligibility.isEligible(event("cancelled", IslandEventType.ORDER, OrderProgress.CANCELLED)))
    }

    @Test fun courierPickedUpDeliveryRemainsOnTheIsland() {
        assertTrue(IslandEligibility.isEligible(event("courier", IslandEventType.DELIVERY, OrderProgress.PICKED_UP)))
    }

    @Test fun completedOrDismissedEventsAreExcluded() {
        assertFalse(IslandEligibility.isEligible(event("done", IslandEventType.NAVIGATION, lifecycle = UserLifecycle.COMPLETED)))
        assertFalse(IslandEligibility.isEligible(event("dismissed", IslandEventType.MUSIC, lifecycle = UserLifecycle.DISMISSED)))
    }

    @Test fun eligibleSortsByPriorityThenNewestAndExcludesGeneral() {
        val active = listOf(
            event("chat", IslandEventType.GENERAL, priority = 99, updatedAt = 9_000),
            event("nav-old", IslandEventType.NAVIGATION, priority = 96, updatedAt = 1_000),
            event("nav-new", IslandEventType.NAVIGATION, priority = 96, updatedAt = 2_000),
            event("pickup", IslandEventType.PICKUP, OrderProgress.READY_FOR_PICKUP, priority = 90, updatedAt = 3_000),
            event("finished", IslandEventType.PICKUP, OrderProgress.PICKED_UP, priority = 100)
        )
        assertEquals(
            listOf("nav-new", "nav-old", "pickup"),
            IslandEligibility.eligible(active, musicAllowed = true).map { it.id }
        )
    }

    @Test fun disabledMediaMonitorRemovesMusicFromEligibleEvents() {
        val active = listOf(
            event("music", IslandEventType.MUSIC, priority = 90),
            event("nav", IslandEventType.NAVIGATION, priority = 96)
        )
        assertEquals(
            listOf("nav"),
            IslandEligibility.eligible(active, musicAllowed = false).map { it.id }
        )
        assertEquals(setOf("music", "nav"), IslandEligibility.eligibleIds(active, musicAllowed = true))
    }
}
