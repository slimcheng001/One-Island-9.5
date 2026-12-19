package com.oneisland.core.events

import android.content.Context
import android.util.Log
import com.oneisland.core.tasks.BrandResolver
import com.oneisland.core.tasks.TaskRepository as LegacyTaskRepository
import org.json.JSONArray
import org.json.JSONObject

/**
 * SharedPreferences-backed store for IslandEvent. Mutations are synchronized and
 * write a complete JSON snapshot. Existing v0.3.x order tasks are migrated once
 * so upgrading does not discard active pickup codes or history.
 */
class EventRepository(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun all(): List<IslandEvent> {
        ensureLegacyMigration()
        return readEvents()
    }

    @Synchronized
    fun upsert(draft: IslandEventDraft): IslandEvent {
        val current = EventMerger.expire(readEvents(), draft.nowMillis)
        val result = EventMerger.upsert(current, draft)
        val output = EventMerger.pruneHistory(result.events)
        writeEvents(output)
        return result.event
    }

    /** Close event(s) attached to a removed notification. Returns the closed event ids. */
    @Synchronized
    fun closeByNotification(
        sourcePackage: String,
        notificationKey: String,
        nowMillis: Long = System.currentTimeMillis()
    ): Set<String> {
        val current = EventMerger.expire(readEvents(), nowMillis)
        val result = EventMerger.closeByNotification(current, sourcePackage, notificationKey, nowMillis)
        if (result.closedIds.isNotEmpty()) {
            writeEvents(EventMerger.pruneHistory(result.events))
        }
        return result.closedIds
    }

    /** Keep only music events whose live MediaSession still exists. */
    @Synchronized
    fun syncMusicEvents(activeIds: Set<String>): Boolean {
        val current = readEvents()
        val retained = EventMerger.retainMusic(current, activeIds)
        if (retained === current) return false
        writeEvents(EventMerger.pruneHistory(retained))
        return true
    }

    @Synchronized
    fun removeMusicEvents(): Int {
        val current = readEvents()
        val retained = current.filter { it.type != IslandEventType.MUSIC }
        if (retained.size == current.size) return 0
        writeEvents(retained)
        return current.size - retained.size
    }

    @Synchronized
    fun purgeExpired(nowMillis: Long = System.currentTimeMillis()): Int {
        val current = readEvents()
        val expired = EventMerger.expire(current, nowMillis)
        if (expired === current) return 0
        val count = current.count { event ->
            val expiresAt = event.expiresAtMillis
            event.isActive && expiresAt != null && expiresAt <= nowMillis
        }
        writeEvents(EventMerger.pruneHistory(expired))
        return count
    }

    @Synchronized
    fun active(nowMillis: Long = System.currentTimeMillis()): List<IslandEvent> {
        purgeExpired(nowMillis)
        return EventMerger.sortActive(readEvents())
    }

    @Synchronized
    fun history(nowMillis: Long = System.currentTimeMillis()): List<IslandEvent> {
        purgeExpired(nowMillis)
        return EventMerger.sortHistory(readEvents())
    }

    @Synchronized
    fun updateLifecycle(id: String, lifecycle: UserLifecycle, nowMillis: Long = System.currentTimeMillis()): Boolean {
        val current = EventMerger.expire(readEvents(), nowMillis)
        val updated = when (lifecycle) {
            UserLifecycle.ACTIVE -> EventMerger.restore(current, id, nowMillis)
            UserLifecycle.COMPLETED -> EventMerger.complete(current, id, nowMillis)
            UserLifecycle.DISMISSED -> EventMerger.dismiss(current, id, nowMillis)
        }
        if (updated === current) return false
        writeEvents(EventMerger.pruneHistory(updated))
        return true
    }

    @Synchronized
    fun delete(id: String): Boolean {
        val current = readEvents()
        val retained = current.filterNot { it.id == id }
        if (retained.size == current.size) return false
        writeEvents(retained)
        return true
    }

    @Synchronized
    fun clearHistory(): Int {
        val current = readEvents()
        val active = current.filter { it.isActive }
        val removed = current.size - active.size
        if (removed > 0) writeEvents(active)
        return removed
    }

    @Synchronized
    fun clearAll(): Int {
        val current = readEvents()
        if (current.isNotEmpty()) writeEvents(emptyList())
        return current.size
    }

    @Synchronized
    fun eventById(id: String): IslandEvent? = readEvents().firstOrNull { it.id == id }

    // -- persistence ---------------------------------------------------------

    private fun ensureLegacyMigration() {
        if (prefs.contains(KEY_EVENTS)) return
        val legacy = runCatching { LegacyTaskRepository(appContext).all() }.getOrNull().orEmpty()
        val migrated = legacy.mapNotNull { runCatching { fromLegacy(it) }.getOrNull() }
        writeEvents(migrated)
        if (migrated.isNotEmpty()) {
            Log.i(TAG, "Migrated ${migrated.size} legacy order tasks")
        }
    }

    private fun fromLegacy(task: com.oneisland.core.tasks.OrderTask): IslandEvent {
        val providerId = task.providerOrderId?.takeIf { it.isNotBlank() }
        val identity = providerId?.let { "order:${task.sourcePackage}:$it" } ?: "legacy:${task.id}"
        val progress = task.progress
        val lines = task.details.lines().filter { it.isNotBlank() }
        val body = if (lines.firstOrNull()?.trim() == task.title.trim()) {
            lines.drop(1).joinToString("\n")
        } else {
            lines.joinToString("\n")
        }
        val closeReason = when (task.lifecycle) {
            UserLifecycle.COMPLETED -> CloseReason.COMPLETED
            UserLifecycle.DISMISSED -> CloseReason.DISMISSED
            UserLifecycle.ACTIVE -> null
        }
        return IslandEvent(
            id = identity,
            identityKey = identity,
            type = IslandEventType.ORDER,
            sourcePackage = task.sourcePackage,
            sourceLabel = BrandResolver.resolve(task.sourcePackage).label,
            title = task.title.ifBlank { "订单" },
            body = body.ifBlank { task.details },
            progress = progress,
            pickupCode = task.pickupCode,
            providerOrderId = providerId,
            notificationKey = null,
            priority = EventPolicy.priorityOf(IslandEventType.ORDER, progress, PlaybackStatus.UNKNOWN),
            createdAtMillis = task.createdAtMillis,
            updatedAtMillis = task.updatedAtMillis,
            expiresAtMillis = if (task.lifecycle == UserLifecycle.ACTIVE) {
                task.updatedAtMillis + EventPolicy.ttlFor(IslandEventType.ORDER, progress, PlaybackStatus.UNKNOWN)
            } else {
                null
            },
            lifecycle = task.lifecycle,
            closeReason = closeReason,
            lifecycleChangedAtMillis = task.lifecycleChangedAtMillis
        )
    }

    private fun readEvents(): List<IslandEvent> {
        val raw = prefs.getString(KEY_EVENTS, "[]") ?: "[]"
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                runCatching { decode(array.getJSONObject(index)) }.getOrNull()
            }
        } catch (error: Exception) {
            Log.e(TAG, "Could not read event store; keeping an empty view", error)
            emptyList()
        }
    }

    private fun writeEvents(events: List<IslandEvent>) {
        try {
            val array = JSONArray()
            events.forEach { array.put(encode(it)) }
            prefs.edit().putString(KEY_EVENTS, array.toString()).apply()
        } catch (error: Exception) {
            Log.e(TAG, "Could not persist event store", error)
        }
    }

    private fun encode(event: IslandEvent): JSONObject = JSONObject().apply {
        put("id", event.id)
        put("identityKey", event.identityKey)
        put("type", event.type.name)
        put("sourcePackage", event.sourcePackage)
        put("sourceLabel", event.sourceLabel)
        put("title", event.title)
        put("body", event.body)
        put("progress", event.progress.name)
        put("pickupCode", event.pickupCode ?: JSONObject.NULL)
        put("providerOrderId", event.providerOrderId ?: JSONObject.NULL)
        put("destination", event.destination ?: JSONObject.NULL)
        put("navigationInstruction", event.navigationInstruction ?: JSONObject.NULL)
        put("navigationDistance", event.navigationDistance ?: JSONObject.NULL)
        put("navigationEta", event.navigationEta ?: JSONObject.NULL)
        put("trackTitle", event.trackTitle ?: JSONObject.NULL)
        put("artist", event.artist ?: JSONObject.NULL)
        put("album", event.album ?: JSONObject.NULL)
        put("playbackStatus", event.playbackStatus.name)
        put("mediaActions", JSONArray(event.mediaActions.map { it.name }))
        put("mediaSessionKey", event.mediaSessionKey ?: JSONObject.NULL)
        put("artworkPath", event.artworkPath ?: JSONObject.NULL)
        put("notificationKey", event.notificationKey ?: JSONObject.NULL)
        put("priority", event.priority)
        put("createdAtMillis", event.createdAtMillis)
        put("updatedAtMillis", event.updatedAtMillis)
        put("expiresAtMillis", event.expiresAtMillis ?: JSONObject.NULL)
        put("lifecycle", event.lifecycle.name)
        put("closeReason", event.closeReason?.name ?: JSONObject.NULL)
        put("lifecycleChangedAtMillis", event.lifecycleChangedAtMillis ?: JSONObject.NULL)
    }

    private fun decode(json: JSONObject): IslandEvent? {
        fun nullableString(key: String): String? =
            if (json.isNull(key)) null else json.optString(key).takeIf { it.isNotBlank() }
        fun nullableLong(key: String): Long? =
            if (json.isNull(key)) null else json.optLong(key)

        val type = runCatching { IslandEventType.valueOf(json.optString("type")) }
            .getOrDefault(IslandEventType.GENERAL)
        val progress = runCatching { OrderProgress.valueOf(json.optString("progress")) }
            .getOrDefault(OrderProgress.UNKNOWN)
        val playback = runCatching { PlaybackStatus.valueOf(json.optString("playbackStatus")) }
            .getOrDefault(PlaybackStatus.UNKNOWN)
        val actions = mutableSetOf<MediaAction>()
        val actionsJson = json.optJSONArray("mediaActions")
        if (actionsJson != null) {
            for (i in 0 until actionsJson.length()) {
                runCatching { MediaAction.valueOf(actionsJson.optString(i)) }.getOrNull()?.let(actions::add)
            }
        }
        val lifecycle = runCatching { UserLifecycle.valueOf(json.optString("lifecycle")) }
            .getOrDefault(UserLifecycle.ACTIVE)
        val closeReason = nullableString("closeReason")?.let { raw ->
            runCatching { CloseReason.valueOf(raw) }.getOrNull()
        }
        val id = json.optString("id").ifBlank { return null }
        val sourcePackage = json.optString("sourcePackage").ifBlank { return null }
        val title = json.optString("title").ifBlank { json.optString("trackTitle") }.ifBlank { "通知" }

        return IslandEvent(
            id = id,
            identityKey = json.optString("identityKey").ifBlank { id },
            type = type,
            sourcePackage = sourcePackage,
            sourceLabel = json.optString("sourceLabel").ifBlank {
                BrandResolver.resolve(sourcePackage).label
            },
            title = title,
            body = json.optString("body"),
            progress = progress,
            pickupCode = nullableString("pickupCode"),
            providerOrderId = nullableString("providerOrderId"),
            destination = nullableString("destination"),
            navigationInstruction = nullableString("navigationInstruction"),
            navigationDistance = nullableString("navigationDistance"),
            navigationEta = nullableString("navigationEta"),
            trackTitle = nullableString("trackTitle"),
            artist = nullableString("artist"),
            album = nullableString("album"),
            playbackStatus = playback,
            mediaActions = actions,
            mediaSessionKey = nullableString("mediaSessionKey"),
            artworkPath = nullableString("artworkPath"),
            notificationKey = nullableString("notificationKey"),
            priority = EventPolicy.priorityOf(type, progress, playback),
            createdAtMillis = json.optLong("createdAtMillis"),
            updatedAtMillis = json.optLong("updatedAtMillis"),
            expiresAtMillis = nullableLong("expiresAtMillis"),
            lifecycle = lifecycle,
            closeReason = closeReason,
            lifecycleChangedAtMillis = nullableLong("lifecycleChangedAtMillis")
        )
    }

    private companion object {
        const val TAG = "OneIslandEvents"
        const val PREFS_NAME = "one_island_events_v1"
        const val KEY_EVENTS = "events_json"
    }
}
