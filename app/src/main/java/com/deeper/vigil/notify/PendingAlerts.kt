package com.deeper.vigil.notify

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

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
    /** Telegram already accepted this alert; never resend it while another destination retries. */
    val telegramDelivered: Boolean = false,
    val attempts: Int = 0,
    val nextAttemptAt: Long = 0L,
)

class PendingAlerts(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("vigil_pending", Context.MODE_PRIVATE)

    fun add(title: String, detail: String) = synchronized(LOCK) {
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
        items.add(PendingAlert(now, safeTitle, safeDetail))
        save(items)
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

    fun list(): List<PendingAlert> = synchronized(LOCK) { readItems() }

    /** Atomically returns and clears the current batch; concurrent additions are not lost. */
    fun takeAll(): List<PendingAlert> = synchronized(LOCK) {
        val items = readItems()
        save(emptyList())
        items
    }

    // Identity is (at, title, detail): delivery flags change while an alert is being sent,
    // so full data-class equality would fail to find the stored copy and leave it queued.
    private fun PendingAlert.sameAlert(other: PendingAlert): Boolean =
        at == other.at && title == other.title && detail == other.detail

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

    /** Called when the owner saves new SMTP credentials, so queued alerts may retry email. */
    fun clearEmailPermanentFailures() = synchronized(LOCK) {
        save(readItems().map { it.copy(emailPermanentlyFailed = false) })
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
                add(
                    PendingAlert(
                        at, title, detail,
                        item.optBoolean("emailPermanentlyFailed", false),
                        item.optBoolean("telegramDelivered", false),
                        item.optInt("attempts", 0),
                        item.optLong("nextAttemptAt", 0L),
                    )
                )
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
            array.put(
                JSONObject().put("at", it.at).put("title", it.title).put("detail", it.detail)
                    .put("emailPermanentlyFailed", it.emailPermanentlyFailed)
                    .put("telegramDelivered", it.telegramDelivered)
                    .put("attempts", it.attempts)
                    .put("nextAttemptAt", it.nextAttemptAt)
            )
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
        const val TTL_MS = 7L * 24 * 60 * 60 * 1000
    }
}
