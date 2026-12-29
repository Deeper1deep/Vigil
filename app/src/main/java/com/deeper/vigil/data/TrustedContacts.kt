package com.deeper.vigil.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

enum class ContactChannel { TELEGRAM, EMAIL }

data class TrustedContact(
    val value: String,
    val label: String,
    val channel: ContactChannel,
)

/**
 * The people who get the alerts, and the subset of them who can command the bot.
 *
 * - A Telegram contact gets the alerts and can send commands.
 * - An email contact gets the alerts only.
 * - Removing someone takes every permission away at once, because the command check
 *   and the alert list both read this one list.
 */
class TrustedContacts(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("vigil_trusted", Context.MODE_PRIVATE)

    var ownerTelegramId: String
        get() = prefs.getString(KEY_OWNER, "").orEmpty().takeIf { it.isBlank() || TELEGRAM_TARGET_PATTERN.matches(it) }.orEmpty()
        set(value) {
            val clean = value.trim()
            val normalized = if (clean.isBlank() || TELEGRAM_TARGET_PATTERN.matches(clean)) clean else ""
            val saved = synchronized(LOCK) {
                prefs.edit().putString(KEY_OWNER, normalized).commit()
            }
            if (!saved) {
                throw IllegalStateException("Unable to persist owner Telegram ID")
            }
        }

    fun list(): List<TrustedContact> = synchronized(LOCK) {
        val raw = prefs.getString(KEY_LIST, "[]") ?: "[]"
        if (raw.length > MAX_SERIALIZED_CHARS) {
            throw IllegalStateException("Trusted contacts storage exceeds the supported size")
        }
        val array = try {
            JSONArray(raw)
        } catch (error: Exception) {
            throw IllegalStateException("Trusted contacts storage is corrupted", error)
        }
        if (array.length() > MAX_CONTACTS) {
            throw IllegalStateException("Trusted contacts storage contains too many entries")
        }

        buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i)
                    ?: throw IllegalStateException("Trusted contact entry $i is invalid")
                val value = item.optString("value").trim()
                val label = item.optString("label").trim()
                val channelName = item.optString("channel")
                if (value.isEmpty() || value.length > MAX_CONTACT_VALUE_LENGTH) {
                    throw IllegalStateException("Trusted contact entry $i has an invalid value")
                }
                if (label.length > MAX_LABEL_LENGTH) {
                    throw IllegalStateException("Trusted contact entry $i has an invalid label")
                }
                val channel = try {
                    ContactChannel.valueOf(channelName)
                } catch (error: Exception) {
                    throw IllegalStateException("Trusted contact entry $i has an invalid channel", error)
                }
                if (channel == ContactChannel.EMAIL && !EMAIL_PATTERN.matches(value)) {
                    throw IllegalStateException("Trusted contact entry $i has an invalid email")
                }
                if (channel == ContactChannel.TELEGRAM && !TELEGRAM_TARGET_PATTERN.matches(value)) {
                    throw IllegalStateException("Trusted contact entry $i has an invalid Telegram target")
                }
                add(TrustedContact(value, label.ifEmpty { value }, channel))
            }
        }
    }

    /** Adds a contact from a Telegram id or an email address. Returns null when it can't be used. */
    fun add(raw: String, label: String): TrustedContact? = synchronized(LOCK) {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return@synchronized null

        val channel = if (trimmed.contains('@') && !trimmed.startsWith("@")) {
            ContactChannel.EMAIL
        } else {
            ContactChannel.TELEGRAM
        }
        val value = if (channel == ContactChannel.EMAIL) {
            trimmed.lowercase()
        } else {
            trimmed
        }
        if (value.length > MAX_CONTACT_VALUE_LENGTH || label.trim().length > MAX_LABEL_LENGTH) return@synchronized null
        if (channel == ContactChannel.EMAIL && !EMAIL_PATTERN.matches(value)) return@synchronized null
        if (channel == ContactChannel.TELEGRAM && !TELEGRAM_TARGET_PATTERN.matches(value)) return@synchronized null
        if (channel == ContactChannel.TELEGRAM && value == ownerTelegramId) return@synchronized null

        val contact = TrustedContact(value, label.trim().ifEmpty { value }, channel)
        save(list().filterNot { it.value == value } + contact)
        return contact
    }

    fun remove(value: String) = synchronized(LOCK) {
        val clean = value.trim().lowercase()
        save(list().filterNot {
            it.value.lowercase() == clean || it.value.removePrefix("@").lowercase() == clean.removePrefix("@")
        })
    }

    fun isTrusted(senderId: String): Boolean {
        val clean = senderId.trim().removePrefix("@")
        return list().any { it.channel == ContactChannel.TELEGRAM && it.value == clean }
    }

    /**
     * Commands are owner-only. Trusted contacts receive alerts; they must never be able to
     * track location, disarm the lock, or attempt a wipe if their account is compromised.
     */
    fun canCommand(senderId: String): Boolean {
        val clean = senderId.trim().removePrefix("@")
        return clean.isNotEmpty() && clean == ownerTelegramId
    }

    fun isOwner(senderId: String): Boolean = canCommand(senderId)

    /** Everyone who gets the alerts: the owner plus every contact, each on its own channel. */
    fun alertRecipients(): List<TrustedContact> = list()

    fun emails(): List<String> = list().filter { it.channel == ContactChannel.EMAIL }.map { it.value }

    fun telegramIds(): List<String> = list().filter { it.channel == ContactChannel.TELEGRAM }.map { it.value }

    private fun save(items: List<TrustedContact>) {
        require(items.size <= MAX_CONTACTS) { "Too many trusted contacts" }
        require(items.all {
            it.value.isNotBlank() &&
                it.value.length <= MAX_CONTACT_VALUE_LENGTH &&
                it.label.length <= MAX_LABEL_LENGTH &&
                (it.channel != ContactChannel.EMAIL || EMAIL_PATTERN.matches(it.value)) &&
                (it.channel != ContactChannel.TELEGRAM || TELEGRAM_TARGET_PATTERN.matches(it.value))
        }) { "Invalid trusted contact" }

        val array = JSONArray()
        items.forEach {
            array.put(
                JSONObject()
                    .put("value", it.value)
                    .put("label", it.label)
                    .put("channel", it.channel.name)
            )
        }
        check(prefs.edit().putString(KEY_LIST, array.toString()).commit()) {
            "Could not persist trusted contacts"
        }
    }

    private companion object {
        val LOCK = Any()
        const val KEY_OWNER = "owner_telegram_id"
        const val KEY_LIST = "trusted_contacts"
        const val MAX_CONTACTS = 100
        const val MAX_CONTACT_VALUE_LENGTH = 254
        const val MAX_LABEL_LENGTH = 100
        const val MAX_SERIALIZED_CHARS = 64 * 1024
        val EMAIL_PATTERN = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")
        // Telegram Bot API accepts private-user chat IDs, not private-user @usernames, as chat_id.
        val TELEGRAM_TARGET_PATTERN = Regex("^[0-9]{1,20}$")
    }
}
