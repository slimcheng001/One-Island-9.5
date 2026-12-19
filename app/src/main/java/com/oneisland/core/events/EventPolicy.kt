package com.oneisland.core.events

/** Product rules for prioritisation, lifetime and history retention. */
object EventPolicy {
    const val MINUTE_MS = 60_000L
    const val HOUR_MS = 60 * MINUTE_MS

    const val GENERAL_TTL_MS = 2 * HOUR_MS
    const val ORDER_TTL_MS = 6 * HOUR_MS
    const val ORDER_READY_TTL_MS = 12 * HOUR_MS
    const val NAVIGATION_TTL_MS = 45 * MINUTE_MS
    const val MUSIC_PLAYING_TTL_MS = 12 * HOUR_MS
    const val MUSIC_PAUSED_TTL_MS = 30 * MINUTE_MS

    const val DEDUPE_WINDOW_MS = 5_000L
    const val HISTORY_LIMIT = 250

    fun ttlFor(
        type: IslandEventType,
        progress: OrderProgress,
        playback: PlaybackStatus
    ): Long = when (type) {
        IslandEventType.DELIVERY -> when (progress) {
            OrderProgress.READY_FOR_PICKUP -> ORDER_READY_TTL_MS
            OrderProgress.CANCELLED, OrderProgress.DELIVERED -> 2 * HOUR_MS
            // Courier pickup is still active delivery tracking; keep the normal TTL.
            else -> ORDER_TTL_MS
        }
        IslandEventType.ORDER, IslandEventType.PICKUP -> when (progress) {
            OrderProgress.READY_FOR_PICKUP -> ORDER_READY_TTL_MS
            OrderProgress.CANCELLED, OrderProgress.PICKED_UP, OrderProgress.DELIVERED -> 2 * HOUR_MS
            else -> ORDER_TTL_MS
        }
        IslandEventType.NAVIGATION -> NAVIGATION_TTL_MS
        IslandEventType.MUSIC -> when (playback) {
            PlaybackStatus.PLAYING, PlaybackStatus.BUFFERING -> MUSIC_PLAYING_TTL_MS
            PlaybackStatus.PAUSED, PlaybackStatus.UNKNOWN -> MUSIC_PAUSED_TTL_MS
        }
        IslandEventType.GENERAL -> GENERAL_TTL_MS
    }

    fun ttlFor(draft: IslandEventDraft): Long =
        draft.ttlMillis ?: ttlFor(draft.type, draft.progress, draft.playbackStatus)

    fun ttlFor(event: IslandEvent): Long =
        ttlFor(event.type, event.progress, event.playbackStatus)

    /**
     * Higher number wins the compact slot. Navigation and ready-for-pickup are
     * time-sensitive; live music sits below them but above routine notifications.
     */
    fun priorityOf(
        type: IslandEventType,
        progress: OrderProgress,
        playback: PlaybackStatus
    ): Int = when (type) {
        IslandEventType.NAVIGATION -> 96
        IslandEventType.DELIVERY -> when (progress) {
            OrderProgress.CANCELLED -> 93
            OrderProgress.READY_FOR_PICKUP -> 92
            OrderProgress.DELIVERED -> 68
            // Picked up by the courier is still an in-progress delivery.
            else -> 84
        }
        IslandEventType.ORDER, IslandEventType.PICKUP -> when (progress) {
            OrderProgress.CANCELLED -> 93
            OrderProgress.READY_FOR_PICKUP -> 92
            OrderProgress.PICKED_UP -> 74
            OrderProgress.DELIVERED -> 68
            else -> 84
        }
        IslandEventType.MUSIC -> when (playback) {
            PlaybackStatus.PLAYING, PlaybackStatus.BUFFERING -> 88
            PlaybackStatus.PAUSED, PlaybackStatus.UNKNOWN -> 40
        }
        IslandEventType.GENERAL -> 32
    }

    fun priorityOf(event: IslandEvent): Int =
        priorityOf(event.type, event.progress, event.playbackStatus)

    fun isOrderType(type: IslandEventType): Boolean =
        type == IslandEventType.ORDER || type == IslandEventType.DELIVERY || type == IslandEventType.PICKUP
}
