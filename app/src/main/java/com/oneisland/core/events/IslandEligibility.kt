package com.oneisland.core.events

/**
 * Pure policy for what belongs in the self-drawn One UI 9.5-style island.
 *
 * A dynamic island is for glanceable, still-active things: navigation, an order or delivery
 * in progress, a ready pickup code and live media. Ordinary chats/alerts are deliberately
 * excluded (they stay as the source app's normal notifications; they are never copied into
 * the island). A finished pickup/delivery/cancelled order must disappear immediately.
 */
object IslandEligibility {
    fun isEligible(event: IslandEvent): Boolean {
        if (event.lifecycle != UserLifecycle.ACTIVE) return false
        return when (event.type) {
            IslandEventType.NAVIGATION -> true
            IslandEventType.ORDER, IslandEventType.DELIVERY, IslandEventType.PICKUP ->
                !event.progress.isTerminalFor(event.type)
            IslandEventType.MUSIC -> true
            IslandEventType.GENERAL -> false
        }
    }

    /**
     * Active, island-worthy events in presentation order: highest priority first, then most
     * recently updated. [musicAllowed] mirrors the media-session setting so a disabled media
     * monitor can never leave a stale music pill on screen.
     */
    fun eligible(active: List<IslandEvent>, musicAllowed: Boolean): List<IslandEvent> =
        active.filter { isEligible(it) && (musicAllowed || it.type != IslandEventType.MUSIC) }
            .sortedWith(
                compareByDescending<IslandEvent> { it.priority }
                    .thenByDescending { it.updatedAtMillis }
                    .thenBy { it.id }
            )

    fun eligibleIds(active: List<IslandEvent>, musicAllowed: Boolean): Set<String> =
        eligible(active, musicAllowed).mapTo(mutableSetOf()) { it.id }
}
