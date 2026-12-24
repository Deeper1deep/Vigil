package com.deeper.vigil.notify

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Durable queue for alerts that have not reached any configured destination.
 * Access is serialized across instances in this process to avoid lost updates.
 */
data class PendingAlert(val at: Long, val title: String, val detail: String)

class PendingAlerts(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("vigil_pending", Context.MODE_PRIVATE)

    fun add(title: String, detail: String) = synchronized(LOCK) {
        val items = readItems().toMutableList()
        if (items.any { it.title == title && it.detail == detail }) return@synchronized
        items.add(PendingAlert(System.currentTimeMillis(), title, detail))
        save(items.takeLast(MAX))
    }

    fun list(): List<PendingAlert> = synchronized(LOCK) { readItems() }

    /** Atomically returns and clears the current batch; concurrent additions are not lost. */
    fun takeAll(): List<PendingAlert> = synchronized(LOCK) {
        val items = readItems()
        save(emptyList())
        items
    }

    fun remove(item: PendingAlert) = synchronized(LOCK) {
        save(readItems().filterNot { it == item })
    }

    fun clear() = synchronized(LOCK) { save(emptyList()) }

    private fun readItems(): List<PendingAlert> {
        val out = mutableListOf<PendingAlert>()
        runCatching {
            val array = JSONArray(prefs.getString(KEY, "[]").orEmpty())
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                out += PendingAlert(item.optLong("at"), item.optString("title"), item.optString("detail"))
            }
        }
        return out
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
    }
}
