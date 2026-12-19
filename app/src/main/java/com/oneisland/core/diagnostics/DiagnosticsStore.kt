package com.oneisland.core.diagnostics

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject

data class DiagEntry(
    val timestampMillis: Long,
    val level: String,
    val message: String
)

data class DiagnosticsSummary(
    val acceptedCount: Long,
    val ignoredCount: Long,
    val lastError: String?,
    val lastErrorAtMillis: Long?,
    val lastListenerConnectedAtMillis: Long?,
    val lastListenerDisconnectedAtMillis: Long?
)

/**
 * Persisted, privacy-conscious diagnostics. Only packages, event kinds, state
 * transitions and error summaries are recorded — never notification text,
 * pickup codes, order numbers or track metadata.
 */
class DiagnosticsStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun log(message: String, level: String = "I") {
        val now = System.currentTimeMillis()
        val safeLevel = if (level == "E" || level == "W") level else "I"
        val safeMessage = message.replace('\n', ' ').take(MAX_MESSAGE_LENGTH)
        try {
            val array = readArray()
            array.put(
                JSONObject()
                    .put("t", now)
                    .put("l", safeLevel)
                    .put("m", safeMessage)
            )
            while (array.length() > MAX_ENTRIES) array.remove(0)
            val editor = prefs.edit().putString(KEY_LOGS, array.toString())
            if (safeLevel == "E") {
                editor.putString(KEY_LAST_ERROR, safeMessage).putLong(KEY_LAST_ERROR_AT, now)
            }
            editor.apply()
        } catch (error: Exception) {
            Log.e(TAG, "Could not persist diagnostic entry", error)
        }
        Log.println(if (safeLevel == "E") Log.ERROR else Log.INFO, TAG, "[$safeLevel] $safeMessage")
    }

    @Synchronized
    fun recent(limit: Int = MAX_ENTRIES): List<DiagEntry> {
        val entries = readArray().let { array ->
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val message = item.optString("m").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                DiagEntry(
                    timestampMillis = item.optLong("t"),
                    level = item.optString("l", "I"),
                    message = message
                )
            }
        }
        return entries.reversed().take(limit.coerceAtLeast(0))
    }

    @Synchronized
    fun clearLogs() {
        prefs.edit()
            .remove(KEY_LOGS)
            .remove(KEY_LAST_ERROR)
            .remove(KEY_LAST_ERROR_AT)
            .apply()
    }

    fun incrementAccepted() {
        updateLong(KEY_ACCEPTED, 1L)
        ListenerRuntime.lastEventAtMillis = System.currentTimeMillis()
    }

    fun incrementIgnored() = updateLong(KEY_IGNORED, 1L)

    fun recordListenerConnected() {
        val now = System.currentTimeMillis()
        prefs.edit()
            .putBoolean(KEY_LISTENER_CONNECTED, true)
            .putLong(KEY_LISTENER_CONNECTED_AT, now)
            .apply()
        ListenerRuntime.connected = true
    }

    fun recordListenerDisconnected(reason: String) {
        val now = System.currentTimeMillis()
        prefs.edit()
            .putBoolean(KEY_LISTENER_CONNECTED, false)
            .putLong(KEY_LISTENER_DISCONNECTED_AT, now)
            .apply()
        ListenerRuntime.connected = false
        log("监听服务已断开：$reason", "W")
    }

    fun recordError(message: String) = log(message, "E")

    fun lastListenerConnectedAt(): Long? = optLong(KEY_LISTENER_CONNECTED_AT)
    fun lastListenerDisconnectedAt(): Long? = optLong(KEY_LISTENER_DISCONNECTED_AT)
    fun lastError(): String? = prefs.getString(KEY_LAST_ERROR, null)

    fun summary(): DiagnosticsSummary = DiagnosticsSummary(
        acceptedCount = prefs.getLong(KEY_ACCEPTED, 0L),
        ignoredCount = prefs.getLong(KEY_IGNORED, 0L),
        lastError = prefs.getString(KEY_LAST_ERROR, null),
        lastErrorAtMillis = optLong(KEY_LAST_ERROR_AT),
        lastListenerConnectedAtMillis = optLong(KEY_LISTENER_CONNECTED_AT),
        lastListenerDisconnectedAtMillis = optLong(KEY_LISTENER_DISCONNECTED_AT)
    )

    private fun updateLong(key: String, delta: Long) {
        prefs.edit().putLong(key, prefs.getLong(key, 0L) + delta).apply()
    }

    private fun optLong(key: String): Long? =
        if (prefs.contains(key)) prefs.getLong(key, 0L) else null

    private fun readArray(): JSONArray {
        val raw = prefs.getString(KEY_LOGS, null) ?: return JSONArray()
        return runCatching { JSONArray(raw) }.getOrElse { JSONArray() }
    }

    companion object {
        private const val TAG = "OneIsland"
        private const val PREFS_NAME = "one_island_diagnostics_v1"
        private const val KEY_LOGS = "logs_json"
        private const val KEY_ACCEPTED = "accepted_count"
        private const val KEY_IGNORED = "ignored_count"
        private const val KEY_LISTENER_CONNECTED = "listener_connected"
        private const val KEY_LISTENER_CONNECTED_AT = "listener_connected_at"
        private const val KEY_LISTENER_DISCONNECTED_AT = "listener_disconnected_at"
        private const val KEY_LAST_ERROR = "last_error"
        private const val KEY_LAST_ERROR_AT = "last_error_at"
        private const val MAX_ENTRIES = 200
        private const val MAX_MESSAGE_LENGTH = 400
    }
}

/** In-process listener state, used for live status badges in the UI and overlay. */
object ListenerRuntime {
    @Volatile
    var connected: Boolean = false
        internal set

    @Volatile
    var lastEventAtMillis: Long = 0L
}
