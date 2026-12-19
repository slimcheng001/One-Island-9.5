package com.oneisland.core.tasks

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Lightweight SharedPreferences-backed task store.
 * All mutations are synchronized and write a complete JSON snapshot.
 */
class TaskRepository(context: Context) {
    private val prefs = context.getSharedPreferences("one_island_tasks_v1", Context.MODE_PRIVATE)

    @Synchronized
    fun all(): List<OrderTask> {
        val raw = prefs.getString(KEY_TASKS, "[]") ?: "[]"
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                runCatching { decode(array.getJSONObject(index)) }.getOrNull()
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun upsert(update: TaskUpdate): OrderTask {
        val tasks = all().toMutableList()
        val index = tasks.indexOfFirst {
            it.sourcePackage == update.sourcePackage &&
                !update.providerOrderId.isNullOrBlank() &&
                it.providerOrderId == update.providerOrderId
        }
        val merged = TaskMerger.merge(tasks.getOrNull(index), update)
        if (index >= 0) tasks[index] = merged else tasks.add(merged)
        save(tasks)
        return merged
    }

    @Synchronized
    fun updateLifecycle(id: String, lifecycle: UserLifecycle, now: Long): Boolean {
        val tasks = all().toMutableList()
        val index = tasks.indexOfFirst { it.id == id }
        if (index < 0) return false
        val current = tasks[index]
        tasks[index] = when (lifecycle) {
            UserLifecycle.ACTIVE -> TaskLifecycle.reactivate(current, now)
            UserLifecycle.COMPLETED -> TaskLifecycle.complete(current, now)
            UserLifecycle.DISMISSED -> TaskLifecycle.dismiss(current, now)
        }
        save(tasks)
        return true
    }

    @Synchronized
    fun delete(id: String): Boolean {
        val tasks = all().toMutableList()
        val removed = tasks.removeAll { it.id == id }
        if (removed) save(tasks)
        return removed
    }

    fun active(): List<OrderTask> = TaskLifecycle.active(all())
    fun history(): List<OrderTask> = TaskLifecycle.history(all())

    private fun save(tasks: List<OrderTask>) {
        val array = JSONArray()
        tasks.forEach { array.put(encode(it)) }
        prefs.edit().putString(KEY_TASKS, array.toString()).apply()
    }

    private fun encode(task: OrderTask) = JSONObject().apply {
        put("id", task.id)
        put("sourcePackage", task.sourcePackage)
        put("providerOrderId", task.providerOrderId ?: JSONObject.NULL)
        put("title", task.title)
        put("details", task.details)
        put("progress", task.progress.name)
        put("pickupCode", task.pickupCode ?: JSONObject.NULL)
        put("lifecycle", task.lifecycle.name)
        put("createdAtMillis", task.createdAtMillis)
        put("updatedAtMillis", task.updatedAtMillis)
        put("lifecycleChangedAtMillis", task.lifecycleChangedAtMillis ?: JSONObject.NULL)
    }

    private fun decode(json: JSONObject): OrderTask {
        fun nullableString(key: String): String? =
            if (json.isNull(key)) null else json.optString(key).takeIf { it.isNotBlank() }
        fun nullableLong(key: String): Long? =
            if (json.isNull(key)) null else json.optLong(key)

        return OrderTask(
            id = json.getString("id"),
            sourcePackage = json.getString("sourcePackage"),
            providerOrderId = nullableString("providerOrderId"),
            title = json.optString("title", "Order"),
            details = json.optString("details", ""),
            progress = runCatching { OrderProgress.valueOf(json.optString("progress")) }
                .getOrDefault(OrderProgress.UNKNOWN),
            pickupCode = nullableString("pickupCode"),
            lifecycle = runCatching { UserLifecycle.valueOf(json.optString("lifecycle")) }
                .getOrDefault(UserLifecycle.ACTIVE),
            createdAtMillis = json.optLong("createdAtMillis"),
            updatedAtMillis = json.optLong("updatedAtMillis"),
            lifecycleChangedAtMillis = nullableLong("lifecycleChangedAtMillis")
        )
    }

    private companion object {
        const val KEY_TASKS = "tasks_json"
    }
}
