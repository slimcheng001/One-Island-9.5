package com.oneisland.core.events

/**
 * Pure event rules: identity/deduplication, forward-only merge, lifecycle,
 * expiry, history pruning and ordering. Side effects live in EventRepository.
 */
object EventMerger {
    data class UpsertResult(
        val events: List<IslandEvent>,
        val event: IslandEvent,
        val created: Boolean
    )

    data class CloseResult(
        val events: List<IslandEvent>,
        val closedIds: Set<String>
    )

    fun upsert(
        events: List<IslandEvent>,
        draft: IslandEventDraft,
        dedupeWindowMillis: Long = EventPolicy.DEDUPE_WINDOW_MS
    ): UpsertResult {
        val index = findIndex(events, draft, dedupeWindowMillis)
        val existing = events.getOrNull(index)
        val merged = if (existing == null) create(draft) else merge(existing, draft)
        if (existing == null) {
            return UpsertResult(events + merged, merged, created = true)
        }
        if (existing == merged) {
            return UpsertResult(events, existing, created = false)
        }
        val updated = events.toMutableList()
        updated[index] = merged
        return UpsertResult(updated, merged, created = false)
    }

    private fun findIndex(
        events: List<IslandEvent>,
        draft: IslandEventDraft,
        dedupeWindowMillis: Long
    ): Int {
        if (draft.identityKey.isBlank()) return -1
        // 1. Stable id or identity (order id / notification key / media session key).
        var index = events.indexOfFirst { it.id == draft.identityKey }
        if (index >= 0) return index
        index = events.indexOfFirst { it.identityKey == draft.identityKey }
        if (index >= 0) return index

        // 2. Same provider order id from a different notification key.
        val providerOrderId = draft.providerOrderId?.trim().orEmpty()
        if (providerOrderId.isNotEmpty() && EventPolicy.isOrderType(draft.type)) {
            index = events.indexOfFirst {
                EventPolicy.isOrderType(it.type) &&
                    it.sourcePackage == draft.sourcePackage &&
                    it.providerOrderId == providerOrderId
            }
            if (index >= 0) return index
        }

        // 3. A notification update whose key was already linked to an event.
        // Never merge two events that carry conflicting known order ids.
        val notificationKey = draft.notificationKey?.trim().orEmpty()
        if (notificationKey.isNotEmpty()) {
            index = events.indexOfFirst {
                it.sourcePackage == draft.sourcePackage &&
                    it.notificationKey == notificationKey &&
                    (it.providerOrderId.isNullOrBlank() || providerOrderId.isBlank() ||
                        it.providerOrderId == providerOrderId)
            }
            if (index >= 0) return index
        }

        // 4. Two notification keys carrying identical general text in a short window.
        if (draft.type == IslandEventType.GENERAL) {
            val fingerprint = fingerprint(draft)
            index = events.indexOfFirst { event ->
                event.isActive &&
                    event.type == IslandEventType.GENERAL &&
                    fingerprint(event) == fingerprint &&
                    draft.nowMillis >= event.updatedAtMillis &&
                    draft.nowMillis - event.updatedAtMillis <= dedupeWindowMillis
            }
            if (index >= 0) return index
        }
        return -1
    }

    private fun create(draft: IslandEventDraft): IslandEvent {
        val type = draft.type
        val isMusic = type == IslandEventType.MUSIC
        val title = when {
            isMusic -> draft.trackTitle?.trim().takeUnless { it.isNullOrEmpty() }
                ?: draft.title.trim().ifBlank { draft.sourceLabel.ifBlank { draft.sourcePackage } }
            else -> draft.title.trim().ifBlank {
                draft.sourceLabel.ifBlank { draft.sourcePackage.substringAfterLast('.').ifBlank { "通知" } }
            }
        }
        val progress = if (EventPolicy.isOrderType(type)) draft.progress else OrderProgress.UNKNOWN
        val playback = if (isMusic) draft.playbackStatus else PlaybackStatus.UNKNOWN
        return IslandEvent(
            id = draft.identityKey,
            identityKey = draft.identityKey,
            type = type,
            sourcePackage = draft.sourcePackage,
            sourceLabel = draft.sourceLabel.trim().ifBlank { draft.sourcePackage.substringAfterLast('.').ifBlank { draft.sourcePackage } },
            title = title,
            body = draft.body.trim(),
            progress = progress,
            pickupCode = draft.pickupCode?.trim()?.takeIf { it.isNotEmpty() },
            providerOrderId = draft.providerOrderId?.trim()?.takeIf { it.isNotEmpty() },
            destination = draft.destination?.trim()?.takeIf { it.isNotEmpty() },
            navigationInstruction = draft.navigationInstruction?.trim()?.takeIf { it.isNotEmpty() },
            navigationDistance = draft.navigationDistance?.trim()?.takeIf { it.isNotEmpty() },
            navigationEta = draft.navigationEta?.trim()?.takeIf { it.isNotEmpty() },
            trackTitle = if (isMusic) draft.trackTitle?.trim()?.takeIf { it.isNotEmpty() } else null,
            artist = if (isMusic) draft.artist?.trim()?.takeIf { it.isNotEmpty() } else null,
            album = if (isMusic) draft.album?.trim()?.takeIf { it.isNotEmpty() } else null,
            playbackStatus = playback,
            mediaActions = if (isMusic) draft.mediaActions else emptySet(),
            mediaSessionKey = if (isMusic) draft.mediaSessionKey else null,
            artworkPath = if (isMusic) draft.artworkPath?.takeIf { it.isNotBlank() } else null,
            notificationKey = draft.notificationKey?.trim()?.takeIf { it.isNotEmpty() },
            priority = EventPolicy.priorityOf(type, progress, playback),
            createdAtMillis = draft.receivedAtMillis,
            updatedAtMillis = draft.receivedAtMillis,
            expiresAtMillis = draft.nowMillis + EventPolicy.ttlFor(draft)
        )
    }

    private fun merge(existing: IslandEvent, draft: IslandEventDraft): IslandEvent {
        // A delayed notification must never overwrite newer data or roll progress back.
        if (draft.receivedAtMillis < existing.updatedAtMillis) return existing

        val type = resolveType(existing.type, draft.type)
        val isMusic = type == IslandEventType.MUSIC
        val isOrder = EventPolicy.isOrderType(type)

        val progress = if (isOrder) {
            if (draft.progress.canReplace(existing.progress)) draft.progress else existing.progress
        } else {
            existing.progress
        }
        val trackTitle = if (isMusic) {
            draft.trackTitle?.trim()?.takeIf { it.isNotEmpty() }
                ?: draft.title.trim().takeIf { it.isNotEmpty() }
                ?: existing.trackTitle
        } else {
            existing.trackTitle
        }
        val artist = if (isMusic) draft.artist?.trim()?.takeIf { it.isNotEmpty() } else existing.artist
        val album = if (isMusic) draft.album?.trim()?.takeIf { it.isNotEmpty() } else existing.album
        val playback = if (isMusic) draft.playbackStatus else existing.playbackStatus
        val sameTrack = existing.trackTitle == trackTitle && existing.artist == artist
        val artworkPath = if (isMusic) {
            val newArtwork = draft.artworkPath?.takeIf { it.isNotBlank() }
            when {
                newArtwork != null -> newArtwork
                sameTrack -> existing.artworkPath
                else -> null
            }
        } else {
            existing.artworkPath
        }
        val title = when {
            isMusic -> trackTitle ?: existing.title
            draft.title.isNotBlank() -> draft.title.trim()
            else -> existing.title
        }
        val ttl = draft.ttlMillis ?: EventPolicy.ttlFor(type, progress, playback)
        // Automatic expiry is reversible: a fresh real update (for example a paused
        // media session resuming after its 30-minute pause TTL) brings the card
        // back. User-completed/dismissed events are never reopened by a merge.
        val reviveExpired = existing.lifecycle != UserLifecycle.ACTIVE &&
            existing.closeReason == CloseReason.EXPIRED
        return existing.copy(
            type = type,
            sourceLabel = draft.sourceLabel.trim().ifBlank { existing.sourceLabel },
            title = title,
            body = draft.body.trim().ifBlank { existing.body },
            progress = progress,
            pickupCode = draft.pickupCode?.trim()?.takeIf { it.isNotEmpty() } ?: existing.pickupCode,
            providerOrderId = draft.providerOrderId?.trim()?.takeIf { it.isNotEmpty() } ?: existing.providerOrderId,
            destination = draft.destination?.trim()?.takeIf { it.isNotEmpty() } ?: existing.destination,
            navigationInstruction = draft.navigationInstruction?.trim()?.takeIf { it.isNotEmpty() }
                ?: existing.navigationInstruction,
            navigationDistance = draft.navigationDistance?.trim()?.takeIf { it.isNotEmpty() }
                ?: existing.navigationDistance,
            navigationEta = draft.navigationEta?.trim()?.takeIf { it.isNotEmpty() } ?: existing.navigationEta,
            trackTitle = trackTitle,
            artist = if (isMusic) artist else existing.artist,
            album = if (isMusic) album else existing.album,
            playbackStatus = playback,
            mediaActions = if (isMusic) draft.mediaActions else existing.mediaActions,
            mediaSessionKey = if (isMusic) {
                draft.mediaSessionKey?.takeIf { it.isNotBlank() } ?: existing.mediaSessionKey
            } else {
                existing.mediaSessionKey
            },
            artworkPath = artworkPath,
            notificationKey = draft.notificationKey?.trim()?.takeIf { it.isNotEmpty() } ?: existing.notificationKey,
            priority = EventPolicy.priorityOf(type, progress, playback),
            updatedAtMillis = maxOf(existing.updatedAtMillis, draft.receivedAtMillis),
            expiresAtMillis = draft.nowMillis + ttl,
            lifecycle = if (reviveExpired) UserLifecycle.ACTIVE else existing.lifecycle,
            closeReason = if (reviveExpired) null else existing.closeReason,
            lifecycleChangedAtMillis = if (reviveExpired) null else existing.lifecycleChangedAtMillis
        )
    }

    private fun resolveType(existing: IslandEventType, incoming: IslandEventType): IslandEventType = when {
        incoming == IslandEventType.MUSIC || existing == IslandEventType.MUSIC -> incoming
        existing == IslandEventType.GENERAL -> incoming
        incoming == IslandEventType.GENERAL -> existing
        else -> incoming
    }

    /** A notification update that is not itself an order must not disconnect a known order. */
    fun fingerprint(draft: IslandEventDraft): String =
        "${draft.type}|${draft.sourcePackage}|${draft.title.trim()}|${draft.body.trim()}|" +
            "${draft.pickupCode.orEmpty()}|${draft.progress.name}"

    fun fingerprint(event: IslandEvent): String =
        "${event.type}|${event.sourcePackage}|${event.title.trim()}|${event.body.trim()}|" +
            "${event.pickupCode.orEmpty()}|${event.progress.name}"

    /** Close events whose owning notification was removed from the shade. */
    fun closeByNotification(
        events: List<IslandEvent>,
        sourcePackage: String,
        notificationKey: String,
        nowMillis: Long
    ): CloseResult {
        if (notificationKey.isBlank()) return CloseResult(events, emptySet())
        val closed = mutableSetOf<String>()
        val updated = events.map { event ->
            if (!event.isActive || event.type == IslandEventType.MUSIC) return@map event
            if (event.sourcePackage != sourcePackage || event.notificationKey != notificationKey) return@map event
            val next = when (event.type) {
                IslandEventType.ORDER, IslandEventType.DELIVERY, IslandEventType.PICKUP -> when {
                    // For delivery, "picked up" means the courier has the food; the
                    // delivery is still ongoing and stays visible like an unfinished order.
                    event.type == IslandEventType.DELIVERY && event.progress == OrderProgress.PICKED_UP -> event
                    event.progress == OrderProgress.PICKED_UP || event.progress == OrderProgress.DELIVERED ->
                        event.closed(UserLifecycle.COMPLETED, CloseReason.COMPLETED, nowMillis)
                    event.progress == OrderProgress.CANCELLED ->
                        event.closed(UserLifecycle.DISMISSED, CloseReason.NOTIFICATION_REMOVED, nowMillis)
                    // Keep an unfinished order/code visible until it expires or the user closes it.
                    else -> event
                }
                IslandEventType.NAVIGATION, IslandEventType.GENERAL ->
                    event.closed(UserLifecycle.DISMISSED, CloseReason.NOTIFICATION_REMOVED, nowMillis)
                IslandEventType.MUSIC -> event
            }
            if (next !== event) closed += event.id
            next
        }
        return CloseResult(if (closed.isEmpty()) events else updated, closed)
    }

    /** Move active events past their expiry into history. */
    fun expire(events: List<IslandEvent>, nowMillis: Long): List<IslandEvent> {
        if (events.none { it.isActive && it.expiresAtMillis != null && it.expiresAtMillis <= nowMillis }) return events
        return events.map { event ->
            if (event.isActive && event.expiresAtMillis != null && event.expiresAtMillis <= nowMillis) {
                event.closed(UserLifecycle.DISMISSED, CloseReason.EXPIRED, nowMillis)
            } else {
                event
            }
        }
    }

    /** Remove live music cards whose media session is no longer present. */
    fun retainMusic(events: List<IslandEvent>, activeMusicIds: Set<String>): List<IslandEvent> {
        if (events.none { it.type == IslandEventType.MUSIC && it.id !in activeMusicIds }) return events
        return events.filter { it.type != IslandEventType.MUSIC || it.id in activeMusicIds }
    }

    fun pruneHistory(events: List<IslandEvent>, limit: Int = EventPolicy.HISTORY_LIMIT): List<IslandEvent> {
        val active = events.filter { it.isActive }
        val closed = events.filterNot { it.isActive }
            .sortedWith(
                compareByDescending<IslandEvent> { it.lifecycleChangedAtMillis ?: it.updatedAtMillis }
                    .thenByDescending { it.updatedAtMillis }
            )
        if (closed.size <= limit) return events
        return active + closed.take(limit)
    }

    fun sortActive(events: List<IslandEvent>): List<IslandEvent> =
        events.filter { it.isActive }
            .sortedWith(
                compareByDescending<IslandEvent> { EventPolicy.priorityOf(it) }
                    .thenByDescending { it.updatedAtMillis }
                    .thenBy { it.id }
            )

    fun sortHistory(events: List<IslandEvent>): List<IslandEvent> =
        events.filterNot { it.isActive }
            .sortedWith(
                compareByDescending<IslandEvent> { it.lifecycleChangedAtMillis ?: it.updatedAtMillis }
                    .thenByDescending { it.updatedAtMillis }
            )

    fun complete(events: List<IslandEvent>, id: String, nowMillis: Long): List<IslandEvent> {
        val target = events.firstOrNull { it.id == id && it.isActive } ?: return events
        return events.map { if (it.id == id) it.closed(UserLifecycle.COMPLETED, CloseReason.COMPLETED, nowMillis) else it }
    }

    fun dismiss(events: List<IslandEvent>, id: String, nowMillis: Long): List<IslandEvent> {
        val target = events.firstOrNull { it.id == id && it.isActive } ?: return events
        return events.map { if (it.id == id) it.closed(UserLifecycle.DISMISSED, CloseReason.DISMISSED, nowMillis) else it }
    }

    /** Explicit user restore. Refreshes expiry so a restored event does not vanish immediately. */
    fun restore(events: List<IslandEvent>, id: String, nowMillis: Long): List<IslandEvent> {
        val target = events.firstOrNull { it.id == id } ?: return events
        if (target.isActive) return events
        val restored = target.copy(
            lifecycle = UserLifecycle.ACTIVE,
            closeReason = null,
            lifecycleChangedAtMillis = nowMillis,
            updatedAtMillis = maxOf(target.updatedAtMillis, nowMillis),
            expiresAtMillis = nowMillis + EventPolicy.ttlFor(target),
            priority = EventPolicy.priorityOf(target)
        )
        return events.map { if (it.id == id) restored else it }
    }

    private fun IslandEvent.closed(lifecycle: UserLifecycle, reason: CloseReason, nowMillis: Long): IslandEvent =
        copy(lifecycle = lifecycle, closeReason = reason, lifecycleChangedAtMillis = nowMillis)
}
