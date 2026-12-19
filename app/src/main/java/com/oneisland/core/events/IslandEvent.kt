package com.oneisland.core.events

/**
 * Unified event model for One Island.
 *
 * Every notification, order, navigation update and media session becomes an
 * [IslandEvent]. The model is deliberately Android-free so merge, ordering,
 * deduplication and expiry rules can be exercised by fast JVM unit tests.
 */
enum class IslandEventType(val label: String) {
    ORDER("订单"),
    DELIVERY("外卖"),
    PICKUP("取餐"),
    MUSIC("音乐"),
    NAVIGATION("导航"),
    GENERAL("通知")
}

/** Forward-only progress for order-like events. Ranks never decrease on merge. */
enum class OrderProgress(val rank: Int) {
    UNKNOWN(0),
    PLACED(10),
    CONFIRMED(20),
    PREPARING(30),
    READY_FOR_PICKUP(40),
    PICKED_UP(50),
    DELIVERED(60),
    CANCELLED(70);

    fun canReplace(current: OrderProgress): Boolean =
        this == current || (this != UNKNOWN && current != CANCELLED && rank >= current.rank)

    val isTerminal: Boolean
        get() = this == PICKED_UP || this == DELIVERED || this == CANCELLED

    val isOrderLike: Boolean
        get() = this == PLACED || this == CONFIRMED || this == PREPARING ||
            this == READY_FOR_PICKUP || this == PICKED_UP || this == DELIVERED
}

/**
 * "Picked up" ends a pickup order, but for delivery it means the courier collected the
 * food and delivery tracking is still in progress. Only delivered/cancelled end a
 * delivery activity.
 */
fun OrderProgress.isTerminalFor(type: IslandEventType): Boolean = when (type) {
    IslandEventType.DELIVERY -> this == OrderProgress.DELIVERED || this == OrderProgress.CANCELLED
    IslandEventType.ORDER, IslandEventType.PICKUP -> isTerminal
    else -> isTerminal
}

enum class UserLifecycle { ACTIVE, COMPLETED, DISMISSED }

/** Why an event left the active island. */
enum class CloseReason {
    COMPLETED,
    DISMISSED,
    EXPIRED,
    NOTIFICATION_REMOVED
}

enum class PlaybackStatus(val label: String) {
    PLAYING("播放中"),
    PAUSED("已暂停"),
    BUFFERING("缓冲中"),
    UNKNOWN("未知")
}

enum class MediaAction { PLAY, PAUSE, NEXT, PREVIOUS }

/** Persisted, user-visible event. All text comes from the source; nothing is invented. */
data class IslandEvent(
    val id: String,
    val identityKey: String,
    val type: IslandEventType,
    val sourcePackage: String,
    val sourceLabel: String,
    val title: String,
    val body: String,
    val progress: OrderProgress = OrderProgress.UNKNOWN,
    val pickupCode: String? = null,
    val providerOrderId: String? = null,
    val destination: String? = null,
    val navigationInstruction: String? = null,
    val navigationDistance: String? = null,
    val navigationEta: String? = null,
    val trackTitle: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val playbackStatus: PlaybackStatus = PlaybackStatus.UNKNOWN,
    val mediaActions: Set<MediaAction> = emptySet(),
    val mediaSessionKey: String? = null,
    val artworkPath: String? = null,
    val notificationKey: String? = null,
    val priority: Int = 0,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val expiresAtMillis: Long? = null,
    val lifecycle: UserLifecycle = UserLifecycle.ACTIVE,
    val closeReason: CloseReason? = null,
    val lifecycleChangedAtMillis: Long? = null
) {
    val isActive: Boolean get() = lifecycle == UserLifecycle.ACTIVE

    val typeLabel: String get() = type.label

    /** Primary line for the compact island. Always real source data or an honest label. */
    val displayTitle: String
        get() = when (type) {
            IslandEventType.MUSIC -> trackTitle?.takeIf { it.isNotBlank() } ?: title
            IslandEventType.NAVIGATION -> navigationInstruction?.takeIf { it.isNotBlank() }
                ?: destination?.takeIf { it.isNotBlank() } ?: title
            else -> title
        }

    /** Source note shown under the compact title. */
    val displaySubtitle: String
        get() = when (type) {
            IslandEventType.MUSIC -> listOfNotNull(artist, album).filter { it.isNotBlank() }.joinToString(" · ")
            IslandEventType.NAVIGATION -> listOfNotNull(navigationDistance, navigationEta)
                .filter { it.isNotBlank() }.joinToString(" · ")
            IslandEventType.ORDER, IslandEventType.DELIVERY, IslandEventType.PICKUP ->
                pickupCode?.let { "取餐码 $it" } ?: statusLabel(progress)
            IslandEventType.GENERAL -> body.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
        }

    companion object {
        fun statusLabel(progress: OrderProgress): String = when (progress) {
            OrderProgress.UNKNOWN -> "状态更新中"
            OrderProgress.PLACED -> "已下单"
            OrderProgress.CONFIRMED -> "商家已接单"
            OrderProgress.PREPARING -> "制作中"
            OrderProgress.READY_FOR_PICKUP -> "可取餐"
            OrderProgress.PICKED_UP -> "已取餐"
            OrderProgress.DELIVERED -> "已送达"
            OrderProgress.CANCELLED -> "已取消"
        }
    }
}

/**
 * Incoming change for an event. Blank/null optional fields mean "no new value";
 * media fields are replaced wholesale because a media session callback is a
 * complete snapshot of the current track.
 */
data class IslandEventDraft(
    val identityKey: String,
    val type: IslandEventType,
    val sourcePackage: String,
    val sourceLabel: String = "",
    val title: String,
    val body: String = "",
    val progress: OrderProgress = OrderProgress.UNKNOWN,
    val pickupCode: String? = null,
    val providerOrderId: String? = null,
    val destination: String? = null,
    val navigationInstruction: String? = null,
    val navigationDistance: String? = null,
    val navigationEta: String? = null,
    val trackTitle: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val playbackStatus: PlaybackStatus = PlaybackStatus.UNKNOWN,
    val mediaActions: Set<MediaAction> = emptySet(),
    val mediaSessionKey: String? = null,
    val artworkPath: String? = null,
    val notificationKey: String? = null,
    val receivedAtMillis: Long,
    val nowMillis: Long = receivedAtMillis,
    /** Overrides [EventPolicy.ttlFor] when a source has a known shorter lifetime. */
    val ttlMillis: Long? = null
)
