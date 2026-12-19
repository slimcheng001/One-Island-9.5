package com.oneisland.media

import android.media.session.MediaController
import android.util.Log
import com.oneisland.core.events.MediaAction
import java.util.concurrent.ConcurrentHashMap

/**
 * In-process map from a music event's identity to the live [MediaController]
 * that owns it.
 *
 * The key is the event id, which is also its `mediaSessionKey`:
 * `media:<package>:<sessionToken.hashCode()>`. [MediaSessionMonitor] registers
 * every visible controller and removes it when the session goes away or the
 * monitor stops. The in-app Now Playing card dispatches play/pause/next/previous through
 * [dispatch] without holding a controller itself, so a stale card cannot reach a
 * session that is gone and the monitor stays the single owner of callbacks.
 *
 * Thread-safe: entries live in a [ConcurrentHashMap] and transport calls are
 * wrapped so a dead or misbehaving session yields `false` instead of crashing
 * the caller.
 */
object MediaSessionRegistry {
    private val controllers = ConcurrentHashMap<String, MediaController>()

    fun put(identityKey: String, controller: MediaController) {
        if (identityKey.isBlank()) return
        controllers[identityKey] = controller
    }

    fun remove(identityKey: String) {
        controllers.remove(identityKey)
    }

    /** Forget every session. Used when the monitor stops or loses access. */
    fun clear() {
        controllers.clear()
    }

    fun contains(identityKey: String): Boolean = controllers.containsKey(identityKey)

    /** Snapshot of registered identity keys; useful for diagnostics and tests. */
    fun keys(): Set<String> = controllers.keys.toSet()

    /**
     * Sends [action] to the session registered under [identityKey].
     *
     * @return `true` when the transport call was issued without throwing, `false`
     *         when no controller is registered for the key or the platform call
     *         failed (for example because the session died).
     */
    fun dispatch(identityKey: String, action: MediaAction): Boolean {
        val controller = controllers[identityKey] ?: return false
        return try {
            val controls = controller.transportControls
            when (action) {
                MediaAction.PLAY -> controls.play()
                MediaAction.PAUSE -> controls.pause()
                MediaAction.NEXT -> controls.skipToNext()
                MediaAction.PREVIOUS -> controls.skipToPrevious()
            }
            true
        } catch (error: Exception) {
            // Generic action name only; no track metadata is ever logged.
            Log.w(TAG, "Media transport action failed: ${action.name}", error)
            false
        }
    }

    private const val TAG = "OneIslandMedia"
}
