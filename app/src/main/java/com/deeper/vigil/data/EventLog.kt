package com.deeper.vigil.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class LogEntry(
    val at: Long,
    val title: String,
    val detail: String,
    val actor: String,
)

/**
 * Everything that happens on the phone, with the time and who caused it.
 * Kept on the device, newest first, capped so it can't grow without limit.
 */
class EventLog(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("vigil_log", Context.MODE_PRIVATE)

    fun add(entry: LogEntry) = synchronized(LOCK) {
        val items = list().toMutableList()
        items.add(0, entry)
        save(items.take(MAX_ENTRIES))
    }

    fun list(): List<LogEntry> = synchronized(LOCK) {
        val raw = prefs.getString(KEY_LOG, "[]").orEmpty()
        val out = mutableListOf<LogEntry>()
        runCatching {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                out += LogEntry(
                    at = item.optLong("at"),
                    title = item.optString("title"),
                    detail = item.optString("detail"),
                    actor = item.optString("actor"),
                )
            }
        }
        out
    }

    private fun save(items: List<LogEntry>) {
        val array = JSONArray()
        items.forEach {
            array.put(
                JSONObject()
                    .put("at", it.at)
                    .put("title", it.title)
                    .put("detail", it.detail)
                    .put("actor", it.actor)
            )
        }
        prefs.edit().putString(KEY_LOG, array.toString()).apply()
    }

    private companion object {
        val LOCK = Any()
        const val KEY_LOG = "entries"
        const val MAX_ENTRIES = 500
    }
}
