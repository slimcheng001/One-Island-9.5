package com.oneisland.core.tasks

import java.util.UUID

/** Android-independent lifecycle model for One Island 9.5 v0.3.2. */
enum class OrderProgress(val rank: Int) {
    UNKNOWN(0), PLACED(10), CONFIRMED(20), PREPARING(30),
    READY_FOR_PICKUP(40), PICKED_UP(50), DELIVERED(60), CANCELLED(70);

    fun canReplace(current: OrderProgress): Boolean =
        this == current || (this != UNKNOWN && current != CANCELLED && rank >= current.rank)
}

enum class UserLifecycle { ACTIVE, COMPLETED, DISMISSED }

data class OrderTask(
    val id: String,
    val sourcePackage: String,
    val providerOrderId: String?,
    val title: String,
    val details: String,
    val progress: OrderProgress = OrderProgress.UNKNOWN,
    val pickupCode: String? = null,
    val lifecycle: UserLifecycle = UserLifecycle.ACTIVE,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val lifecycleChangedAtMillis: Long? = null
)

data class TaskUpdate(
    val sourcePackage: String,
    val providerOrderId: String?,
    val title: String,
    val details: String,
    val progress: OrderProgress = OrderProgress.UNKNOWN,
    val pickupCode: String? = null,
    val receivedAtMillis: Long
)

/**
 * Merge preserves known pickup codes, user lifecycle, and forward progress.
 * A delayed update cannot roll status backward.
 */
object TaskMerger {
    fun merge(existing: OrderTask?, update: TaskUpdate): OrderTask {
        if (existing == null) {
            return OrderTask(
                id = update.providerOrderId?.takeIf { it.isNotBlank() }
                    ?.let { "${update.sourcePackage}:$it" } ?: UUID.randomUUID().toString(),
                sourcePackage = update.sourcePackage,
                providerOrderId = update.providerOrderId,
                title = update.title.ifBlank { "Order" },
                details = update.details,
                progress = update.progress,
                pickupCode = update.pickupCode?.takeIf { it.isNotBlank() },
                createdAtMillis = update.receivedAtMillis,
                updatedAtMillis = update.receivedAtMillis
            )
        }

        require(existing.sourcePackage == update.sourcePackage) {
            "Cannot merge notifications from different source packages"
        }
        if (!existing.providerOrderId.isNullOrBlank() &&
            !update.providerOrderId.isNullOrBlank()) {
            require(existing.providerOrderId == update.providerOrderId) {
                "Cannot merge different provider order IDs"
            }
        }

        val stale = update.receivedAtMillis < existing.updatedAtMillis
        val progress = if (!stale && update.progress.canReplace(existing.progress)) {
            update.progress
        } else existing.progress

        return existing.copy(
            title = update.title.ifBlank { existing.title },
            details = update.details.ifBlank { existing.details },
            progress = progress,
            pickupCode = update.pickupCode?.takeIf { it.isNotBlank() } ?: existing.pickupCode,
            updatedAtMillis = maxOf(existing.updatedAtMillis, update.receivedAtMillis)
        )
    }
}

object TaskLifecycle {
    fun complete(task: OrderTask, now: Long) =
        task.copy(lifecycle = UserLifecycle.COMPLETED, lifecycleChangedAtMillis = now)

    fun dismiss(task: OrderTask, now: Long) =
        task.copy(lifecycle = UserLifecycle.DISMISSED, lifecycleChangedAtMillis = now)

    /** Reactivation is explicit user action only; notification merge never calls this. */
    fun reactivate(task: OrderTask, now: Long) =
        task.copy(lifecycle = UserLifecycle.ACTIVE, lifecycleChangedAtMillis = now)

    fun active(tasks: Iterable<OrderTask>) =
        tasks.filter { it.lifecycle == UserLifecycle.ACTIVE }
            .sortedByDescending { it.updatedAtMillis }

    fun history(tasks: Iterable<OrderTask>) =
        tasks.filter { it.lifecycle != UserLifecycle.ACTIVE }
            .sortedByDescending { it.lifecycleChangedAtMillis ?: it.updatedAtMillis }
}
