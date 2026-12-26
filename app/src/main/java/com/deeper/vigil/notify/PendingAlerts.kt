package com.deeper.vigil.notify

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Durable queue for alerts that have not reached every currently configured destination.
 * Access is serialized across instances in this process to avoid lost updates.
 */
data class PendingAlert(val at: Long, val title: String, val detail: String)

class PendingAlerts(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("vigil_pending", Context.MODE_PRIVATE)

    fun add(title: String, detail: String) = synchronized(LOCK) {
        require(title.isNotBlank() && title.length <= MAX_TITLE_LENGTH) {
            "Pending alert title is invalid"
        }
        require(detail.length <= MAX_DETAIL_LENGTH) {
            "Pending alert detail exceeds its limit"
        }
        val items = readItems().toMutableList()
        check(items.size < MAX) {
            "Pending alert queue is full; refusing to discard older alerts"
        }
        items.add(PendingAlert(System.currentTimeMillis(), title, detail))
        save(items)
    }

    fun list(): List<PendingAlert> = synchronized(LOCK) { readItems() }

    /** Atomically returns and clears the current batch; concurrent additions are not lost. */
    fun takeAll(): List<PendingAlert> = synchronized(LOCK) {
        val items = readItems()
        save(emptyList())
        items
    }

    fun remove(item: PendingAlert) = synchronized(LOCK) {
        save(readItems().toMutableList().apply { remove(item) })
    }

    fun clear() = synchronized(LOCK) { save(emptyList()) }

    private fun readItems(): List<PendingAlert> = try {
        val array = JSONArray(prefs.getString(KEY, "[]").orEmpty())
        require(array.length() <= MAX) { "Pending alert queue exceeds its limit" }
        buildList {
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                require(item.has("at") && item.has("title") && item.has("detail")) {
                    "Pending alert entry is missing required fields"
                }
                val at = item.optLong("at", -1L)
                val title = item.optString("title")
                val detail = item.optString("detail")
                require(
                    at > 0L &&
                        title.isNotBlank() &&
                        title.length <= MAX_TITLE_LENGTH &&
                        detail.length <= MAX_DETAIL_LENGTH
                ) { "Pending alert entry is invalid" }
                add(PendingAlert(at, title, detail))
            }
        }
    } catch (error: Exception) {
        throw IllegalStateException(
            "Pending alert queue is corrupted; refusing to overwrite queued alerts",
            error,
        )
    }

    private fun save(items: List<PendingAlert>) {
        val array = JSONArray()
        items.forEach {
            array.put(JSONObject().put("at", it.at).put("title", it.title).put("detail", it.detail))
        }
        check(prefs.edit().putString(KEY, array.toString()).commit()) {
            "Unable to persist pending alerts"
        }
    }

    private companion object {
        val LOCK = Any()
        const val KEY = "queue"
        const val MAX = 50
        const val MAX_TITLE_LENGTH = 160
        const val MAX_DETAIL_LENGTH = 4096
    }
}
