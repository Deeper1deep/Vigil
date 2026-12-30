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

    /**
     * Best-effort logging for security callbacks: corruption must not block protection actions.
     * [coalesceKey] lets a caller mark an entry as unauthenticated noise explicitly; known
     * rejection titles are coalesced even without it, so existing callers are covered.
     */
    fun tryAdd(entry: LogEntry, coalesceKey: String? = null): Boolean =
        runCatching { add(entry, coalesceKey) }.isSuccess

    fun add(entry: LogEntry, coalesceKey: String? = null) = synchronized(LOCK) {
        validate(entry)
        val merged = EventLogPolicy.merge(list(), entry, coalesceKey)
        save(EventLogPolicy.trim(merged, MAX_ENTRIES))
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

/**
 * Pure coalesce/trim rules for [EventLog], kept Android-free so they are unit-testable.
 *
 * Unauthenticated rejection entries (strangers probing the bot/SMS commands) are coalesced
 * per title+actor inside a window and are always evicted before authenticated/security
 * entries when trimming, so a rejection flood can never push real events out of the log.
 */
internal object EventLogPolicy {

    const val COALESCE_WINDOW_MS = 10 * 60_000L
    private const val MAX_DETAIL_LENGTH = 4096

    /** Titles written for refused unauthenticated commands (TelegramBot / SmsCommandReceiver). */
    private val REJECTION_TITLES = setOf(
        "أمر من شات مش خاص",
        "البوت مستني ربط المالك",
        "أمر من رقم مش موثوق",
        "رسالة أمر من رقم مش معروف",
        "رسالة أمر خارج نافذة الصلاحية",
        "رسالة أمر بسر غلط",
        "رسالة أمر مكررة",
    )

    private val COUNT_SUFFIX = Regex(""" \(اتكرر (\d+) مرة\)$""")

    fun isUnauthenticatedRejection(title: String): Boolean = title in REJECTION_TITLES

    /**
     * Inserts [entry] newest-first, or folds it into a recent identical rejection entry
     * (same title and actor, or same explicit [coalesceKey]) bumping its repeat count.
     */
    fun merge(
        existing: List<LogEntry>,
        entry: LogEntry,
        coalesceKey: String? = null,
    ): List<LogEntry> {
        val coalescable = coalesceKey != null || isUnauthenticatedRejection(entry.title)
        if (!coalescable) return listOf(entry) + existing
        val index = existing.indexOfFirst { candidate ->
            candidate.title == entry.title &&
                candidate.actor == entry.actor &&
                entry.at - candidate.at in 0..COALESCE_WINDOW_MS
        }
        if (index < 0) return listOf(entry) + existing
        val previous = existing[index]
        val previousCount = COUNT_SUFFIX.find(previous.detail)
            ?.groupValues?.get(1)?.toIntOrNull() ?: 1
        val baseDetail = COUNT_SUFFIX.replace(previous.detail, "")
        val suffix = " (اتكرر ${previousCount + 1} مرة)"
        val merged = previous.copy(
            at = entry.at,
            detail = baseDetail.take(MAX_DETAIL_LENGTH - suffix.length) + suffix,
        )
        return listOf(merged) + existing.filterIndexed { i, _ -> i != index }
    }

    /**
     * Caps [entries] (newest first) at [max], evicting the oldest unauthenticated rejection
     * entries first. Authenticated/security entries are only dropped when they alone exceed
     * the cap, oldest first.
     */
    fun trim(entries: List<LogEntry>, max: Int): List<LogEntry> {
        if (entries.size <= max) return entries
        val result = entries.toMutableList()
        while (result.size > max) {
            val evict = result.indexOfLast { isUnauthenticatedRejection(it.title) }
            result.removeAt(if (evict >= 0) evict else result.lastIndex)
        }
        return result
    }
}
