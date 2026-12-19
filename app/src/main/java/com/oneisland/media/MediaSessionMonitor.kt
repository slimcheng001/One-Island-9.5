package com.oneisland.media

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.oneisland.core.diagnostics.DiagnosticsStore
import com.oneisland.core.events.IslandEventDraft
import com.oneisland.core.events.IslandEventType
import com.oneisland.core.settings.AppSettings
import com.oneisland.core.tasks.BrandResolver
import com.oneisland.core.tasks.NotificationSourceSettings
import com.oneisland.notifications.IslandNotificationListener

/**
 * Reads real media sessions for the music card.
 *
 * Access model: the monitor only uses the notification-listener grant it already
 * has — `MediaSessionManager.getActiveSessions(ComponentName(listener))` and
 * `addOnActiveSessionsChangedListener(listener, ComponentName)`. It never requests
 * `MEDIA_CONTENT_CONTROL`, never polls on a timer, and observes changes through
 * the active-sessions listener plus per-controller [MediaController.Callback]s
 * (`onMetadataChanged`, `onPlaybackStateChanged`, `onSessionDestroyed`). Each
 * session's metadata/playback snapshot is read once at registration and then
 * taken from the callback arguments, so unrelated updates never re-read artwork
 * bitmaps over binder; an explicit [refresh] re-reads the snapshot and re-sends
 * every visible draft once (a full resync).
 *
 * Lifecycle and callbacks (all invoked while holding the monitor lock, in this order):
 *  - Every sync builds one [IslandEventDraft] per *visible* session: an allowed
 *    source, a non-blank real metadata title, and a playback state that is not
 *    NONE/STOPPED/ERROR. A draft is handed to `onDraft` only when the session is
 *    new or its real content changed (title, artist, album, playback status,
 *    advertised actions, artwork path, source label, identity); a position-only
 *    playback-state tick is a no-op and causes no repository write or overlay
 *    rebuild. After the drafts, `onActiveSessionIds` always receives the ids of
 *    all visible sessions (including ones the user dismissed: the monitor does
 *    not own event lifecycle) so the repository can drop music events whose
 *    session is gone.
 *  - `stop()` unregisters the listener and every controller callback, clears
 *    [MediaSessionRegistry] and calls `onActiveSessionIds(emptySet())`, so
 *    disabling music (or disconnecting the listener) clears live music cards.
 *  - If music is disabled in [AppSettings], the monitor never touches
 *    MediaSessionManager and reports no active ids.
 *  - Any failure to read sessions (typically a missing/revoked notification
 *    listener grant) is caught: everything is unregistered, [isAccessible]
 *    becomes `false`, an actionable diagnostic without track metadata is
 *    recorded, and active ids are cleared so the listener can fall back to
 *    treating media-style notifications as general events.
 *
 * Threading: public methods and platform callbacks are serialized by a private
 * lock; the active-sessions listener and controller callbacks are delivered on
 * the main looper. `onDraft`/`onActiveSessionIds` therefore run on the caller's
 * thread for public methods (the main thread in normal use) and always before
 * the originating call returns.
 */
class MediaSessionMonitor(
    context: Context,
    private val sourceSettings: NotificationSourceSettings,
    private val appSettings: AppSettings,
    private val diagnostics: DiagnosticsStore,
    private val onDraft: (IslandEventDraft) -> Unit,
    private val onActiveSessionIds: (Set<String>) -> Unit
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listenerComponent = ComponentName(appContext, IslandNotificationListener::class.java)
    private val sessionManager: MediaSessionManager? =
        appContext.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
    private val artworkStore = ArtworkStore(appContext, diagnostics)
    private val lock = Any()

    @Volatile
    private var accessible = false

    /** True while monitoring is registered and session access currently works. */
    val isAccessible: Boolean get() = accessible

    private var started = false
    private var sessionsListener: MediaSessionManager.OnActiveSessionsChangedListener? = null

    /** Allowed active sessions we hold callbacks for, keyed by event identity. */
    private val entries = LinkedHashMap<String, SessionEntry>()
    private val labelCache = HashMap<String, String>()

    /** Identity keys already noted for a missing title (bounded by live sessions). */
    private val noTitleNoted = HashSet<String>()
    /** Packages already noted as filtered out by source settings (bounded by active sources). */
    private val disallowedNoted = HashSet<String>()

    private var lastFailureMessage = ""
    private var lastFailureAtMillis = 0L
    private var lastCallbackErrorAtMillis = 0L

    init {
        verifyMapperMirrors()
    }

    /** Starts monitoring when music is enabled. Idempotent; refreshes when already running. */
    fun start() {
        synchronized(lock) { startLocked() }
    }

    /** Unregisters everything and reports that no media session is live any more. */
    fun stop() {
        synchronized(lock) { stopLocked() }
    }

    /**
     * Re-reads settings and active sessions. Starts the monitor if music is
     * enabled and it is not running yet (first call, or retry after an access
     * failure); stops and clears it when music was disabled in settings.
     */
    fun refresh() {
        synchronized(lock) { refreshLocked() }
    }

    // -- lifecycle (lock held) -------------------------------------------------

    private fun startLocked() {
        if (!appSettings.mediaEnabled) {
            // Music is switched off: never touch MediaSessionManager, and make
            // sure a previously running monitor and persisted music cards clear.
            stopLocked()
            return
        }
        if (started) {
            refreshLocked()
            return
        }
        val manager = sessionManager
        if (manager == null) {
            failAccessLocked(
                "无法读取媒体会话：系统未提供 MediaSessionManager；音乐将回退为普通通知",
                null
            )
            return
        }
        val listener = object : MediaSessionManager.OnActiveSessionsChangedListener {
            override fun onActiveSessionsChanged(controllers: MutableList<MediaController>?) {
                synchronized(lock) {
                    handleActiveSessionsChangedLocked(controllers?.toList())
                }
            }
        }
        try {
            manager.addOnActiveSessionsChangedListener(listener, listenerComponent, mainHandler)
            sessionsListener = listener
        } catch (error: SecurityException) {
            failAccessLocked(SECURITY_ACCESS_MESSAGE, error)
            return
        } catch (error: Exception) {
            failAccessLocked(
                "无法监听媒体会话（${error.javaClass.simpleName}）；音乐将回退为普通通知",
                error
            )
            return
        }
        try {
            val controllers: List<MediaController?> = manager.getActiveSessions(listenerComponent)
            accessible = true
            started = true
            lastFailureMessage = ""
            lastFailureAtMillis = 0L
            applySessionsLocked(controllers)
            diagnostics.log("媒体会话监听已启动，当前跟踪 ${entries.size} 个会话", "I")
        } catch (error: SecurityException) {
            failAccessLocked(SECURITY_ACCESS_MESSAGE, error)
        } catch (error: Exception) {
            failAccessLocked(
                "读取媒体会话失败（${error.javaClass.simpleName}）；音乐将回退为普通通知",
                error
            )
        }
    }

    private fun refreshLocked() {
        if (!appSettings.mediaEnabled) {
            // Covers disabling music through settings: unregister and clear cards.
            stopLocked()
            return
        }
        if (!started) {
            // First call, or a retry after a failed start / lost access.
            startLocked()
            return
        }
        val manager = sessionManager
        if (manager == null) {
            failAccessLocked(
                "无法读取媒体会话：系统未提供 MediaSessionManager；音乐将回退为普通通知",
                null
            )
            return
        }
        val controllers: List<MediaController?> = try {
            manager.getActiveSessions(listenerComponent)
        } catch (error: SecurityException) {
            failAccessLocked(SECURITY_ACCESS_MESSAGE, error)
            return
        } catch (error: Exception) {
            failAccessLocked(
                "读取媒体会话失败（${error.javaClass.simpleName}）；音乐将回退为普通通知",
                error
            )
            return
        }
        accessible = true
        try {
            applySessionsLocked(controllers, refreshExisting = true)
        } catch (error: Exception) {
            diagnostics.log("处理媒体会话变更失败（${error.javaClass.simpleName}）", "W")
        }
    }

    private fun stopLocked() {
        val listener = sessionsListener
        sessionsListener = null
        if (listener != null) {
            try {
                sessionManager?.removeOnActiveSessionsChangedListener(listener)
            } catch (error: Exception) {
                diagnostics.log("移除媒体会话监听失败（${error.javaClass.simpleName}）", "W")
            }
        }
        unregisterEntriesLocked()
        labelCache.clear()
        started = false
        accessible = false
        // After unregistering: no media session is live for this app any more, so
        // the repository removes music cards (covers disabling music / listener stop).
        notifyActiveIdsLocked(emptySet())
    }

    /** Tear everything down after an access failure and clear live music cards. */
    private fun failAccessLocked(message: String, error: Throwable?) {
        val listener = sessionsListener
        sessionsListener = null
        if (listener != null) {
            try {
                sessionManager?.removeOnActiveSessionsChangedListener(listener)
            } catch (cleanupError: Exception) {
                diagnostics.log("移除媒体会话监听失败（${cleanupError.javaClass.simpleName}）", "W")
            }
        }
        unregisterEntriesLocked()
        labelCache.clear()
        started = false
        accessible = false
        reportFailureLocked(message)
        if (error != null) {
            // Logcat stack trace only; the persisted diagnostic carries the
            // actionable, metadata-free message instead of raw exception text.
            Log.w(TAG, "Media session access unavailable", error)
        }
        // Music cards cannot be kept live without session access; the listener
        // falls back to treating media-style notifications as general events.
        notifyActiveIdsLocked(emptySet())
    }

    // -- session tracking (lock held) -----------------------------------------

    private fun handleActiveSessionsChangedLocked(controllers: List<MediaController?>?) {
        if (!started) return
        if (!appSettings.mediaEnabled) {
            stopLocked()
            return
        }
        if (controllers == null) {
            // Defensive: re-read the authoritative list if a null list is delivered.
            refreshLocked()
            return
        }
        try {
            applySessionsLocked(controllers)
        } catch (error: Exception) {
            diagnostics.log("处理媒体会话变更失败（${error.javaClass.simpleName}）", "W")
        }
    }

    /**
     * Reconciles tracked sessions with [controllers]: registers callbacks and
     * registry entries for newly allowed sessions, drops vanished/disallowed
     * ones, then publishes drafts and active ids.
     */
    private fun applySessionsLocked(controllers: List<MediaController?>, refreshExisting: Boolean = false) {
        val desired = LinkedHashMap<String, SessionCandidate>()
        val seenPackages = HashSet<String>()
        for (controller in controllers) {
            if (controller == null) continue
            val pkg = try {
                controller.packageName
            } catch (error: Exception) {
                null
            }?.trim().orEmpty()
            // Skip own package and empty package names.
            if (pkg.isEmpty() || pkg == appContext.packageName) continue
            seenPackages += pkg

            // `getActiveSessions` / the change listener may hand us fresh
            // MediaController instances for a session we already track. Reuse the
            // identity assigned to that token so the event id (and the music card)
            // stays stable; only brand-new sessions get a new key.
            val existing = entries.values.firstOrNull {
                it.packageName == pkg && sameSession(it.controller, controller)
            }
            val identityKey = existing?.identityKey ?: identityKeyFor(pkg, controller) ?: continue

            if (!sourceSettings.isAllowed(pkg)) {
                // Once per package per monitor run: explains why no card appears.
                if (disallowedNoted.add(pkg)) {
                    diagnostics.log("媒体会话来源未启用，已跳过：$pkg", "I")
                }
                continue
            }
            disallowedNoted.remove(pkg)
            if (!desired.containsKey(identityKey)) {
                desired[identityKey] = SessionCandidate(
                    identityKey = identityKey,
                    packageName = pkg,
                    // Keep our existing controller for known sessions.
                    controller = existing?.controller ?: controller
                )
            }
        }

        // Remove sessions that disappeared, became disallowed, or are ours.
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            val (key, entry) = iterator.next()
            if (desired.containsKey(key)) continue
            iterator.remove()
            safeUnregister(entry)
            MediaSessionRegistry.remove(key)
            noTitleNoted.remove(key)
        }
        // Forget skip notes for packages that are no longer active at all.
        disallowedNoted.retainAll(seenPackages)

        // Register callbacks and registry entries for newly desired sessions.
        for (candidate in desired.values) {
            if (entries.containsKey(candidate.identityKey)) continue
            registerSessionLocked(candidate)
        }
        if (refreshExisting) {
            // Explicit refresh (e.g. settings changed): re-read the authoritative
            // snapshot and forget what was published, so every visible session is
            // re-sent once even if its content is unchanged (full resync).
            for (entry in entries.values) {
                refreshEntrySnapshotLocked(entry)
                entry.lastPublishedDraft = null
            }
        }
        safePublishLocked()
    }

    private fun registerSessionLocked(candidate: SessionCandidate) {
        val identityKey = candidate.identityKey
        val controller = candidate.controller
        val callback = object : MediaController.Callback() {
            override fun onMetadataChanged(metadata: MediaMetadata?) {
                synchronized(lock) {
                    handleMetadataChangedLocked(identityKey, controller, metadata)
                }
            }

            override fun onPlaybackStateChanged(state: PlaybackState?) {
                synchronized(lock) {
                    handlePlaybackStateChangedLocked(identityKey, controller, state)
                }
            }

            override fun onSessionDestroyed() {
                synchronized(lock) { handleSessionDestroyedLocked(identityKey, controller) }
            }
        }
        try {
            controller.registerCallback(callback, mainHandler)
        } catch (error: Exception) {
            // Without callbacks the session cannot be kept up to date; leave it
            // out and retry on the next sync/refresh.
            diagnostics.log(
                "注册媒体会话回调失败：${candidate.packageName}（${error.javaClass.simpleName}）",
                "W"
            )
            return
        }
        val entry = SessionEntry(identityKey, candidate.packageName, controller, callback)
        entries[identityKey] = entry
        MediaSessionRegistry.put(identityKey, controller)
        // Read the current snapshot once; after this, callbacks are authoritative
        // and every publish reuses the cached metadata/playback state. This keeps
        // artwork bitmaps from being re-read over binder on unrelated updates.
        refreshEntrySnapshotLocked(entry)
    }

    private fun handleMetadataChangedLocked(
        identityKey: String,
        controller: MediaController,
        metadata: MediaMetadata?
    ) {
        if (!started) return
        val entry = entries[identityKey] ?: return
        if (entry.controller !== controller) return
        entry.metadata = metadata
        // A complete re-publish keeps drafts and active ids consistent after any
        // metadata/playback change (and covers all other live sessions).
        safePublishLocked()
    }

    private fun handlePlaybackStateChangedLocked(
        identityKey: String,
        controller: MediaController,
        state: PlaybackState?
    ) {
        if (!started) return
        val entry = entries[identityKey] ?: return
        if (entry.controller !== controller) return
        entry.playbackState = state
        safePublishLocked()
    }

    /** Reads the current metadata and playback state for [entry] (binder calls). */
    private fun refreshEntrySnapshotLocked(entry: SessionEntry) {
        entry.metadata = try {
            entry.controller.metadata
        } catch (error: Exception) {
            diagnostics.log(
                "读取媒体元数据失败：${entry.packageName}（${error.javaClass.simpleName}）",
                "W"
            )
            null
        }
        entry.playbackState = try {
            entry.controller.playbackState
        } catch (error: Exception) {
            diagnostics.log(
                "读取媒体播放状态失败：${entry.packageName}（${error.javaClass.simpleName}）",
                "W"
            )
            null
        }
    }

    private fun handleSessionDestroyedLocked(identityKey: String, controller: MediaController) {
        if (!started) return
        val entry = entries[identityKey] ?: return
        if (entry.controller !== controller) return
        entries.remove(identityKey)
        noTitleNoted.remove(identityKey)
        safeUnregister(entry)
        MediaSessionRegistry.remove(identityKey)
        safePublishLocked()
    }

    private fun safeUnregister(entry: SessionEntry) {
        try {
            entry.controller.unregisterCallback(entry.callback)
        } catch (error: Exception) {
            // The session may already be gone; there is nothing else to clean up.
        }
    }

    private fun unregisterEntriesLocked() {
        for (entry in entries.values) safeUnregister(entry)
        entries.clear()
        MediaSessionRegistry.clear()
        noTitleNoted.clear()
        disallowedNoted.clear()
        artworkStore.clearCaches()
    }

    // -- publishing (lock held) ------------------------------------------------

    /**
     * Publishes a snapshot without letting an unexpected failure escape into a
     * platform MediaController callback (which would crash the main thread). The
     * next callback or refresh retries; `onDraft`/`onActiveSessionIds` failures
     * are already handled individually inside [publishLocked].
     */
    private fun safePublishLocked() {
        try {
            publishLocked()
        } catch (error: OutOfMemoryError) {
            reportCallbackErrorLocked("发布媒体事件失败（内存不足）")
        } catch (error: Exception) {
            reportCallbackErrorLocked("发布媒体事件失败（${error.javaClass.simpleName}）")
        }
    }

    private fun publishLocked() {
        if (!appSettings.mediaEnabled) {
            // Safety net: if music was disabled without stop() being called, the
            // next update tears the monitor down and clears the cards.
            stopLocked()
            return
        }
        val now = System.currentTimeMillis()
        val pending = ArrayList<DraftToPublish>(entries.size)
        val activeIds = LinkedHashSet<String>(entries.size)
        for (entry in entries.values) {
            val draft = buildDraftLocked(entry, now)
            if (draft == null) {
                // Not visible (stopped/none/error, or no real title): forget what
                // was published so a later reappearance is sent again even if its
                // content is identical, and keep the id out of activeIds below.
                entry.lastPublishedDraft = null
                continue
            }
            activeIds += draft.identityKey
            val content = draftContent(draft)
            if (content == entry.lastPublishedDraft) {
                // No-op update (for example a position-only playback-state tick):
                // the card is already up to date, so do not upsert/broadcast.
                continue
            }
            pending += DraftToPublish(entry, draft, content)
        }
        // 1. Upsert only new sessions and drafts whose real content changed.
        for (item in pending) {
            try {
                onDraft(item.draft)
                // Remember only after the callback returned. If it throws, the
                // old content is kept so the next update retries this draft.
                item.entry.lastPublishedDraft = item.content
            } catch (error: Exception) {
                reportCallbackErrorLocked(
                    "媒体事件写入失败：${item.draft.sourcePackage}（${error.javaClass.simpleName}）"
                )
            }
        }
        // 2. Always report the ids of every visible session (including dismissed
        //    cards: the monitor does not know user lifecycle), so the repository
        //    removes music events whose session is gone. Unchanged id sets are a
        //    no-op for the repository.
        notifyActiveIdsLocked(activeIds)
    }

    /**
     * Content of a music draft with the two receipt timestamps removed. Every
     * other field participates (identity, type, source package/label, title,
     * body, track title/artist/album, playback status, advertised actions,
     * artwork path, session/notification keys, progress/navigation, TTL), so any
     * real change produces a different value while a position-only playback
     * tick produces the same one.
     */
    private fun draftContent(draft: IslandEventDraft): IslandEventDraft =
        draft.copy(receivedAtMillis = 0L, nowMillis = 0L)

    private fun notifyActiveIdsLocked(ids: Set<String>) {
        try {
            onActiveSessionIds(ids)
        } catch (error: Exception) {
            reportCallbackErrorLocked("媒体会话列表同步失败（${error.javaClass.simpleName}）")
        }
    }

    private fun buildDraftLocked(entry: SessionEntry, now: Long): IslandEventDraft? {
        val metadata: MediaMetadata? = entry.metadata
        val playbackState: PlaybackState? = entry.playbackState
        // A missing PlaybackState is mapped as UNKNOWN with a zero action mask, so
        // the session stays visible (when it has a title) but offers no controls.
        val rawState: Int? = playbackState?.state
        val actionMask: Long = playbackState?.actions ?: 0L
        val mapping = MediaPlaybackMapper.map(rawState, actionMask) ?: return null

        // Real metadata only. METADATA_KEY_TITLE is the canonical track title;
        // DISPLAY_TITLE is the same title in display form and is used only when
        // TITLE is absent. Nothing is ever synthesized from the package name.
        val title = firstNonBlank(
            metadataText(metadata, MediaMetadata.METADATA_KEY_TITLE),
            metadataText(metadata, MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
        )
        if (title == null) {
            // A playing session without a title is a source problem worth noting
            // once per session; sessions that are merely paused stay quiet.
            if (MediaPlaybackMapper.isPlayingLike(mapping.status) &&
                noTitleNoted.add(entry.identityKey)
            ) {
                diagnostics.log(
                    "媒体会话处于播放状态但未提供曲目标题，已跳过：${entry.packageName}",
                    "W"
                )
            }
            return null
        }
        val artist = firstNonBlank(
            metadataText(metadata, MediaMetadata.METADATA_KEY_ARTIST),
            metadataText(metadata, MediaMetadata.METADATA_KEY_ALBUM_ARTIST),
            metadataText(metadata, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
        )
        val album = firstNonBlank(metadataText(metadata, MediaMetadata.METADATA_KEY_ALBUM))
        // ArtworkStore never fabricates art: it returns null when the metadata
        // carries no usable bitmap, which leaves the card with null artwork.
        val artworkPath = try {
            artworkStore.save(metadata)
        } catch (error: OutOfMemoryError) {
            null
        } catch (error: Exception) {
            null
        }
        return IslandEventDraft(
            identityKey = entry.identityKey,
            type = IslandEventType.MUSIC,
            sourcePackage = entry.packageName,
            sourceLabel = labelForLocked(entry.packageName),
            title = title,
            body = "",
            trackTitle = title,
            artist = artist,
            album = album,
            playbackStatus = mapping.status,
            mediaActions = mapping.actions,
            mediaSessionKey = entry.identityKey,
            artworkPath = artworkPath,
            notificationKey = null,
            receivedAtMillis = now,
            nowMillis = now
        )
    }

    // -- small helpers ---------------------------------------------------------

    private fun identityKeyFor(pkg: String, controller: MediaController): String? = try {
        "$MEDIA_ID_PREFIX$pkg:${controller.sessionToken.hashCode()}"
    } catch (error: Exception) {
        null
    }

    /** Compares session tokens (MediaSession.Token implements equals/hashCode). */
    private fun sameSession(first: MediaController, second: MediaController): Boolean {
        if (first === second) return true
        return try {
            val firstToken: MediaSession.Token = first.sessionToken
            val secondToken: MediaSession.Token = second.sessionToken
            firstToken == secondToken
        } catch (error: Exception) {
            false
        }
    }

    private fun metadataText(metadata: MediaMetadata?, key: String): String? {
        if (metadata == null) return null
        return try {
            metadata.getString(key)
        } catch (error: Exception) {
            null
        }
    }

    private fun firstNonBlank(vararg values: String?): String? {
        for (value in values) {
            val text = value?.trim().orEmpty()
            if (text.isNotEmpty()) return text
        }
        return null
    }

    private fun labelForLocked(pkg: String): String {
        labelCache[pkg]?.let { return it }
        val fromSystem = labelFromPackageManager(pkg)
        val label = fromSystem.ifBlank { BrandResolver.resolve(pkg).label }
        labelCache[pkg] = label
        return label
    }

    @Suppress("DEPRECATION")
    private fun labelFromPackageManager(pkg: String): String = try {
        val pm = appContext.packageManager
        // The two-argument overload still works on API 35 and is the only one
        // available on API 26-32. Visibility misses fall back to BrandResolver.
        val info = pm.getApplicationInfo(pkg, 0)
        pm.getApplicationLabel(info).toString().trim()
    } catch (error: Exception) {
        ""
    }

    private fun reportFailureLocked(message: String) {
        val now = System.currentTimeMillis()
        if (message == lastFailureMessage && now - lastFailureAtMillis < FAILURE_REPORT_INTERVAL_MS) return
        lastFailureMessage = message
        lastFailureAtMillis = now
        diagnostics.recordError(message)
    }

    private fun reportCallbackErrorLocked(message: String) {
        val now = System.currentTimeMillis()
        if (now - lastCallbackErrorAtMillis < CALLBACK_ERROR_REPORT_INTERVAL_MS) return
        lastCallbackErrorAtMillis = now
        diagnostics.recordError(message)
    }

    /**
     * The mapper mirrors platform constants so it can stay Android-free. Compare
     * every mirrored value with `android.media.session.PlaybackState` once and
     * record an error if a future platform or an edit ever makes them drift.
     */
    private fun verifyMapperMirrors() {
        val mismatches = ArrayList<String>()
        fun checkState(name: String, mirrored: Int, platform: Int) {
            if (mirrored != platform) mismatches += "STATE_$name=$mirrored!=$platform"
        }
        fun checkAction(name: String, mirrored: Long, platform: Long) {
            if (mirrored != platform) mismatches += "ACTION_$name=$mirrored!=$platform"
        }
        checkState("NONE", MediaPlaybackMapper.STATE_NONE, PlaybackState.STATE_NONE)
        checkState("STOPPED", MediaPlaybackMapper.STATE_STOPPED, PlaybackState.STATE_STOPPED)
        checkState("PAUSED", MediaPlaybackMapper.STATE_PAUSED, PlaybackState.STATE_PAUSED)
        checkState("PLAYING", MediaPlaybackMapper.STATE_PLAYING, PlaybackState.STATE_PLAYING)
        checkState(
            "FAST_FORWARDING",
            MediaPlaybackMapper.STATE_FAST_FORWARDING,
            PlaybackState.STATE_FAST_FORWARDING
        )
        checkState("REWINDING", MediaPlaybackMapper.STATE_REWINDING, PlaybackState.STATE_REWINDING)
        checkState("BUFFERING", MediaPlaybackMapper.STATE_BUFFERING, PlaybackState.STATE_BUFFERING)
        checkState("ERROR", MediaPlaybackMapper.STATE_ERROR, PlaybackState.STATE_ERROR)
        checkState("CONNECTING", MediaPlaybackMapper.STATE_CONNECTING, PlaybackState.STATE_CONNECTING)
        checkState(
            "SKIPPING_TO_PREVIOUS",
            MediaPlaybackMapper.STATE_SKIPPING_TO_PREVIOUS,
            PlaybackState.STATE_SKIPPING_TO_PREVIOUS
        )
        checkState(
            "SKIPPING_TO_NEXT",
            MediaPlaybackMapper.STATE_SKIPPING_TO_NEXT,
            PlaybackState.STATE_SKIPPING_TO_NEXT
        )
        checkState(
            "SKIPPING_TO_QUEUE_ITEM",
            MediaPlaybackMapper.STATE_SKIPPING_TO_QUEUE_ITEM,
            PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM
        )
        checkAction("STOP", MediaPlaybackMapper.ACTION_STOP, PlaybackState.ACTION_STOP)
        checkAction("PAUSE", MediaPlaybackMapper.ACTION_PAUSE, PlaybackState.ACTION_PAUSE)
        checkAction("PLAY", MediaPlaybackMapper.ACTION_PLAY, PlaybackState.ACTION_PLAY)
        checkAction("REWIND", MediaPlaybackMapper.ACTION_REWIND, PlaybackState.ACTION_REWIND)
        checkAction(
            "SKIP_TO_PREVIOUS",
            MediaPlaybackMapper.ACTION_SKIP_TO_PREVIOUS,
            PlaybackState.ACTION_SKIP_TO_PREVIOUS
        )
        checkAction("SKIP_TO_NEXT", MediaPlaybackMapper.ACTION_SKIP_TO_NEXT, PlaybackState.ACTION_SKIP_TO_NEXT)
        checkAction(
            "FAST_FORWARD",
            MediaPlaybackMapper.ACTION_FAST_FORWARD,
            PlaybackState.ACTION_FAST_FORWARD
        )
        checkAction("SET_RATING", MediaPlaybackMapper.ACTION_SET_RATING, PlaybackState.ACTION_SET_RATING)
        checkAction("SEEK_TO", MediaPlaybackMapper.ACTION_SEEK_TO, PlaybackState.ACTION_SEEK_TO)
        checkAction("PLAY_PAUSE", MediaPlaybackMapper.ACTION_PLAY_PAUSE, PlaybackState.ACTION_PLAY_PAUSE)
        if (mismatches.isNotEmpty()) {
            diagnostics.recordError("媒体播放状态映射与平台常量不一致：${mismatches.joinToString("，")}")
        }
    }

    private class SessionEntry(
        val identityKey: String,
        val packageName: String,
        val controller: MediaController,
        val callback: MediaController.Callback
    ) {
        /** Latest metadata snapshot: read once at registration, then from callbacks. */
        var metadata: MediaMetadata? = null
        /** Latest playback state snapshot: read once at registration, then callbacks. */
        var playbackState: PlaybackState? = null
        /**
         * Content of the last draft that was successfully passed to `onDraft`
         * (timestamps zeroed, see [draftContent]); null until the session is first
         * published, after a draft becomes invisible, and on explicit refresh.
         * No-op updates with the same content are not re-sent. Cleared together
         * with the entry on stop or session removal.
         */
        var lastPublishedDraft: IslandEventDraft? = null
    }

    /** A draft whose content differs from what was last sent for its session. */
    private class DraftToPublish(
        val entry: SessionEntry,
        val draft: IslandEventDraft,
        val content: IslandEventDraft
    )

    private data class SessionCandidate(
        val identityKey: String,
        val packageName: String,
        val controller: MediaController
    )

    private companion object {
        const val TAG = "OneIslandMedia"
        const val MEDIA_ID_PREFIX = "media:"
        const val FAILURE_REPORT_INTERVAL_MS = 30_000L
        const val CALLBACK_ERROR_REPORT_INTERVAL_MS = 10_000L
        const val SECURITY_ACCESS_MESSAGE =
            "无法读取媒体会话：缺少通知使用权（SecurityException），请在系统设置中重新开启 One Island 的通知使用权；音乐将回退为普通通知"
    }
}
