package com.deeper.vigil.data

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject

enum class ContactChannel { TELEGRAM, EMAIL, PHONE }

data class TrustedContact(
    val value: String,
    val label: String,
    val channel: ContactChannel,
    /**
     * True only for contacts the owner promoted with the hidden /add command: they may
     * send bot commands (Telegram) or SMS commands (phone, still secret-gated), not just
     * receive alerts. For a group chat id (negative) it means commands are accepted
     * inside that group — still only from the owner or a canControl person, never from
     * the whole group. Wipe and /add stay owner-only regardless.
     */
    val canControl: Boolean = false,
)

/**
 * The people who get the alerts, and the subset of them who can command the bot.
 *
 * - A Telegram contact gets the alerts; only one with [TrustedContact.canControl]
 *   (added by the owner with the hidden /add command) can also send commands.
 * - An email contact gets the alerts only.
 * - Removing someone takes every permission away at once, because the command check
 *   and the alert list both read this one list.
 *
 * Names, Telegram ids and emails are personal data, so the list and the owner Telegram id
 * live in [SecureStore] (EncryptedSharedPreferences). They used to be plaintext in
 * `vigil_trusted`; a plaintext copy found on read/write is migrated — copied encrypted, then
 * deleted — but only after it passes the same validation as a normal read. Corrupted
 * plaintext is left exactly where it is and reads keep failing closed, so a migration can
 * never launder bad data into encrypted storage or destroy the evidence of it. If encrypted
 * storage is unavailable, plaintext is kept and used (and logged) instead of bricking alert
 * delivery or owner command checks in background receivers; the next successful access
 * completes the migration.
 */
class TrustedContacts(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("vigil_trusted", Context.MODE_PRIVATE)
    private val secure = SecureStore.shared(context)

    var ownerTelegramId: String
        get() = synchronized(LOCK) {
            val stored = migratedValue(KEY_OWNER)
            stored.takeIf { it.isBlank() || OWNER_ID_PATTERN.matches(it) }.orEmpty()
        }
        set(value) {
            val clean = value.trim()
            val normalized = if (clean.isBlank() || OWNER_ID_PATTERN.matches(clean)) clean else ""
            synchronized(LOCK) {
                if (!writeValue(KEY_OWNER, normalized)) {
                    throw IllegalStateException("Unable to persist owner Telegram ID")
                }
            }
        }

    fun list(): List<TrustedContact> = synchronized(LOCK) {
        parseContacts(rawList())
    }

    /** Adds a contact from a Telegram id or an email address. Returns null when it can't be used. */
    fun add(raw: String, label: String, canControl: Boolean = false): TrustedContact? = synchronized(LOCK) {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return@synchronized null

        // A bare phone number is an SMS-alert contact (alerts only, never commands);
        // anything with @ is email, the rest is a Telegram id.
        val phone = com.deeper.vigil.notify.SmsAlertPolicy.normalizePhone(trimmed)
        val channel = when {
            trimmed.contains('@') && !trimmed.startsWith("@") -> ContactChannel.EMAIL
            // Phone contacts must carry a country code (+...): a bare digit string is a
            // Telegram id, which looks exactly like a phone number otherwise.
            phone.isNotEmpty() && trimmed.startsWith("+") &&
                trimmed.all { it.isDigit() || it in "+ -()" } -> ContactChannel.PHONE
            else -> ContactChannel.TELEGRAM
        }
        val value = when (channel) {
            ContactChannel.EMAIL -> trimmed.lowercase()
            ContactChannel.PHONE -> phone
            ContactChannel.TELEGRAM -> trimmed
        }
        if (value.length > MAX_CONTACT_VALUE_LENGTH || label.trim().length > MAX_LABEL_LENGTH) return@synchronized null
        if (channel == ContactChannel.EMAIL && !EMAIL_PATTERN.matches(value)) return@synchronized null
        if (channel == ContactChannel.TELEGRAM && !TELEGRAM_TARGET_PATTERN.matches(value)) return@synchronized null
        if (channel == ContactChannel.TELEGRAM && value == ownerTelegramId) return@synchronized null
        // Control needs a command channel: email can never command anything.
        if (canControl && channel == ContactChannel.EMAIL) return@synchronized null

        val contact = TrustedContact(value, label.trim().ifEmpty { value }, channel, canControl)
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
     * Who may send bot commands: the owner, plus Telegram contacts the owner promoted
     * with /add (canControl). A group contact (negative id) never matches a sender id,
     * so being in an added group grants nobody anything by itself.
     */
    fun canCommand(senderId: String): Boolean {
        val clean = senderId.trim().removePrefix("@")
        if (clean.isEmpty()) return false
        if (clean == ownerTelegramId) return true
        return list().any {
            it.channel == ContactChannel.TELEGRAM && it.canControl && it.value == clean
        }
    }

    /** The owner alone. Wipe, /add and other sensitive paths check this, not canCommand. */
    fun isOwner(senderId: String): Boolean {
        val clean = senderId.trim().removePrefix("@")
        return clean.isNotEmpty() && clean == ownerTelegramId
    }

    /** Telegram ids of promoted controllers (people, not groups). */
    fun controllerTelegramIds(): Set<String> = list()
        .filter { it.channel == ContactChannel.TELEGRAM && it.canControl && !it.value.startsWith("-") }
        .map { it.value }
        .toSet()

    /** Group chat ids (negative) where owner/controller commands are accepted. */
    fun trustedGroupIds(): Set<String> = list()
        .filter { it.channel == ContactChannel.TELEGRAM && it.canControl && it.value.startsWith("-") }
        .map { it.value }
        .toSet()

    /** Digits of phone contacts promoted with /add; SMS commands still need the secret. */
    fun controllerPhoneDigits(): List<String> = list()
        .filter { it.channel == ContactChannel.PHONE && it.canControl }
        .map { it.value.filter { ch -> ch.isDigit() } }
        .filter { it.isNotEmpty() }

    /** Everyone who gets the alerts: the owner plus every contact, each on its own channel. */
    fun alertRecipients(): List<TrustedContact> = list()

    fun emails(): List<String> = list().filter { it.channel == ContactChannel.EMAIL }.map { it.value }

    fun telegramIds(): List<String> = list().filter { it.channel == ContactChannel.TELEGRAM }.map { it.value }

    /** Phone numbers that may receive critical SMS alerts when the internet is down. */
    fun phones(): List<String> = list().filter { it.channel == ContactChannel.PHONE }.map { it.value }

    private fun save(items: List<TrustedContact>) {
        require(items.size <= MAX_CONTACTS) { "Too many trusted contacts" }
        require(items.all {
            it.value.isNotBlank() &&
                it.value.length <= MAX_CONTACT_VALUE_LENGTH &&
                it.label.length <= MAX_LABEL_LENGTH &&
                (it.channel != ContactChannel.EMAIL || EMAIL_PATTERN.matches(it.value)) &&
                (it.channel != ContactChannel.TELEGRAM || TELEGRAM_TARGET_PATTERN.matches(it.value)) &&
                (it.channel != ContactChannel.PHONE ||
                    com.deeper.vigil.notify.SmsAlertPolicy.normalizePhone(it.value).isNotEmpty())
        }) { "Invalid trusted contact" }

        val array = JSONArray()
        items.forEach {
            array.put(
                JSONObject()
                    .put("value", it.value)
                    .put("label", it.label)
                    .put("channel", it.channel.name)
                    .put("control", it.canControl)
            )
        }
        check(writeValue(KEY_LIST, array.toString())) {
            "Could not persist trusted contacts"
        }
    }

    /**
     * The serialized list from wherever it currently lives. Plaintext is validated before it
     * is migrated: [parseContacts] throws on corruption and the plaintext is left untouched,
     * so reads/adds/removes keep failing closed exactly as they did before encryption.
     * Caller must hold [LOCK].
     */
    private fun rawList(): String {
        val plain = plaintextValue(KEY_LIST)
        if (plain != null) {
            parseContacts(plain)
            migratePlaintext(KEY_LIST, plain)
            return plain
        }
        return secure.getOrNull(KEY_LIST) ?: "[]"
    }

    /** Caller must hold [LOCK]. Plaintext, when present, is the newest copy; see class doc. */
    private fun migratedValue(key: String): String {
        val plain = plaintextValue(key)
        if (plain != null) {
            migratePlaintext(key, plain)
            return plain
        }
        return secure.getOrNull(key).orEmpty()
    }

    private fun plaintextValue(key: String): String? = try {
        if (prefs.contains(key)) prefs.getString(key, null) else null
    } catch (error: Exception) {
        throw IllegalStateException("Trusted contacts storage is corrupted", error)
    }

    /** Copies [plain] to encrypted storage, then deletes the plaintext copy. Best effort. */
    private fun migratePlaintext(key: String, plain: String) {
        if (secure.getOrNull(key) == plain || secure.tryPut(key, plain)) {
            if (!prefs.edit().remove(key).commit()) {
                Log.w(TAG, "Migrated trusted-contact data kept a plaintext copy that could not be deleted")
            }
        } else {
            warnMigrationDeferred()
        }
    }

    /**
     * Writes encrypted and removes any plaintext copy. Falls back to plaintext (logged) when
     * encrypted storage is unavailable so alert routing never bricks; false only when both
     * stores refuse. Caller must hold [LOCK].
     */
    private fun writeValue(key: String, value: String): Boolean {
        if (secure.tryPut(key, value)) {
            if (prefs.contains(key) && !prefs.edit().remove(key).commit()) {
                Log.w(TAG, "Encrypted trusted-contact data kept a plaintext copy that could not be deleted")
            }
            return true
        }
        warnMigrationDeferred()
        return prefs.edit().putString(key, value).commit()
    }

    private fun warnMigrationDeferred() {
        val now = System.currentTimeMillis()
        if (now - lastMigrationWarnAt >= MIGRATION_WARN_INTERVAL_MS) {
            lastMigrationWarnAt = now
            Log.w(TAG, "Encrypted storage unavailable; trusted contacts stay in plaintext for now")
        }
    }

    private fun parseContacts(raw: String): List<TrustedContact> {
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

        return buildList {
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
                if (channel == ContactChannel.PHONE &&
                    com.deeper.vigil.notify.SmsAlertPolicy.normalizePhone(value).isEmpty()
                ) {
                    throw IllegalStateException("Trusted contact entry $i has an invalid phone")
                }
                add(TrustedContact(value, label.ifEmpty { value }, channel, item.optBoolean("control", false)))
            }
        }
    }

    private companion object {
        const val TAG = "VigilTrustedContacts"
        val LOCK = Any()
        const val KEY_OWNER = "owner_telegram_id"
        const val KEY_LIST = "trusted_contacts"
        const val MAX_CONTACTS = 100
        const val MAX_CONTACT_VALUE_LENGTH = 254
        const val MAX_LABEL_LENGTH = 100
        const val MAX_SERIALIZED_CHARS = 64 * 1024
        const val MIGRATION_WARN_INTERVAL_MS = 60 * 60_000L

        @Volatile
        var lastMigrationWarnAt: Long = 0L

        val EMAIL_PATTERN = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")
        // Telegram Bot API accepts chat IDs, not @usernames, as chat_id. Negative ids are
        // group/supergroup chats; the owner's own id is always positive.
        val TELEGRAM_TARGET_PATTERN = Regex("^-?[0-9]{1,20}$")
        val OWNER_ID_PATTERN = Regex("^[0-9]{1,20}$")
    }
}
