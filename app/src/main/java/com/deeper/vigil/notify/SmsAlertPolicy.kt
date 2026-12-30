package com.deeper.vigil.notify

/**
 * Pure rules for the outbound-SMS fallback: critical alerts only, only when the internet
 * channels did not deliver, capped per day so a storm (or a thief triggering alerts) cannot
 * drain the owner's balance. Android-free so it is unit-testable.
 */
internal object SmsAlertPolicy {

    const val MAX_PER_DAY = 5
    const val MAX_TEXT_CHARS = 320

    fun shouldSend(
        critical: Boolean,
        enabled: Boolean,
        permissionGranted: Boolean,
        internetDelivered: Boolean,
        sentToday: Int,
        recipientCount: Int,
    ): Boolean =
        critical &&
            enabled &&
            permissionGranted &&
            !internetDelivered &&
            recipientCount > 0 &&
            sentToday < MAX_PER_DAY

    /** How many of [recipientCount] may still be texted today under the daily cap. */
    fun allowedRecipients(sentToday: Int, recipientCount: Int): Int =
        minOf(recipientCount, (MAX_PER_DAY - sentToday).coerceAtLeast(0))

    /** Short Arabic SMS body: title + detail, hard-truncated, never evidence content. */
    fun text(title: String, detail: String): String {
        val body = "🛡️ Vigil: ${title.trim()}\n${detail.trim()}".trim()
        if (body.length <= MAX_TEXT_CHARS) return body
        return body.take(MAX_TEXT_CHARS - 1).trimEnd() + "…"
    }

    /** Normalizes a phone for dedupe: keeps a leading +, digits only otherwise. */
    fun normalizePhone(raw: String): String {
        val trimmed = raw.trim()
        val digits = trimmed.filter { it.isDigit() }
        if (digits.length !in 7..15) return ""
        return if (trimmed.startsWith("+")) "+$digits" else digits
    }

    fun recipients(ownerPhone: String, contactPhones: List<String>): List<String> =
        (listOf(ownerPhone) + contactPhones)
            .map { normalizePhone(it) }
            .filter { it.isNotEmpty() }
            .distinctBy { it.filter { c -> c.isDigit() }.takeLast(10) }
}
