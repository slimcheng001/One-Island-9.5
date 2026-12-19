package com.oneisland.core.tasks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class TaskMergerTest {
    private fun task(
        progress: OrderProgress = OrderProgress.PREPARING,
        code: String? = "A038",
        lifecycle: UserLifecycle = UserLifecycle.ACTIVE,
        updated: Long = 100L
    ) = OrderTask(
        id = "food.app:order-1",
        sourcePackage = "food.app",
        providerOrderId = "order-1",
        title = "Food order",
        details = "Preparing",
        progress = progress,
        pickupCode = code,
        lifecycle = lifecycle,
        createdAtMillis = 50L,
        updatedAtMillis = updated
    )

    private fun update(
        progress: OrderProgress = OrderProgress.READY_FOR_PICKUP,
        code: String? = null,
        received: Long = 200L
    ) = TaskUpdate(
        sourcePackage = "food.app",
        providerOrderId = "order-1",
        title = "Food order",
        details = "Ready",
        progress = progress,
        pickupCode = code,
        receivedAtMillis = received
    )

    @Test fun laterUpdateWithoutCodePreservesPickupCode() {
        val merged = TaskMerger.merge(task(), update())
        assertEquals("A038", merged.pickupCode)
    }

    @Test fun delayedEarlierStatusCannotRegressProgress() {
        val merged = TaskMerger.merge(
            task(progress = OrderProgress.READY_FOR_PICKUP, updated = 200L),
            update(progress = OrderProgress.PREPARING, received = 150L)
        )
        assertEquals(OrderProgress.READY_FOR_PICKUP, merged.progress)
        assertEquals(200L, merged.updatedAtMillis)
    }

    @Test fun notificationDoesNotReopenCompletedTask() {
        val merged = TaskMerger.merge(
            task(lifecycle = UserLifecycle.COMPLETED),
            update()
        )
        assertEquals(UserLifecycle.COMPLETED, merged.lifecycle)
    }

    @Test fun newTaskIsCreatedFromFirstUpdate() {
        val created = TaskMerger.merge(null, update(code = "B102"))
        assertNotNull(created.id)
        assertEquals("B102", created.pickupCode)
        assertEquals(OrderProgress.READY_FOR_PICKUP, created.progress)
    }

    @Test fun activeAndHistoryAreSeparated() {
        val active = task()
        val history = TaskLifecycle.complete(task(), 300L)
        assertEquals(listOf(active), TaskLifecycle.active(listOf(active, history)))
        assertEquals(listOf(history), TaskLifecycle.history(listOf(active, history)))
    }
}
