package com.deeper.vigil.notify

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Durable queue for alerts that have not reached every currently configured destination.
 * Access is serialized across instances in this process to avoid lost updates.
 */
data class PendingAlert(
    val at: Long,
    val title: String,
    val detail: String,
    /** Email permanently rejected this alert (e.g. SMTP 535); do not retry until credentials change. */
    val emailPermanentlyFailed: Boolean = false,
    /** Legacy all-target success marker retained for queue entries written by older versions. */
    val telegramDelivered: Boolean = false,
    val attempts: Int = 0,
    val nextAttemptAt: Long = 0L,
    /** Stable target keys already accepted by Telegram. */
    val telegramDeliveredTargets: Set<String> = emptySet(),
    /** Stable target keys permanently rejected by Telegram; never retry unchanged targets. */
    val telegramPermanentlyFailedTargets: Set<String> = emptySet(),
    /** Stable queue identity; required because identical events are distinct alerts. */
    val id: String = UUID.randomUUID().toString(),
    /** Critical SMS fallback already sent for this alert; never text the same alert twice. */
    val smsSent: Boolean = false,
)

class PendingAlerts(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("vigil_pending", Context.MODE_PRIVATE)

    fun add(title: String, detail: String): PendingAlert = synchronized(LOCK) {
        require(title.isNotBlank()) { "Pending alert title is invalid" }
        // Truncate instead of dropping: a long detail must never lose the alert itself.
        val safeTitle = title.take(MAX_TITLE_LENGTH)
        val safeDetail = detail.take(MAX_DETAIL_LENGTH)
        val now = System.currentTimeMillis()
        val items = readItems()
            .filter { now - it.at < TTL_MS }
            .toMutableList()
        check(items.size < MAX) {
            "Pending alert queue is full; refusing to discard older alerts"
        }
        val item = PendingAlert(now, safeTitle, safeDetail)
        items.add(item)
        save(items)
        item
    }

    fun markSmsSent(item: PendingAlert) = synchronized(LOCK) {
        save(readItems().map { if (it.sameAlert(item)) it.copy(smsSent = true) else it })
    }

    /** Record a failed attempt with exponential backoff, capped at one hour. */
    fun markAttemptFailed(item: PendingAlert) = synchronized(LOCK) {
        save(readItems().map {
            if (it.sameAlert(item)) {
                val attempts = it.attempts + 1
                val delay = minOf(60_000L shl minOf(attempts, 6), 3_600_000L)
                it.copy(attempts = attempts, nextAttemptAt = System.currentTimeMillis() + delay)
            } else {
                it
            }
        })
    }

    /** Returns only live alerts and durably removes entries older than the seven-day TTL. */
    fun list(): List<PendingAlert> = synchronized(LOCK) {
        val items = readItems()
        val live = items.filter { System.currentTimeMillis() - it.at < TTL_MS }
        val stored = JSONArray(prefs.getString(KEY, "[]").orEmpty())
        val needsIdMigration = (0 until stored.length()).any { !stored.getJSONObject(it).has("id") }
        if (live.size != items.size || needsIdMigration) save(live)
        live
    }

    /** Atomically returns and clears the current live batch; concurrent additions are not lost. */
    fun takeAll(): List<PendingAlert> = synchronized(LOCK) {
        val items = list()
        save(emptyList())
        items
    }

    // Queue identity is stable across delivery-state changes and distinguishes identical events.
    private fun PendingAlert.sameAlert(other: PendingAlert): Boolean = id == other.id

    fun remove(item: PendingAlert) = synchronized(LOCK) {
        val items = readItems().toMutableList()
        val index = items.indexOfFirst { it.sameAlert(item) }
        if (index >= 0) items.removeAt(index)
        save(items)
    }

    fun markEmailPermanentlyFailed(item: PendingAlert) = synchronized(LOCK) {
        save(readItems().map { if (it.sameAlert(item)) it.copy(emailPermanentlyFailed = true) else it })
    }

    fun markTelegramDelivered(item: PendingAlert) = synchronized(LOCK) {
        save(readItems().map { if (it.sameAlert(item)) it.copy(telegramDelivered = true) else it })
    }

    fun markTelegramTargetDelivered(item: PendingAlert, targetKey: String) = synchronized(LOCK) {
        require(targetKey.isNotBlank())
        save(readItems().map {
            if (it.sameAlert(item)) it.copy(
                telegramDeliveredTargets = it.telegramDeliveredTargets + targetKey,
                telegramPermanentlyFailedTargets = it.telegramPermanentlyFailedTargets - targetKey,
            ) else it
        })
    }

    fun markTelegramTargetPermanentlyFailed(item: PendingAlert, targetKey: String) = synchronized(LOCK) {
        require(targetKey.isNotBlank())
        save(readItems().map {
            if (it.sameAlert(item)) it.copy(
                telegramPermanentlyFailedTargets = it.telegramPermanentlyFailedTargets + targetKey,
                telegramDeliveredTargets = it.telegramDeliveredTargets - targetKey,
            ) else it
        })
    }

    /** Called when the owner saves new SMTP credentials, so queued alerts may retry email. */
    fun clearEmailPermanentFailures() = synchronized(LOCK) {
        save(readItems().map { it.copy(emailPermanentlyFailed = false) })
    }

    fun clear() = synchronized(LOCK) { save(emptyList()) }

    private fun readItems(): List<PendingAlert> = try {
        val array = JSONArray(prefs.getString(KEY, "[]").orEmpty())
        require(array.length() <= MAX) { "Pending alert queue exceeds its limit" }
        val items = buildList {
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                require(item.has("at") && item.has("title") && item.has("detail")) {
                    "Pending alert entry is missing required fields"
                }
                val at = item.optLong("at", -1L)
                val title = item.optString("title")
                val detail = item.optString("detail")
                // Migrate old records deterministically; list() persists these IDs before
                // dispatch so future updates remain tied to exactly one duplicate event.
                val id = item.optString("id").takeIf { it.isNotBlank() }
                    ?: UUID.nameUUIDFromBytes("$i\u0000$at\u0000$title\u0000$detail".toByteArray(Charsets.UTF_8)).toString()
                require(id.length <= 128) { "Pending alert ID is invalid" }
                require(
                    at > 0L &&
                        title.isNotBlank() &&
                        title.length <= MAX_TITLE_LENGTH &&
                        detail.length <= MAX_DETAIL_LENGTH
                ) { "Pending alert entry is invalid" }
                add(
                    PendingAlert(
                        at, title, detail,
                        item.optBoolean("emailPermanentlyFailed", false),
                        item.optBoolean("telegramDelivered", false),
                        item.optInt("attempts", 0),
                        item.optLong("nextAttemptAt", 0L),
                        item.optJSONArray("telegramDeliveredTargets").toStringSet(),
                        item.optJSONArray("telegramPermanentlyFailedTargets").toStringSet(),
                        id,
                        item.optBoolean("smsSent", false),
                    )
                )
            }
        }
        require(items.map { it.id }.distinct().size == items.size) {
            "Pending alert IDs are duplicated"
        }
        items
    } catch (error: Exception) {
        throw IllegalStateException(
            "Pending alert queue is corrupted; refusing to overwrite queued alerts",
            error,
        )
    }

    private fun save(items: List<PendingAlert>) {
        val array = JSONArray()
        items.forEach {
            array.put(
                JSONObject().put("id", it.id).put("at", it.at).put("title", it.title).put("detail", it.detail)
                    .put("emailPermanentlyFailed", it.emailPermanentlyFailed)
                    .put("telegramDelivered", it.telegramDelivered)
                    .put("attempts", it.attempts)
                    .put("nextAttemptAt", it.nextAttemptAt)
                    .put("telegramDeliveredTargets", JSONArray().apply {
                        it.telegramDeliveredTargets.sorted().forEach(::put)
                    })
                    .put("smsSent", it.smsSent)
                    .put("telegramPermanentlyFailedTargets", JSONArray().apply {
                        it.telegramPermanentlyFailedTargets.sorted().forEach(::put)
                    })
            )
        }
        check(prefs.edit().putString(KEY, array.toString()).commit()) {
            "Unable to persist pending alerts"
        }
    }

    private fun JSONArray?.toStringSet(): Set<String> {
        if (this == null) return emptySet()
        return buildSet {
            for (index in 0 until length()) {
                val value = optString(index)
                require(value.isNotBlank()) { "Pending alert target key is invalid" }
                add(value)
            }
        }
    }

    private companion object {
        val LOCK = Any()
        const val KEY = "queue"
        const val MAX = 50
        const val MAX_TITLE_LENGTH = 160
        const val MAX_DETAIL_LENGTH = 4096
        const val TTL_MS = 7L * 24 * 60 * 60 * 1000
    }
}
