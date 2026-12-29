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
 *
 * The log is forensic data: malformed storage must never be interpreted as an empty log and
 * overwritten by the next event.
 */
class EventLog(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("vigil_log", Context.MODE_PRIVATE)

    /** Best-effort logging for security callbacks: corruption must not block protection actions. */
    fun tryAdd(entry: LogEntry): Boolean = runCatching { add(entry) }.isSuccess

    fun add(entry: LogEntry) = synchronized(LOCK) {
        validate(entry)
        val items = list().toMutableList()
        items.add(0, entry)
        save(items.take(MAX_ENTRIES))
    }

    fun list(): List<LogEntry> = synchronized(LOCK) {
        val raw = prefs.getString(KEY_LOG, "[]") ?: "[]"
        if (raw.length > MAX_SERIALIZED_CHARS) {
            throw IllegalStateException("Event log storage exceeds the supported size")
        }
        val array = try {
            JSONArray(raw)
        } catch (error: Exception) {
            throw IllegalStateException("Event log storage is corrupted", error)
        }
        if (array.length() > MAX_ENTRIES) {
            throw IllegalStateException("Event log contains too many entries")
        }

        buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i)
                    ?: throw IllegalStateException("Event log entry $i is invalid")
                val entry = try {
                    LogEntry(
                        at = item.getLong("at"),
                        title = item.getString("title"),
                        detail = item.getString("detail"),
                        actor = item.getString("actor"),
                    )
                } catch (error: Exception) {
                    throw IllegalStateException("Event log entry $i is incomplete", error)
                }
                try {
                    validate(entry)
                } catch (error: IllegalArgumentException) {
                    throw IllegalStateException("Event log entry $i failed validation", error)
                }
                add(entry)
            }
        }
    }

    private fun validate(entry: LogEntry) {
        require(entry.at > 0L) { "Invalid event timestamp" }
        require(entry.title.isNotBlank() && entry.title.length <= MAX_TITLE_LENGTH) {
            "Invalid event title"
        }
        require(entry.detail.length <= MAX_DETAIL_LENGTH) { "Event detail is too large" }
        require(entry.actor.length <= MAX_ACTOR_LENGTH) { "Event actor is too large" }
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
        val serialized = array.toString()
        check(serialized.length <= MAX_SERIALIZED_CHARS) {
            "Event log would exceed the supported storage size"
        }
        check(prefs.edit().putString(KEY_LOG, serialized).commit()) {
            "Could not persist event log"
        }
    }

    private companion object {
        val LOCK = Any()
        const val KEY_LOG = "entries"
        const val MAX_ENTRIES = 500
        const val MAX_SERIALIZED_CHARS = 512 * 1024
        const val MAX_TITLE_LENGTH = 160
        const val MAX_DETAIL_LENGTH = 4096
        const val MAX_ACTOR_LENGTH = 254
    }
}
