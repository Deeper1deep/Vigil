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
        get() = prefs.getString(KEY_OWNER, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_OWNER, value.trim()).apply()

    fun list(): List<TrustedContact> {
        val raw = prefs.getString(KEY_LIST, "[]").orEmpty()
        val out = mutableListOf<TrustedContact>()
        runCatching {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                val value = item.optString("value").trim()
                if (value.isEmpty()) continue
                val channel = when (item.optString("channel")) {
                    ContactChannel.EMAIL.name -> ContactChannel.EMAIL
                    else -> ContactChannel.TELEGRAM
                }
                out += TrustedContact(value, item.optString("label").ifEmpty { value }, channel)
            }
        }
        return out
    }

    /** Adds a contact from a Telegram id or an email address. Returns null when it can't be used. */
    fun add(raw: String, label: String): TrustedContact? {
        val trimmed = raw.trim().removePrefix("@")
        if (trimmed.isEmpty()) return null

        val channel = if (trimmed.contains('@')) ContactChannel.EMAIL else ContactChannel.TELEGRAM
        val value = if (channel == ContactChannel.EMAIL) trimmed.lowercase() else trimmed
        if (channel == ContactChannel.TELEGRAM && value == ownerTelegramId) return null

        val contact = TrustedContact(value, label.trim().ifEmpty { value }, channel)
        save(list().filterNot { it.value == value } + contact)
        return contact
    }

    fun remove(value: String) {
        save(list().filterNot { it.value == value.trim() })
    }

    fun isTrusted(senderId: String): Boolean {
        val clean = senderId.trim().removePrefix("@")
        return list().any { it.channel == ContactChannel.TELEGRAM && it.value == clean }
    }

    /** The bot answers only the owner and Telegram contacts. Everyone else is ignored. */
    fun canCommand(senderId: String): Boolean {
        val clean = senderId.trim().removePrefix("@")
        if (clean.isEmpty()) return false
        return clean == ownerTelegramId || isTrusted(clean)
    }

    /** Everyone who gets the alerts: the owner plus every contact, each on its own channel. */
    fun alertRecipients(): List<TrustedContact> = list()

    fun emails(): List<String> = list().filter { it.channel == ContactChannel.EMAIL }.map { it.value }

    fun telegramIds(): List<String> = list().filter { it.channel == ContactChannel.TELEGRAM }.map { it.value }

    private fun save(items: List<TrustedContact>) {
        val array = JSONArray()
        items.forEach {
            array.put(
                JSONObject()
                    .put("value", it.value)
                    .put("label", it.label)
                    .put("channel", it.channel.name)
            )
        }
        prefs.edit().putString(KEY_LIST, array.toString()).apply()
    }

    private companion object {
        const val KEY_OWNER = "owner_telegram_id"
        const val KEY_LIST = "trusted_contacts"
    }
}
