package com.oneisland.core.events

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class EventMergerTest {
    private fun orderDraft(
        identity: String = "order:food.app:order-1",
        key: String? = "notif-key-1",
        progress: OrderProgress = OrderProgress.PREPARING,
        pickup: String? = null,
        providerId: String? = "order-1",
        title: String = "Food order",
        body: String = "Preparing",
        type: IslandEventType = IslandEventType.ORDER,
        received: Long = 1_000L,
        now: Long = 1_000L,
        source: String = "food.app"
    ) = IslandEventDraft(
        identityKey = identity,
        type = type,
        sourcePackage = source,
        sourceLabel = "Food App",
        title = title,
        body = body,
        progress = progress,
        pickupCode = pickup,
        providerOrderId = providerId,
        notificationKey = key,
        receivedAtMillis = received,
        nowMillis = now
    )

    private fun generalDraft(
        identity: String,
        key: String,
        title: String = "Hello",
        body: String = "World",
        received: Long,
        now: Long = received,
        source: String = "chat.app"
    ) = IslandEventDraft(
        identityKey = identity,
        type = IslandEventType.GENERAL,
        sourcePackage = source,
        sourceLabel = "Chat",
        title = title,
        body = body,
        notificationKey = key,
        receivedAtMillis = received,
        nowMillis = now
    )

    private fun musicDraft(
        identity: String = "media:music.app:token",
        track: String = "Song A",
        artist: String = "Artist A",
        art: String? = "/art/a.jpg",
        status: PlaybackStatus = PlaybackStatus.PLAYING,
        actions: Set<MediaAction> = setOf(MediaAction.PAUSE, MediaAction.NEXT),
        received: Long = 1_000L,
        now: Long = received
    ) = IslandEventDraft(
        identityKey = identity,
        type = IslandEventType.MUSIC,
        sourcePackage = "music.app",
        sourceLabel = "Music",
        title = track,
        body = "",
        trackTitle = track,
        artist = artist,
        album = "Album",
        playbackStatus = status,
        mediaActions = actions,
        mediaSessionKey = identity,
        artworkPath = art,
        receivedAtMillis = received,
        nowMillis = now
    )

    @Test
    fun firstOrderDraftCreatesEventWithPolicyExpiry() {
        val result = EventMerger.upsert(
            emptyList(),
            orderDraft(pickup = "A038", progress = OrderProgress.READY_FOR_PICKUP)
        )
        assertTrue(result.created)
        assertEquals("order:food.app:order-1", result.event.id)
        assertEquals(IslandEventType.ORDER, result.event.type)
        assertEquals("A038", result.event.pickupCode)
        assertEquals(OrderProgress.READY_FOR_PICKUP, result.event.progress)
        assertEquals(EventPolicy.ORDER_READY_TTL_MS, result.event.expiresAtMillis!! - 1_000L)
        assertEquals(92, result.event.priority)
    }

    @Test
    fun laterOrderUpdatePreservesPickupCodeAndMovesProgressForward() {
        val first = EventMerger.upsert(
            emptyList(),
            orderDraft(pickup = "A038", progress = OrderProgress.READY_FOR_PICKUP)
        )
        val second = EventMerger.upsert(
            first.events,
            orderDraft(pickup = null, progress = OrderProgress.PICKED_UP, body = "Picked up", received = 2_000L, now = 2_000L)
        )
        assertFalse(second.created)
        assertEquals(1, second.events.size)
        assertEquals(OrderProgress.PICKED_UP, second.event.progress)
        assertEquals("A038", second.event.pickupCode)
        assertEquals("Picked up", second.event.body)
        assertEquals(2_000L, second.event.updatedAtMillis)
    }

    @Test
    fun delayedEarlierUpdateCannotRegressProgressOrTimestamp() {
        val first = EventMerger.upsert(
            emptyList(),
            orderDraft(pickup = "A038", progress = OrderProgress.READY_FOR_PICKUP, received = 2_000L, now = 2_000L)
        )
        val delayed = EventMerger.upsert(
            first.events,
            orderDraft(progress = OrderProgress.PREPARING, received = 1_500L, now = 3_000L)
        )
        assertEquals(OrderProgress.READY_FOR_PICKUP, delayed.event.progress)
        assertEquals(2_000L, delayed.event.updatedAtMillis)
        assertEquals("A038", delayed.event.pickupCode)
        assertSame(first.events, delayed.events)
    }

    @Test
    fun notificationMergeNeverReopensCompletedTask() {
        val created = EventMerger.upsert(emptyList(), orderDraft(pickup = "A038", progress = OrderProgress.READY_FOR_PICKUP))
        val completed = EventMerger.complete(created.events, created.event.id, 3_000L)
        val updated = EventMerger.upsert(
            completed,
            orderDraft(pickup = "B999", progress = OrderProgress.PICKED_UP, body = "Picked up", received = 4_000L, now = 4_000L)
        )
        assertEquals(UserLifecycle.COMPLETED, updated.event.lifecycle)
        assertEquals(CloseReason.COMPLETED, updated.event.closeReason)
        assertEquals(OrderProgress.PICKED_UP, updated.event.progress)
        assertEquals("B999", updated.event.pickupCode)
    }

    @Test
    fun differentProviderOrderIdsStaySeparate() {
        val first = EventMerger.upsert(emptyList(), orderDraft(providerId = "order-1", identity = "order:food.app:order-1"))
        val second = EventMerger.upsert(
            first.events,
            orderDraft(providerId = "order-2", identity = "order:food.app:order-2", body = "Another order")
        )
        assertEquals(2, second.events.size)
        assertEquals(2, second.events.map { it.providerOrderId }.toSet().size)
    }

    @Test
    fun sameProviderOrderIdMergesAcrossDifferentNotificationKeys() {
        val first = EventMerger.upsert(
            emptyList(),
            orderDraft(identity = "notif:food.app:key-a", key = "key-a", providerId = "42", progress = OrderProgress.PLACED)
        )
        val second = EventMerger.upsert(
            first.events,
            orderDraft(identity = "order:food.app:42", key = "key-b", providerId = "42", progress = OrderProgress.PREPARING, received = 2_000L, now = 2_000L)
        )
        assertEquals(1, second.events.size)
        assertEquals("42", second.event.providerOrderId)
        assertEquals(OrderProgress.PREPARING, second.event.progress)
    }

    @Test
    fun notificationKeyLinksEventWhenProviderIdIsDiscoveredLater() {
        val first = EventMerger.upsert(
            engineEvents(),
            orderDraft(identity = "notif:food.app:key-a", key = "key-a", providerId = null, progress = OrderProgress.PLACED)
        )
        val second = EventMerger.upsert(
            first.events,
            orderDraft(identity = "order:food.app:99", key = "key-a", providerId = "99", progress = OrderProgress.CONFIRMED, received = 2_000L, now = 2_000L)
        )
        assertEquals(1, second.events.size)
        assertEquals("99", second.event.providerOrderId)
        assertEquals("notif:food.app:key-a", second.event.id)
        assertEquals(OrderProgress.CONFIRMED, second.event.progress)
    }

    private fun engineEvents() = emptyList<IslandEvent>()

    @Test
    fun identicalGeneralNotificationsFromTwoKeysDedupeWithinWindow() {
        val first = EventMerger.upsert(
            emptyList(),
            generalDraft("notif:chat.app:key-a", "key-a", received = 10_000L)
        )
        val second = EventMerger.upsert(
            first.events,
            generalDraft("notif:chat.app:key-b", "key-b", received = 13_000L)
        )
        assertEquals(1, second.events.size)
        assertEquals(13_000L, second.event.updatedAtMillis)
        assertEquals("notif:chat.app:key-a", second.event.id)
    }

    @Test
    fun identicalGeneralTextOutsideWindowCreatesNewEvent() {
        val first = EventMerger.upsert(
            emptyList(),
            generalDraft("notif:chat.app:key-a", "key-a", received = 10_000L)
        )
        val later = EventMerger.upsert(
            first.events,
            generalDraft("notif:chat.app:key-b", "key-b", received = 20_000L)
        )
        assertEquals(2, later.events.size)
        assertTrue(later.created)
    }

    @Test
    fun differentGeneralTextIsNeverDeduped() {
        val first = EventMerger.upsert(
            emptyList(),
            generalDraft("notif:chat.app:key-a", "key-a", received = 10_000L)
        )
        val second = EventMerger.upsert(
            first.events,
            generalDraft("notif:chat.app:key-b", "key-b", body = "Different", received = 11_000L)
        )
        assertEquals(2, second.events.size)
    }

    @Test
    fun orderNotificationsWithoutProviderIdAreNotFingerprintDeduped() {
        val first = EventMerger.upsert(
            emptyList(),
            orderDraft(identity = "notif:food.app:key-a", key = "key-a", providerId = null, pickup = null, progress = OrderProgress.UNKNOWN)
        )
        val second = EventMerger.upsert(
            first.events,
            orderDraft(identity = "notif:food.app:key-b", key = "key-b", providerId = null, pickup = null, progress = OrderProgress.UNKNOWN, received = 1_500L, now = 1_500L)
        )
        assertEquals(2, second.events.size)
    }

    @Test
    fun removingGeneralAndNavigationNotificationsClosesThemIntoHistory() {
        val general = EventMerger.upsert(
            emptyList(),
            generalDraft("notif:chat.app:key-a", "key-a", received = 1_000L)
        )
        val nav = EventMerger.upsert(
            general.events,
            orderDraft(identity = "notif:maps.app:nav-1", key = "nav-1", providerId = null, type = IslandEventType.NAVIGATION, source = "maps.app", progress = OrderProgress.UNKNOWN)
        )
        val generalClosed = EventMerger.closeByNotification(nav.events, "chat.app", "key-a", 2_000L)
        assertEquals(1, generalClosed.closedIds.size)
        val generalEvent = generalClosed.events.first { it.sourcePackage == "chat.app" }
        assertEquals(UserLifecycle.DISMISSED, generalEvent.lifecycle)
        assertEquals(CloseReason.NOTIFICATION_REMOVED, generalEvent.closeReason)
        assertEquals(2_000L, generalEvent.lifecycleChangedAtMillis)

        val navClosed = EventMerger.closeByNotification(generalClosed.events, "maps.app", "nav-1", 3_000L)
        assertEquals(setOf("notif:maps.app:nav-1"), navClosed.closedIds)
        val navEvent = navClosed.events.first { it.sourcePackage == "maps.app" }
        assertEquals(UserLifecycle.DISMISSED, navEvent.lifecycle)
        assertEquals(CloseReason.NOTIFICATION_REMOVED, navEvent.closeReason)
    }

    @Test
    fun unfinishedOrderAndPickupCodeSurviveNotificationRemoval() {
        val created = EventMerger.upsert(
            emptyList(),
            orderDraft(pickup = "A038", progress = OrderProgress.READY_FOR_PICKUP)
        )
        val removed = EventMerger.closeByNotification(created.events, "food.app", "notif-key-1", 5_000L)
        assertTrue(removed.closedIds.isEmpty())
        assertEquals(UserLifecycle.ACTIVE, removed.events.single().lifecycle)
        assertEquals("A038", removed.events.single().pickupCode)
    }

    @Test
    fun pickedUpOrderClosesAsCompletedWhenNotificationIsRemoved() {
        val first = EventMerger.upsert(emptyList(), orderDraft(progress = OrderProgress.READY_FOR_PICKUP, pickup = "A038"))
        val pickedUp = EventMerger.upsert(
            first.events,
            orderDraft(progress = OrderProgress.PICKED_UP, received = 2_000L, now = 2_000L)
        )
        val removed = EventMerger.closeByNotification(pickedUp.events, "food.app", "notif-key-1", 5_000L)
        assertEquals(setOf("order:food.app:order-1"), removed.closedIds)
        val event = removed.events.single()
        assertEquals(UserLifecycle.COMPLETED, event.lifecycle)
        assertEquals(CloseReason.COMPLETED, event.closeReason)
        assertEquals("A038", event.pickupCode)
    }

    @Test
    fun expiryMovesActiveEventsToHistoryWithReason() {
        val created = EventMerger.upsert(
            emptyList(),
            generalDraft("notif:chat.app:key-a", "key-a", received = 1_000L, now = 1_000L)
        )
        val expiresAt = created.event.expiresAtMillis!!
        assertEquals(1_000L + EventPolicy.GENERAL_TTL_MS, expiresAt)
        val expired = EventMerger.expire(created.events, expiresAt)
        val event = expired.single()
        assertEquals(UserLifecycle.DISMISSED, event.lifecycle)
        assertEquals(CloseReason.EXPIRED, event.closeReason)
        assertEquals(expiresAt, event.lifecycleChangedAtMillis)
        assertTrue(EventMerger.sortActive(expired).isEmpty())
        assertEquals(1, EventMerger.sortHistory(expired).size)
    }

    @Test
    fun activeEventsSortByPriorityThenRecency() {
        var events = emptyList<IslandEvent>()
        events = EventMerger.upsert(events, generalDraft("notif:chat.app:g", "g", received = 1_000L)).events
        events = EventMerger.upsert(
            events,
            orderDraft(identity = "order:food.app:1", key = "o1", providerId = "1", progress = OrderProgress.PREPARING, received = 2_000L, now = 2_000L)
        ).events
        events = EventMerger.upsert(events, musicDraft(received = 3_000L, now = 3_000L)).events
        events = EventMerger.upsert(
            events,
            orderDraft(identity = "notif:maps.app:nav", key = "nav", providerId = null, type = IslandEventType.NAVIGATION, source = "maps.app", received = 4_000L, now = 4_000L)
        ).events
        events = EventMerger.upsert(
            events,
            orderDraft(identity = "order:food.app:2", key = "o2", providerId = "2", progress = OrderProgress.READY_FOR_PICKUP, pickup = "B12", received = 5_000L, now = 5_000L)
        ).events
        val sorted = EventMerger.sortActive(events)
        assertEquals(
            listOf(IslandEventType.NAVIGATION, IslandEventType.ORDER, IslandEventType.MUSIC, IslandEventType.ORDER, IslandEventType.GENERAL),
            sorted.map { it.type }
        )
        assertEquals("B12", sorted[1].pickupCode)
    }

    @Test
    fun musicTrackChangeReplacesMediaFieldsAndClearsStaleArtwork() {
        val first = EventMerger.upsert(emptyList(), musicDraft())
        val second = EventMerger.upsert(
            first.events,
            musicDraft(
                track = "Song B",
                artist = "Artist B",
                art = null,
                status = PlaybackStatus.PAUSED,
                actions = setOf(MediaAction.PLAY, MediaAction.PREVIOUS),
                received = 2_000L,
                now = 2_000L
            )
        )
        val event = second.event
        assertEquals("Song B", event.trackTitle)
        assertEquals("Song B", event.title)
        assertEquals("Artist B", event.artist)
        assertNull(event.artworkPath)
        assertEquals(PlaybackStatus.PAUSED, event.playbackStatus)
        assertEquals(setOf(MediaAction.PLAY, MediaAction.PREVIOUS), event.mediaActions)
        assertEquals(40, event.priority)
        assertEquals(2_000L + EventPolicy.MUSIC_PAUSED_TTL_MS, event.expiresAtMillis)
    }

    @Test
    fun sameTrackUpdateWithoutArtworkKeepsExistingArtwork() {
        val first = EventMerger.upsert(emptyList(), musicDraft())
        val second = EventMerger.upsert(
            first.events,
            musicDraft(
                art = null,
                status = PlaybackStatus.PAUSED,
                actions = setOf(MediaAction.PLAY),
                received = 2_000L,
                now = 2_000L
            )
        )
        assertEquals("/art/a.jpg", second.event.artworkPath)
        assertEquals(PlaybackStatus.PAUSED, second.event.playbackStatus)
        assertEquals(setOf(MediaAction.PLAY), second.event.mediaActions)
    }

    @Test
    fun removingMediaSessionsDropsOnlyAbsentMusicEvents() {
        var events = EventMerger.upsert(emptyList(), musicDraft()).events
        events = EventMerger.upsert(events, generalDraft("notif:chat.app:g", "g", received = 2_000L)).events
        val removed = EventMerger.retainMusic(events, emptySet())
        assertEquals(1, removed.size)
        assertEquals(IslandEventType.GENERAL, removed.single().type)
        val kept = EventMerger.retainMusic(events, setOf("media:music.app:token"))
        assertEquals(2, kept.size)
    }

    @Test
    fun dismissedMusicRemainsRetainedWhileItsSessionIsStillLive() {
        val first = EventMerger.upsert(emptyList(), musicDraft())
        val dismissed = EventMerger.dismiss(first.events, "media:music.app:token", 2_000L)
        val kept = EventMerger.retainMusic(dismissed, setOf("media:music.app:token"))
        assertEquals(1, kept.size)
        assertEquals(UserLifecycle.DISMISSED, kept.single().lifecycle)
    }

    @Test
    fun restoreClearsCloseReasonAndRefreshesExpiry() {
        val first = EventMerger.upsert(emptyList(), generalDraft("notif:chat.app:g", "g", received = 1_000L, now = 1_000L))
        val dismissed = EventMerger.dismiss(first.events, first.event.id, 2_000L)
        val restored = EventMerger.restore(dismissed, first.event.id, 5_000L)
        val event = restored.single()
        assertEquals(UserLifecycle.ACTIVE, event.lifecycle)
        assertNull(event.closeReason)
        assertEquals(5_000L, event.updatedAtMillis)
        assertEquals(5_000L, event.lifecycleChangedAtMillis)
        assertEquals(5_000L + EventPolicy.GENERAL_TTL_MS, event.expiresAtMillis)
    }

    @Test
    fun historyPruningKeepsActiveAndNewestClosedEvents() {
        var events = emptyList<IslandEvent>()
        for (i in 1..5) {
            events = EventMerger.upsert(
                events,
                generalDraft("notif:chat.app:k$i", "k$i", title = "Title $i", received = 1_000L * i, now = 1_000L * i)
            ).events
        }
        // Complete four, leaving the newest active.
        for (i in 1..4) {
            events = EventMerger.complete(events, "notif:chat.app:k$i", 10_000L + i)
        }
        val pruned = EventMerger.pruneHistory(events, limit = 2)
        assertEquals(1, pruned.count { it.isActive })
        assertEquals(2, pruned.count { !it.isActive })
        assertEquals(3, pruned.size)
    }

    @Test
    fun generalEventUpgradesToOrderWhenSameNotificationBecomesAnOrder() {
        val general = EventMerger.upsert(
            emptyList(),
            generalDraft("notif:food.app:key-a", "key-a", title = "KFC", body = "Update", received = 1_000L, source = "food.app")
        )
        val order = EventMerger.upsert(
            general.events,
            orderDraft(identity = "order:food.app:88", key = "key-a", providerId = "88", progress = OrderProgress.READY_FOR_PICKUP, pickup = "A038", title = "KFC", body = "Ready", received = 2_000L, now = 2_000L)
        )
        assertEquals(1, order.events.size)
        val event = order.event
        assertEquals(IslandEventType.ORDER, event.type)
        assertEquals(OrderProgress.READY_FOR_PICKUP, event.progress)
        assertEquals("A038", event.pickupCode)
        assertEquals("88", event.providerOrderId)
        assertEquals(92, event.priority)
    }

    @Test
    fun sourceLabelCanBeFilledByLaterUpdate() {
        val first = EventMerger.upsert(
            emptyList(),
            generalDraft("notif:chat.app:g", "g", received = 1_000L).copy(sourceLabel = "")
        )
        val second = EventMerger.upsert(
            first.events,
            generalDraft("notif:chat.app:g", "g", received = 2_000L).copy(sourceLabel = "Chat App")
        )
        assertEquals("Chat App", second.event.sourceLabel)
    }

    @Test
    fun expiredMusicEventRevivesWhenTheSessionResumes() {
        val first = EventMerger.upsert(
            emptyList(),
            musicDraft(status = PlaybackStatus.PAUSED, actions = setOf(MediaAction.PLAY), received = 1_000L, now = 1_000L)
        )
        val expiresAt = first.event.expiresAtMillis!!
        val expired = EventMerger.expire(first.events, expiresAt)
        assertEquals(UserLifecycle.DISMISSED, expired.single().lifecycle)
        assertEquals(CloseReason.EXPIRED, expired.single().closeReason)

        val resumeAt = expiresAt + 5_000L
        val resumed = EventMerger.upsert(
            expired,
            musicDraft(
                status = PlaybackStatus.PLAYING,
                actions = setOf(MediaAction.PAUSE, MediaAction.NEXT),
                received = resumeAt,
                now = resumeAt
            )
        )
        val event = resumed.event
        assertEquals(UserLifecycle.ACTIVE, event.lifecycle)
        assertNull(event.closeReason)
        assertNull(event.lifecycleChangedAtMillis)
        assertEquals(PlaybackStatus.PLAYING, event.playbackStatus)
        assertEquals(88, event.priority)
        assertEquals(resumeAt + EventPolicy.MUSIC_PLAYING_TTL_MS, event.expiresAtMillis)
        assertTrue(EventMerger.sortActive(resumed.events).any { it.id == event.id })
    }

    @Test
    fun userDismissedMusicEventDoesNotReopenOnSessionUpdate() {
        val first = EventMerger.upsert(emptyList(), musicDraft())
        val dismissed = EventMerger.dismiss(first.events, first.event.id, 2_000L)
        val updated = EventMerger.upsert(
            dismissed,
            musicDraft(
                track = "Song B",
                status = PlaybackStatus.PLAYING,
                received = 3_000L,
                now = 3_000L
            )
        )
        assertEquals(UserLifecycle.DISMISSED, updated.event.lifecycle)
        assertEquals(CloseReason.DISMISSED, updated.event.closeReason)
        assertEquals("Song B", updated.event.trackTitle)
    }

    @Test
    fun expiredOrderRevivesOnFreshUpdateButNotOnDelayedOne() {
        val first = EventMerger.upsert(
            emptyList(),
            orderDraft(progress = OrderProgress.PREPARING, received = 1_000L, now = 1_000L)
        )
        val expiresAt = first.event.expiresAtMillis!!
        val expired = EventMerger.expire(first.events, expiresAt)
        val delayed = EventMerger.upsert(
            expired,
            orderDraft(progress = OrderProgress.READY_FOR_PICKUP, pickup = "A038", received = 500L, now = expiresAt + 1_000L)
        )
        assertEquals(UserLifecycle.DISMISSED, delayed.event.lifecycle)
        assertEquals(CloseReason.EXPIRED, delayed.event.closeReason)

        val fresh = EventMerger.upsert(
            expired,
            orderDraft(progress = OrderProgress.READY_FOR_PICKUP, pickup = "A038", received = expiresAt + 5_000L, now = expiresAt + 5_000L)
        )
        assertEquals(UserLifecycle.ACTIVE, fresh.event.lifecycle)
        assertNull(fresh.event.closeReason)
        assertEquals(OrderProgress.READY_FOR_PICKUP, fresh.event.progress)
        assertEquals("A038", fresh.event.pickupCode)
        assertEquals(92, fresh.event.priority)
    }
}
