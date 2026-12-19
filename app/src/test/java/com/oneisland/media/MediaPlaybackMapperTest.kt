package com.oneisland.media

import com.oneisland.core.events.MediaAction
import com.oneisland.core.events.PlaybackStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for the Android-free playback mapping rules. Numeric literals in the
 * mirror tests are the values documented by android.media.session.PlaybackState
 * and checked against the platform constants by MediaSessionMonitor.
 */
class MediaPlaybackMapperTest {
    private val m = MediaPlaybackMapper

    private val pauseOnly = m.ACTION_PAUSE
    private val playOnly = m.ACTION_PLAY
    private val playPause = m.ACTION_PLAY_PAUSE
    private val next = m.ACTION_SKIP_TO_NEXT
    private val previous = m.ACTION_SKIP_TO_PREVIOUS
    private val allSkip = m.ACTION_PLAY or m.ACTION_PAUSE or m.ACTION_PLAY_PAUSE or next or previous

    // -- mirror constants -----------------------------------------------------

    @Test fun stateIntsMirrorPlatformPlaybackState() {
        assertEquals(0, m.STATE_NONE)
        assertEquals(1, m.STATE_STOPPED)
        assertEquals(2, m.STATE_PAUSED)
        assertEquals(3, m.STATE_PLAYING)
        assertEquals(4, m.STATE_FAST_FORWARDING)
        assertEquals(5, m.STATE_REWINDING)
        assertEquals(6, m.STATE_BUFFERING)
        assertEquals(7, m.STATE_ERROR)
        assertEquals(8, m.STATE_CONNECTING)
        assertEquals(9, m.STATE_SKIPPING_TO_PREVIOUS)
        assertEquals(10, m.STATE_SKIPPING_TO_NEXT)
        assertEquals(11, m.STATE_SKIPPING_TO_QUEUE_ITEM)
    }

    @Test fun actionBitsMirrorPlatformPlaybackState() {
        assertEquals(1L, m.ACTION_STOP)
        assertEquals(2L, m.ACTION_PAUSE)
        assertEquals(4L, m.ACTION_PLAY)
        assertEquals(8L, m.ACTION_REWIND)
        assertEquals(16L, m.ACTION_SKIP_TO_PREVIOUS)
        assertEquals(32L, m.ACTION_SKIP_TO_NEXT)
        assertEquals(64L, m.ACTION_FAST_FORWARD)
        assertEquals(128L, m.ACTION_SET_RATING)
        assertEquals(256L, m.ACTION_SEEK_TO)
        assertEquals(512L, m.ACTION_PLAY_PAUSE)
    }

    // -- status mapping -------------------------------------------------------

    @Test fun playingMapsToPlaying() {
        assertEquals(PlaybackStatus.PLAYING, m.mapStatus(m.STATE_PLAYING))
        assertTrue(m.isPlayingLike(m.STATE_PLAYING))
        assertTrue(m.isPlayingLike(m.mapStatus(m.STATE_PLAYING)))
    }

    @Test fun pausedMapsToPaused() {
        assertEquals(PlaybackStatus.PAUSED, m.mapStatus(m.STATE_PAUSED))
        assertFalse(m.isPlayingLike(m.STATE_PAUSED))
        assertFalse(m.isPlayingLike(m.mapStatus(m.STATE_PAUSED)))
    }

    @Test fun bufferingMapsToBufferingAndIsPlayingLike() {
        assertEquals(PlaybackStatus.BUFFERING, m.mapStatus(m.STATE_BUFFERING))
        assertTrue(m.isPlayingLike(m.STATE_BUFFERING))
        assertTrue(m.isPlayingLike(m.mapStatus(m.STATE_BUFFERING)))
    }

    @Test fun connectingMapsToUnknownAndIsNotPlayingLike() {
        // Connecting is honest about not having started playback yet; it must not
        // be reported as playing or buffering.
        assertEquals(PlaybackStatus.UNKNOWN, m.mapStatus(m.STATE_CONNECTING))
        assertFalse(m.isPlayingLike(m.STATE_CONNECTING))
        assertFalse(m.isPlayingLike(m.mapStatus(m.STATE_CONNECTING)))
    }

    @Test fun stoppedNoneAndErrorAreHidden() {
        assertNull(m.mapStatus(m.STATE_STOPPED))
        assertNull(m.mapStatus(m.STATE_NONE))
        assertNull(m.mapStatus(m.STATE_ERROR))
        assertNull(m.map(m.STATE_STOPPED, allSkip))
        assertNull(m.map(m.STATE_NONE, allSkip))
        assertNull(m.map(m.STATE_ERROR, allSkip))
        assertTrue(m.mapActions(m.STATE_STOPPED, allSkip).isEmpty())
        assertTrue(m.mapActions(m.STATE_NONE, allSkip).isEmpty())
        assertTrue(m.mapActions(m.STATE_ERROR, allSkip).isEmpty())
        assertFalse(m.isPlayingLike(m.STATE_STOPPED))
        assertFalse(m.isPlayingLike(m.STATE_NONE))
        assertFalse(m.isPlayingLike(m.STATE_ERROR))
    }

    @Test fun missingStateIsVisibleUnknown() {
        assertEquals(PlaybackStatus.UNKNOWN, m.mapStatus(null))
        // null resolves to the PlaybackStatus? overload; the raw-state overload is non-null.
        assertFalse(m.isPlayingLike(null))
        assertFalse(m.isPlayingLike(PlaybackStatus.UNKNOWN))
        val mapping = m.map(null, 0L)
        assertEquals(PlaybackStatus.UNKNOWN, mapping?.status)
        assertEquals(emptySet<MediaAction>(), mapping?.actions)
    }

    @Test fun futureStateIntIsUnknownNotPlaying() {
        assertEquals(PlaybackStatus.UNKNOWN, m.mapStatus(42))
        assertFalse(m.isPlayingLike(42))
    }

    @Test fun transientTransportStatesStayPlayingLike() {
        val transient = listOf(
            m.STATE_FAST_FORWARDING,
            m.STATE_REWINDING,
            m.STATE_SKIPPING_TO_PREVIOUS,
            m.STATE_SKIPPING_TO_NEXT,
            m.STATE_SKIPPING_TO_QUEUE_ITEM
        )
        for (state in transient) {
            assertEquals("state=$state", PlaybackStatus.PLAYING, m.mapStatus(state))
            assertTrue("state=$state", m.isPlayingLike(state))
            assertTrue("state=$state", m.isPlayingLike(m.mapStatus(state)))
        }
    }

    // -- control mapping ------------------------------------------------------

    @Test fun playingWithActionPauseOffersPause() {
        assertEquals(setOf(MediaAction.PAUSE), m.mapActions(m.STATE_PLAYING, pauseOnly))
    }

    @Test fun playingWithPlayPauseOffersPauseNotPlay() {
        assertEquals(setOf(MediaAction.PAUSE), m.mapActions(m.STATE_PLAYING, playPause))
    }

    @Test fun playingWithOnlyActionPlayOffersNoPlayControl() {
        // ACTION_PLAY is advertised, but the player is already playing: never
        // offer a Play button in that state.
        assertEquals(emptySet<MediaAction>(), m.mapActions(m.STATE_PLAYING, playOnly))
    }

    @Test fun playingWithEveryActionStillOnlyOffersPauseAndSkips() {
        assertEquals(
            setOf(MediaAction.PAUSE, MediaAction.NEXT, MediaAction.PREVIOUS),
            m.mapActions(m.STATE_PLAYING, allSkip)
        )
    }

    @Test fun bufferingOffersPauseWhenAdvertised() {
        assertEquals(setOf(MediaAction.PAUSE), m.mapActions(m.STATE_BUFFERING, playPause))
        assertEquals(setOf(MediaAction.PAUSE), m.mapActions(m.STATE_BUFFERING, pauseOnly))
        // Buffering advertises only PLAY: not playing-like-consistent, so no PLAY
        // control is fabricated while the player is trying to start.
        assertEquals(emptySet<MediaAction>(), m.mapActions(m.STATE_BUFFERING, playOnly))
    }

    @Test fun pausedWithActionPlayOffersPlay() {
        assertEquals(setOf(MediaAction.PLAY), m.mapActions(m.STATE_PAUSED, playOnly))
    }

    @Test fun pausedWithPlayPauseOffersPlayNotPause() {
        assertEquals(setOf(MediaAction.PLAY), m.mapActions(m.STATE_PAUSED, playPause))
    }

    @Test fun pausedNeverOffersPauseEvenWhenAdvertised() {
        assertEquals(emptySet<MediaAction>(), m.mapActions(m.STATE_PAUSED, pauseOnly))
        assertEquals(setOf(MediaAction.PLAY), m.mapActions(m.STATE_PAUSED, m.ACTION_PAUSE or m.ACTION_PLAY))
    }

    @Test fun connectingOffersPlayButNeverPause() {
        // CONNECTING is not playing-like, so PLAY is the only primary control.
        assertEquals(setOf(MediaAction.PLAY), m.mapActions(m.STATE_CONNECTING, playPause))
        assertEquals(setOf(MediaAction.PLAY), m.mapActions(m.STATE_CONNECTING, playOnly))
        assertEquals(emptySet<MediaAction>(), m.mapActions(m.STATE_CONNECTING, pauseOnly))
        assertEquals(
            setOf(MediaAction.PLAY, MediaAction.NEXT, MediaAction.PREVIOUS),
            m.mapActions(m.STATE_CONNECTING, allSkip)
        )
    }

    @Test fun missingStateWithNoAdvertisedActionsOffersNothing() {
        assertEquals(emptySet<MediaAction>(), m.mapActions(null, 0L))
    }

    @Test fun skipToNextOffersNextOnlyWhenAdvertised() {
        // Pause is advertised but NEXT is not: no NEXT control is fabricated.
        assertEquals(setOf(MediaAction.PAUSE), m.mapActions(m.STATE_PLAYING, pauseOnly))
        assertFalse(MediaAction.NEXT in m.mapActions(m.STATE_PLAYING, pauseOnly))
        assertEquals(setOf(MediaAction.NEXT), m.mapActions(m.STATE_PLAYING, next))
        assertEquals(setOf(MediaAction.PAUSE, MediaAction.NEXT), m.mapActions(m.STATE_PLAYING, pauseOnly or next))
    }

    @Test fun skipToPreviousOffersPreviousOnlyWhenAdvertised() {
        assertEquals(setOf(MediaAction.PAUSE), m.mapActions(m.STATE_PLAYING, pauseOnly))
        assertFalse(MediaAction.PREVIOUS in m.mapActions(m.STATE_PLAYING, pauseOnly))
        assertEquals(setOf(MediaAction.PREVIOUS), m.mapActions(m.STATE_PLAYING, previous))
        assertEquals(
            setOf(MediaAction.PAUSE, MediaAction.PREVIOUS),
            m.mapActions(m.STATE_PLAYING, pauseOnly or previous)
        )
    }

    @Test fun nextAndPreviousAreOfferedWhilePausedWhenAdvertised() {
        assertEquals(
            setOf(MediaAction.PLAY, MediaAction.NEXT, MediaAction.PREVIOUS),
            m.mapActions(m.STATE_PAUSED, allSkip)
        )
    }

    @Test fun noAdvertisedActionsYieldsEmptySet() {
        assertEquals(emptySet<MediaAction>(), m.mapActions(m.STATE_PLAYING, 0L))
        assertEquals(emptySet<MediaAction>(), m.mapActions(m.STATE_PAUSED, 0L))
        assertEquals(emptySet<MediaAction>(), m.mapActions(m.STATE_BUFFERING, 0L))
        assertEquals(emptySet<MediaAction>(), m.mapActions(m.STATE_CONNECTING, 0L))
    }

    @Test fun unrelatedAdvertisedActionsNeverBecomeControls() {
        val unrelated = m.ACTION_STOP or m.ACTION_REWIND or m.ACTION_FAST_FORWARD or
            m.ACTION_SET_RATING or m.ACTION_SEEK_TO or (1L shl 10) or (1L shl 20)
        assertEquals(emptySet<MediaAction>(), m.mapActions(m.STATE_PLAYING, unrelated))
        assertEquals(emptySet<MediaAction>(), m.mapActions(m.STATE_PAUSED, unrelated))
    }

    @Test fun combinedMappingCarriesStatusAndControls() {
        val playing = m.map(m.STATE_PLAYING, allSkip)
        assertEquals(PlaybackStatus.PLAYING, playing?.status)
        assertEquals(
            setOf(MediaAction.PAUSE, MediaAction.NEXT, MediaAction.PREVIOUS),
            playing?.actions
        )
        val paused = m.map(m.STATE_PAUSED, allSkip)
        assertEquals(PlaybackStatus.PAUSED, paused?.status)
        assertEquals(
            setOf(MediaAction.PLAY, MediaAction.NEXT, MediaAction.PREVIOUS),
            paused?.actions
        )
    }

    @Test fun everyVisibleStateReportsConsistentPlayingLike() {
        val states = listOf(
            null, m.STATE_NONE, m.STATE_STOPPED, m.STATE_PAUSED, m.STATE_PLAYING,
            m.STATE_FAST_FORWARDING, m.STATE_REWINDING, m.STATE_BUFFERING,
            m.STATE_ERROR, m.STATE_CONNECTING, m.STATE_SKIPPING_TO_PREVIOUS,
            m.STATE_SKIPPING_TO_NEXT, m.STATE_SKIPPING_TO_QUEUE_ITEM, 99
        )
        for (state in states) {
            val status = m.mapStatus(state)
            val rawPlayingLike = state != null && m.isPlayingLike(state)
            if (status == null) {
                assertFalse("hidden state=$state", rawPlayingLike)
                assertTrue("hidden state=$state", m.mapActions(state, allSkip).isEmpty())
            } else {
                assertEquals("state=$state", rawPlayingLike, m.isPlayingLike(status))
                val actions = m.mapActions(state, allSkip)
                if (rawPlayingLike) {
                    assertTrue("state=$state", MediaAction.PAUSE in actions)
                    assertFalse("state=$state", MediaAction.PLAY in actions)
                } else {
                    assertTrue("state=$state", MediaAction.PLAY in actions)
                    assertFalse("state=$state", MediaAction.PAUSE in actions)
                }
            }
        }
    }
}
