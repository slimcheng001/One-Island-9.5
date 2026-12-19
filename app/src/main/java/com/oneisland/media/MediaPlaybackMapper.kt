package com.oneisland.media

import com.oneisland.core.events.MediaAction
import com.oneisland.core.events.PlaybackStatus

/**
 * Pure-Kotlin translation of raw `android.media.session.PlaybackState` values into
 * One Island's [PlaybackStatus] / [MediaAction] model.
 *
 * This file deliberately has no `android.*` imports so the rules can run as JVM
 * unit tests. The numeric `STATE_*` ints and `ACTION_*` bit masks below mirror
 * `android.media.session.PlaybackState` (API 21, unchanged through API 35).
 * [MediaSessionMonitor] passes the raw platform ints/longs here and verifies once
 * at construction that these mirrors still equal the platform constants.
 *
 * Visibility rules:
 *  - [STATE_NONE], [STATE_STOPPED] and [STATE_ERROR] are never displayed.
 *  - PLAYING, PAUSED and BUFFERING keep their own status.
 *  - CONNECTING has no honest [PlaybackStatus] value: the player has not started
 *    playing or buffering yet. It is reported as UNKNOWN, so the card remains
 *    visible without claiming playback, and carries the lower UNKNOWN priority/TTL.
 *  - Transient in-flight transport states (fast-forward, rewind, skipping) are
 *    reported as PLAYING so a track change does not make the card flap out of the
 *    island; they are playing-like, which keeps the pause control.
 *  - A missing playback state (the monitor maps a null `PlaybackState` to
 *    [STATE_UNKNOWN]) is also reported as UNKNOWN. The monitor supplies a zero
 *    action mask in that case, so no controls are offered.
 *  - Any other/future state int is reported as UNKNOWN rather than fabricated as
 *    playing.
 *
 * Control rules (only advertised actions are ever offered):
 *  - PAUSE only while playing-like (PLAYING or BUFFERING) and ACTION_PAUSE or
 *    ACTION_PLAY_PAUSE is advertised.
 *  - PLAY only while not playing-like and ACTION_PLAY or ACTION_PLAY_PAUSE is
 *    advertised.
 *  - NEXT / PREVIOUS only while ACTION_SKIP_TO_NEXT / ACTION_SKIP_TO_PREVIOUS is
 *    advertised.
 *  - No advertised action (or a hidden state) yields an empty set; the overlay
 *    hides the controls.
 */
object MediaPlaybackMapper {
    // --- android.media.session.PlaybackState.STATE_* mirrors ---
    const val STATE_NONE = 0
    const val STATE_STOPPED = 1
    const val STATE_PAUSED = 2
    const val STATE_PLAYING = 3
    const val STATE_FAST_FORWARDING = 4
    const val STATE_REWINDING = 5
    const val STATE_BUFFERING = 6
    const val STATE_ERROR = 7
    const val STATE_CONNECTING = 8
    const val STATE_SKIPPING_TO_PREVIOUS = 9
    const val STATE_SKIPPING_TO_NEXT = 10
    const val STATE_SKIPPING_TO_QUEUE_ITEM = 11

    /**
     * Pseudo-state for "the controller reported no PlaybackState at all". It is
     * not an Android constant and must never be compared with one; the monitor
     * passes `null` (or this value) when `controller.playbackState` is null.
     */
    const val STATE_UNKNOWN = -1

    // --- android.media.session.PlaybackState.ACTION_* mirrors (bit masks) ---
    const val ACTION_STOP = 1L shl 0
    const val ACTION_PAUSE = 1L shl 1
    const val ACTION_PLAY = 1L shl 2
    const val ACTION_REWIND = 1L shl 3
    const val ACTION_SKIP_TO_PREVIOUS = 1L shl 4
    const val ACTION_SKIP_TO_NEXT = 1L shl 5
    const val ACTION_FAST_FORWARD = 1L shl 6
    const val ACTION_SET_RATING = 1L shl 7
    const val ACTION_SEEK_TO = 1L shl 8
    const val ACTION_PLAY_PAUSE = 1L shl 9

    /** A visible playback snapshot: status to show plus the controls that may be shown. */
    data class Mapping(
        val status: PlaybackStatus,
        val actions: Set<MediaAction>
    )

    /**
     * Maps a raw `PlaybackState.getState()` int (or `null` when no state was
     * reported) to the visible [PlaybackStatus], or `null` when the session must
     * not be shown at all.
     */
    fun mapStatus(state: Int?): PlaybackStatus? = when (state) {
        null, STATE_UNKNOWN, STATE_CONNECTING -> PlaybackStatus.UNKNOWN
        STATE_NONE, STATE_STOPPED, STATE_ERROR -> null
        STATE_PAUSED -> PlaybackStatus.PAUSED
        STATE_PLAYING, STATE_FAST_FORWARDING, STATE_REWINDING,
        STATE_SKIPPING_TO_PREVIOUS, STATE_SKIPPING_TO_NEXT,
        STATE_SKIPPING_TO_QUEUE_ITEM -> PlaybackStatus.PLAYING
        STATE_BUFFERING -> PlaybackStatus.BUFFERING
        else -> PlaybackStatus.UNKNOWN
    }

    /**
     * Playing-like check on a mapped status. This is the canonical definition:
     * PLAYING and BUFFERING mean an active playback attempt, so the primary
     * control is PAUSE. UNKNOWN (which includes CONNECTING and a missing state)
     * and PAUSED are not playing-like, so the primary control is PLAY.
     */
    fun isPlayingLike(status: PlaybackStatus?): Boolean =
        status == PlaybackStatus.PLAYING || status == PlaybackStatus.BUFFERING

    /**
     * True when the raw state is an active playback attempt, so the primary
     * control should be PAUSE. CONNECTING is deliberately excluded: until the
     * player actually plays or buffers, the honest primary control is PLAY.
     * Consistent with [isPlayingLike] on statuses because every playing-like raw
     * state maps to PLAYING or BUFFERING and nothing else does.
     */
    fun isPlayingLike(state: Int): Boolean = when (state) {
        STATE_PLAYING, STATE_FAST_FORWARDING, STATE_REWINDING,
        STATE_SKIPPING_TO_PREVIOUS, STATE_SKIPPING_TO_NEXT,
        STATE_SKIPPING_TO_QUEUE_ITEM, STATE_BUFFERING -> true
        else -> false
    }

    /**
     * Filters the advertised action bit mask down to the controls the overlay may
     * show for this state. Returns an empty set for hidden states too, so a caller
     * that only looks at the actions can never offer controls for a session that
     * should not be displayed.
     */
    fun mapActions(state: Int?, actionMask: Long): Set<MediaAction> {
        val status = mapStatus(state) ?: return emptySet()
        val result = LinkedHashSet<MediaAction>(4)
        val advertisesPlayPause = actionMask and ACTION_PLAY_PAUSE != 0L
        if (isPlayingLike(status)) {
            if (actionMask and ACTION_PAUSE != 0L || advertisesPlayPause) result.add(MediaAction.PAUSE)
        } else {
            if (actionMask and ACTION_PLAY != 0L || advertisesPlayPause) result.add(MediaAction.PLAY)
        }
        if (actionMask and ACTION_SKIP_TO_PREVIOUS != 0L) result.add(MediaAction.PREVIOUS)
        if (actionMask and ACTION_SKIP_TO_NEXT != 0L) result.add(MediaAction.NEXT)
        return result
    }

    /**
     * Combined mapping. `null` means "do not show this session" (STOPPED / NONE /
     * ERROR); a non-null result always carries a visible status.
     */
    fun map(state: Int?, actionMask: Long): Mapping? {
        val status = mapStatus(state) ?: return null
        return Mapping(status, mapActions(state, actionMask))
    }
}
