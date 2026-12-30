package com.deeper.vigil.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** User-facing failure while exporting/importing settings; message is Arabic. */
class SettingsTransferException(message: String, cause: Throwable? = null) :
    Exception(message, cause)

/** What an import actually changed, so the UI can report exact counts. */
data class SettingsImportReport(
    val settingsApplied: Int,
    val contactsImported: Int,
    val contactsSkipped: Int,
    val skipped: List<String>,
) {
    fun summaryArabic(): String = buildString {
        append("تم الاستيراد: $settingsApplied إعداد")
        append(" و$contactsImported جهة اتصال موثوقة")
        if (contactsSkipped > 0) append(" (اتخطّى $contactsSkipped جهة لأنها موجودة أو هي صاحب الجهاز)")
        append(".")
        if (skipped.isNotEmpty()) {
            append("\nاتخطّى: ")
            append(skipped.joinToString("، "))
            append(".")
        }
        append("\nجهات الاتصال الموجودة أصلًا على الجهاز ما اتمسحتش؛ الاستيراد بيضيف وبيحدّث بس.")
    }
}

/**
 * Encrypted settings backup: export/import through a file the owner picks.
 *
 * The file is a versioned JSON envelope whose payload is encrypted with a key
 * derived from the owner's passphrase (PBKDF2-HMAC-SHA256, 120k iterations,
 * random 16-byte salt) and AES-256-GCM (random 12-byte IV, header bound as
 * AAD). Secrets (bot token, SMTP password, lock/wipe code hashes) travel only
 * inside that encrypted payload; nothing is ever written in plaintext.
 *
 * [encrypt]/[decrypt] are pure (no Android types) so they are unit-tested on
 * the JVM; the payload build/apply below uses only the public
 * [VigilSettings]/[TrustedContacts] APIs.
 */
object SettingsTransfer {

    const val MAGIC = "VIGIL_SETTINGS"
    const val VERSION = 1
    const val ITERATIONS = 120_000
    const val MIN_PASSPHRASE_LENGTH = 8

    /** Raw pref key shared with the charger-alerts feature; same file VigilSettings uses. */
    const val CHARGER_ALERTS_KEY = "charger_alerts"
    private const val SETTINGS_PREFS = "vigil_settings"

    private const val PAYLOAD_VERSION = 1
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val KEY_BITS = 256
    private const val GCM_TAG_BITS = 128
    private const val MAX_ENVELOPE_CHARS = 1_000_000
    private const val MIN_ACCEPTED_ITERATIONS = 100_000
    private const val MAX_ACCEPTED_ITERATIONS = 2_000_000

    /** Things deliberately not in the file, for the UI to state plainly. */
    val EXCLUDED_ARABIC: List<String> = listOf(
        "سر أوامر الرسائل SMS (ملوش طريقة استيراد، وهيتولّد سر جديد على الجهاز الجديد)",
        "حالة التشغيل المؤقتة (عدادات المحاولات، الإزعاج المؤقت، إزاحة تيليجرام، آخر شريحة)",
    )

    // ------------------------------------------------------------------ crypto

    /**
     * Encrypts [plaintext] under [passphrase] and returns the JSON envelope.
     * Throws [SettingsTransferException] for a too-short passphrase.
     */
    fun encrypt(plaintext: String, passphrase: String): String {
        if (passphrase.length < MIN_PASSPHRASE_LENGTH) {
            throw SettingsTransferException(
                "كلمة سر التصدير لازم تكون $MIN_PASSPHRASE_LENGTH حروف على الأقل."
            )
        }
        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, deriveKey(passphrase, salt, ITERATIONS), GCMParameterSpec(GCM_TAG_BITS, iv))
            updateAAD(aad())
        }
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val encoder = Base64.getEncoder()
        return buildString {
            append("{\"magic\":\"").append(MAGIC).append('"')
            append(",\"version\":").append(VERSION)
            append(",\"kdf\":\"PBKDF2WithHmacSHA256\"")
            append(",\"iterations\":").append(ITERATIONS)
            append(",\"salt\":\"").append(encoder.encodeToString(salt)).append('"')
            append(",\"iv\":\"").append(encoder.encodeToString(iv)).append('"')
            append(",\"ciphertext\":\"").append(encoder.encodeToString(ciphertext)).append('"')
            append('}')
        }
    }

    /**
     * Decrypts an envelope produced by [encrypt]. Throws
     * [SettingsTransferException] on a wrong passphrase, a tampered or
     * corrupt file, or an unsupported version — GCM authentication makes a
     * wrong passphrase indistinguishable from tampering, by design.
     */
    fun decrypt(envelope: String, passphrase: String): String {
        if (passphrase.isEmpty()) {
            throw SettingsTransferException("اكتب كلمة سر الاستيراد الأول.")
        }
        if (envelope.length > MAX_ENVELOPE_CHARS) {
            throw SettingsTransferException("الملف كبير زيادة عن اللزوم، مش ملف إعدادات Vigil.")
        }
        val magic = stringField(envelope, "magic")
            ?: throw corrupt()
        if (magic != MAGIC) throw corrupt()
        val version = intField(envelope, "version") ?: throw corrupt()
        if (version != VERSION) {
            throw SettingsTransferException(
                "إصدار ملف الإعدادات ($version) مش مدعوم في النسخة دي من التطبيق."
            )
        }
        val iterations = intField(envelope, "iterations") ?: throw corrupt()
        if (iterations !in MIN_ACCEPTED_ITERATIONS..MAX_ACCEPTED_ITERATIONS) throw corrupt()
        val salt = decodeField(envelope, "salt", SALT_BYTES)
        val iv = decodeField(envelope, "iv", IV_BYTES)
        val ciphertext = decodeField(envelope, "ciphertext", null)
        if (ciphertext.size <= GCM_TAG_BITS / 8) throw corrupt()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, deriveKey(passphrase, salt, iterations), GCMParameterSpec(GCM_TAG_BITS, iv))
            updateAAD(aad())
        }
        val plain = try {
            cipher.doFinal(ciphertext)
        } catch (error: AEADBadTagException) {
            throw SettingsTransferException(
                "كلمة السر غلط أو الملف متغيّر/تالف. مفيش أي إعداد اتغيّر.",
                error,
            )
        } catch (error: Exception) {
            throw corrupt(error)
        }
        return String(plain, Charsets.UTF_8)
    }

    private fun aad(): ByteArray = "$MAGIC:$VERSION".toByteArray(Charsets.UTF_8)

    private fun corrupt(cause: Throwable? = null) = SettingsTransferException(
        "الملف مش ملف إعدادات Vigil سليم، أو تالف. مفيش أي إعداد اتغيّر.",
        cause,
    )

    private fun deriveKey(passphrase: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val password = passphrase.toCharArray()
        val spec = PBEKeySpec(password, salt, iterations, KEY_BITS)
        return try {
            val encoded = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).encoded
            SecretKeySpec(encoded, "AES")
        } finally {
            spec.clearPassword()
            password.fill('\u0000')
        }
    }

    private fun stringField(json: String, name: String): String? =
        Regex("\"$name\"\\s*:\\s*\"([^\"]*)\"").find(json)?.groupValues?.get(1)

    private fun intField(json: String, name: String): Int? =
        Regex("\"$name\"\\s*:\\s*([0-9]+)").find(json)?.groupValues?.get(1)?.toIntOrNull()

    private fun decodeField(json: String, name: String, expectedBytes: Int?): ByteArray {
        val encoded = stringField(json, name) ?: throw corrupt()
        val decoded = try {
            Base64.getDecoder().decode(encoded)
        } catch (error: IllegalArgumentException) {
            throw corrupt(error)
        }
        if (expectedBytes != null && decoded.size != expectedBytes) throw corrupt()
        return decoded
    }

    // ------------------------------------------------------------------ export

    /** Builds the encrypted envelope for the current settings + trusted contacts. */
    fun exportEnvelope(context: Context, passphrase: String): String =
        encrypt(buildPayload(context), passphrase)

    internal fun buildPayload(context: Context): String {
        val settings = VigilSettings(context)
        if (!settings.secureStorageAvailable) {
            // Secrets would read back empty and the backup would silently
            // lack the token/passwords/hashes. Refuse instead of lying.
            throw SettingsTransferException(
                "التخزين المشفر غير متاح، فالأسرار مش قابلة للقراءة والتصدير وقف " +
                    "بدل ما يعمل نسخة ناقصة من غير ما يقول."
            )
        }
        val contacts = TrustedContacts(context)
        val chargerAlerts = context.applicationContext
            .getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
            .getBoolean(CHARGER_ALERTS_KEY, false)
        val contactList = try {
            contacts.list()
        } catch (error: Exception) {
            throw SettingsTransferException(
                "جهات الاتصال الموثوقة مش قابلة للقراءة، فالتصدير وقف بدل ما يطلع ملف ناقص.",
                error,
            )
        }
        val settingsJson = JSONObject()
            .put("backupTarget", settings.backupTarget.name)
            .put("alertEmail", settings.alertEmail)
            .put("ownerPhone", settings.ownerPhone)
            .put("rewardText", settings.rewardText)
            .put("hideServiceNotification", settings.hideServiceNotification)
            .put("serviceMode", settings.serviceMode.name)
            .put("hideLauncher", settings.hideLauncher)
            .put("dualCameraEvidenceEnabled", settings.dualCameraEvidenceEnabled)
            .put("capturePhotos", settings.capturePhotos)
            .put("captureVideos", settings.captureVideos)
            .put("captureAudio", settings.captureAudio)
            .put("chargerAlerts", chargerAlerts)
            .put("ownerChatId", settings.ownerChatId)
            // Secrets: only ever inside the encrypted payload.
            .put("telegramBotToken", settings.telegramBotToken)
            .put("smtpUser", settings.smtpUser)
            .put("smtpPassword", settings.smtpPassword)
            .put("lockCodeHash", settings.lockCodeHash)
            .put("lockCodeLength", settings.lockCodeLength)
            .put("wipeCodeHash", settings.wipeCodeHash)
        val contactsJson = JSONArray()
        contactList.forEach { contact ->
            contactsJson.put(
                JSONObject()
                    .put("value", contact.value)
                    .put("label", contact.label)
                    .put("channel", contact.channel.name)
                    .put("control", contact.canControl)
            )
        }
        return JSONObject()
            .put("payloadVersion", PAYLOAD_VERSION)
            .put("exportedAt", System.currentTimeMillis())
            .put("settings", settingsJson)
            .put(
                "trustedContacts",
                JSONObject()
                    .put("ownerTelegramId", contacts.ownerTelegramId)
                    .put("contacts", contactsJson)
            )
            .put("excluded", JSONArray(listOf("sms_secret")))
            .toString()
    }

    // ------------------------------------------------------------------ import

    /**
     * Decrypts, fully validates, then applies an exported envelope. Nothing is
     * applied when validation fails; if applying itself fails midway, the
     * previous values are restored best-effort and an exception is thrown.
     */
    fun importEnvelope(context: Context, envelope: String, passphrase: String): SettingsImportReport {
        val plaintext = decrypt(envelope, passphrase)
        val parsed = parsePayload(plaintext)
        return applyParsed(context, parsed)
    }

    /** Validated import data; null means "field absent, leave current value". */
    internal class ParsedImport {
        var backupTarget: BackupTarget? = null
        var alertEmail: String? = null
        var ownerPhone: String? = null
        var rewardText: String? = null
        var hideServiceNotification: Boolean? = null
        var serviceMode: ServiceMode? = null
        var hideLauncher: Boolean? = null
        var dualCameraEvidenceEnabled: Boolean? = null
        var capturePhotos: Boolean? = null
        var captureVideos: Boolean? = null
        var captureAudio: Boolean? = null
        var chargerAlerts: Boolean? = null
        var ownerChatId: String? = null
        var telegramBotToken: String? = null
        var smtpUser: String? = null
        var smtpPassword: String? = null
        var lockCodeHash: String? = null
        var lockCodeLength: Int? = null
        var wipeCodeHash: String? = null
        var ownerTelegramId: String? = null
        var contacts: List<TrustedContact>? = null
        val skipped = mutableListOf<String>()

        val hasSecrets: Boolean
            get() = listOf(telegramBotToken, smtpUser, smtpPassword, lockCodeHash, wipeCodeHash)
                .any { !it.isNullOrEmpty() }
    }

    private val KNOWN_SETTINGS_KEYS = setOf(
        "backupTarget", "alertEmail", "ownerPhone", "rewardText",
        "hideServiceNotification", "serviceMode", "hideLauncher",
        "dualCameraEvidenceEnabled", "capturePhotos", "captureVideos",
        "captureAudio", "chargerAlerts", "ownerChatId", "telegramBotToken",
        "smtpUser", "smtpPassword", "lockCodeHash", "lockCodeLength", "wipeCodeHash",
    )

    private val EMAIL_PATTERN = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")
    private val TELEGRAM_ID_PATTERN = Regex("^[0-9]{1,20}$")
    // Contacts may also be group chats (negative ids); the owner id stays positive.
    private val TELEGRAM_TARGET_PATTERN = Regex("^-?[0-9]{1,20}$")
    private val CHAT_ID_PATTERN = Regex("^-?[0-9]{1,20}$")

    internal fun parsePayload(plaintext: String): ParsedImport {
        val root = try {
            JSONObject(plaintext)
        } catch (error: Exception) {
            throw corrupt(error)
        }
        if (root.optInt("payloadVersion", -1) != PAYLOAD_VERSION) {
            throw SettingsTransferException("محتوى ملف الإعدادات بإصدار مش مدعوم.")
        }
        val parsed = ParsedImport()
        val settingsJson = root.optJSONObject("settings")
            ?: throw corrupt()
        settingsJson.keys().forEach { key ->
            if (key !in KNOWN_SETTINGS_KEYS) {
                parsed.skipped += when (key) {
                    "smsSecret", "sms_secret" -> "سر أوامر الرسائل SMS (ملوش طريقة استيراد)"
                    else -> "إعداد غير معروف: $key"
                }
            }
        }
        parsed.backupTarget = enumField<BackupTarget>(settingsJson, "backupTarget")
        parsed.alertEmail = stringField(settingsJson, "alertEmail", 254)
        parsed.ownerPhone = stringField(settingsJson, "ownerPhone", 40)
        parsed.rewardText = stringField(settingsJson, "rewardText", 200)
        parsed.hideServiceNotification = booleanField(settingsJson, "hideServiceNotification")
        parsed.serviceMode = enumField<ServiceMode>(settingsJson, "serviceMode")
        parsed.hideLauncher = booleanField(settingsJson, "hideLauncher")
        parsed.dualCameraEvidenceEnabled = booleanField(settingsJson, "dualCameraEvidenceEnabled")
        parsed.capturePhotos = booleanField(settingsJson, "capturePhotos")
        parsed.captureVideos = booleanField(settingsJson, "captureVideos")
        parsed.captureAudio = booleanField(settingsJson, "captureAudio")
        parsed.chargerAlerts = booleanField(settingsJson, "chargerAlerts")
        parsed.ownerChatId = stringField(settingsJson, "ownerChatId", 21)?.also {
            if (it.isNotEmpty() && !CHAT_ID_PATTERN.matches(it)) throw corrupt()
        }
        parsed.telegramBotToken = stringField(settingsJson, "telegramBotToken", 512)
        parsed.smtpUser = stringField(settingsJson, "smtpUser", 254)
        parsed.smtpPassword = stringField(settingsJson, "smtpPassword", 512)
        parsed.lockCodeHash = hashField(settingsJson, "lockCodeHash")
        parsed.wipeCodeHash = hashField(settingsJson, "wipeCodeHash")
        parsed.lockCodeLength = intField(settingsJson, "lockCodeLength")?.also {
            if (it !in 4..8) throw corrupt()
        }

        val trustedJson = root.optJSONObject("trustedContacts")
        if (trustedJson != null) {
            parsed.ownerTelegramId = stringField(trustedJson, "ownerTelegramId", 20)?.also {
                if (it.isNotEmpty() && !TELEGRAM_ID_PATTERN.matches(it)) throw corrupt()
            }
            val array = trustedJson.optJSONArray("contacts")
            if (array != null) {
                if (array.length() > 100) throw corrupt()
                val seen = mutableSetOf<String>()
                parsed.contacts = buildList {
                    for (i in 0 until array.length()) {
                        val item = array.optJSONObject(i) ?: throw corrupt()
                        val value = stringField(item, "value", 254)?.trim().orEmpty()
                        val label = stringField(item, "label", 100)?.trim().orEmpty()
                        val channel = enumField<ContactChannel>(item, "channel") ?: throw corrupt()
                        val control = when {
                            !item.has("control") || item.isNull("control") -> false
                            item.get("control") is Boolean -> item.getBoolean("control")
                            else -> throw corrupt()
                        }
                        val valid = when (channel) {
                            ContactChannel.EMAIL -> EMAIL_PATTERN.matches(value)
                            ContactChannel.TELEGRAM -> TELEGRAM_TARGET_PATTERN.matches(value)
                            ContactChannel.PHONE ->
                                com.deeper.vigil.notify.SmsAlertPolicy.normalizePhone(value).isNotEmpty()
                        }
                        if (!valid) throw corrupt()
                        if (seen.add(value.lowercase())) {
                            add(TrustedContact(value, label.ifEmpty { value }, channel, control))
                        }
                    }
                }
            }
        }
        return parsed
    }

    private fun applyParsed(context: Context, parsed: ParsedImport): SettingsImportReport {
        val settings = VigilSettings(context)
        val contacts = TrustedContacts(context)
        val prefs = context.applicationContext
            .getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
        if (parsed.hasSecrets && !settings.secureStorageAvailable) {
            throw SettingsTransferException(
                "التخزين المشفر غير متاح على الجهاز ده، فالاستيراد وقف قبل أي تغيير " +
                    "بدل ما يحفظ التوكن أو كلمات السر مكشوفة."
            )
        }
        // Snapshot for best-effort rollback; contacts added are tracked too.
        val before = snapshot(settings, contacts, prefs.getBoolean(CHARGER_ALERTS_KEY, false))
        val addedContacts = mutableListOf<String>()
        var applied = 0
        var contactsImported = 0
        var contactsSkipped = 0
        val skipped = parsed.skipped.toMutableList()
        try {
            parsed.backupTarget?.let { settings.backupTarget = it; applied++ }
            parsed.alertEmail?.let { settings.alertEmail = it; applied++ }
            parsed.ownerPhone?.let { settings.ownerPhone = it; applied++ }
            parsed.rewardText?.let { settings.rewardText = it; applied++ }
            parsed.hideServiceNotification?.let { settings.hideServiceNotification = it; applied++ }
            parsed.serviceMode?.let { settings.serviceMode = it; applied++ }
            parsed.hideLauncher?.let { settings.hideLauncher = it; applied++ }
            parsed.dualCameraEvidenceEnabled?.let { settings.dualCameraEvidenceEnabled = it; applied++ }
            parsed.capturePhotos?.let { settings.capturePhotos = it; applied++ }
            parsed.captureVideos?.let { settings.captureVideos = it; applied++ }
            parsed.captureAudio?.let { settings.captureAudio = it; applied++ }
            parsed.chargerAlerts?.let {
                prefs.edit().putBoolean(CHARGER_ALERTS_KEY, it).apply(); applied++
            }
            parsed.ownerChatId?.let { settings.ownerChatId = it; applied++ }
            // Empty secrets in the file never clear credentials already on the
            // device; they are reported as skipped instead.
            applied += applySecret(parsed.telegramBotToken, "توكن تيليجرام (فاضي في الملف)", skipped) {
                settings.telegramBotToken = it
            }
            applied += applySecret(parsed.smtpUser, "إيميل الإرسال (فاضي في الملف)", skipped) {
                settings.smtpUser = it
            }
            applied += applySecret(parsed.smtpPassword, "كلمة سر الإيميل (فاضية في الملف)", skipped) {
                settings.smtpPassword = it
            }
            applied += applySecret(parsed.lockCodeHash, "كود القفل (مش موجود في الملف)", skipped) {
                settings.lockCodeHash = it
                parsed.lockCodeLength?.let { length -> settings.lockCodeLength = length }
                settings.lockAttempts = 0
                settings.lockoutUntil = 0L
            }
            if (parsed.lockCodeHash.isNullOrEmpty() && parsed.lockCodeLength != null) {
                skipped += "طول كود القفل (من غير كود في الملف)"
            }
            applied += applySecret(parsed.wipeCodeHash, "كود المسح (مش موجود في الملف)", skipped) {
                settings.wipeCodeHash = it
                settings.wipeFailures = 0
                settings.wipeLockedUntil = 0L
            }
            when {
                parsed.ownerTelegramId == null -> Unit
                parsed.ownerTelegramId!!.isEmpty() ->
                    skipped += "Telegram ID الخاص بيك (فاضي في الملف)"
                else -> {
                    contacts.ownerTelegramId = parsed.ownerTelegramId!!
                    applied++
                }
            }
            parsed.contacts?.forEach { contact ->
                val added = contacts.add(contact.value, contact.label, contact.canControl)
                if (added == null) {
                    contactsSkipped++
                } else {
                    contactsImported++
                    addedContacts += added.value
                }
            }
        } catch (error: Exception) {
            rollback(settings, contacts, prefs, before, addedContacts)
            if (error is SettingsTransferException) throw error
            throw SettingsTransferException(
                "الاستيراد وقف في النص، وحاولنا نرجّع القيم القديمة. ${error.message.orEmpty()}",
                error,
            )
        }
        return SettingsImportReport(applied, contactsImported, contactsSkipped, skipped)
    }

    /** Returns 1 when applied, 0 when absent/empty (empty is reported). */
    private inline fun applySecret(
        value: String?,
        skippedLabel: String,
        skipped: MutableList<String>,
        apply: (String) -> Unit,
    ): Int = when {
        value == null -> 0
        value.isEmpty() -> {
            skipped += skippedLabel
            0
        }
        else -> {
            apply(value)
            1
        }
    }

    private class Snapshot(
        val backupTarget: BackupTarget,
        val alertEmail: String,
        val ownerPhone: String,
        val rewardText: String,
        val hideServiceNotification: Boolean,
        val serviceMode: ServiceMode,
        val hideLauncher: Boolean,
        val dualCameraEvidenceEnabled: Boolean,
        val capturePhotos: Boolean,
        val captureVideos: Boolean,
        val captureAudio: Boolean,
        val chargerAlerts: Boolean,
        val ownerChatId: String,
        val telegramBotToken: String,
        val smtpUser: String,
        val smtpPassword: String,
        val lockCodeHash: String,
        val lockCodeLength: Int,
        val wipeCodeHash: String,
        val ownerTelegramId: String,
    )

    private fun snapshot(
        settings: VigilSettings,
        contacts: TrustedContacts,
        chargerAlerts: Boolean,
    ) = Snapshot(
        settings.backupTarget, settings.alertEmail, settings.ownerPhone,
        settings.rewardText, settings.hideServiceNotification, settings.serviceMode,
        settings.hideLauncher, settings.dualCameraEvidenceEnabled,
        settings.capturePhotos, settings.captureVideos, settings.captureAudio,
        chargerAlerts, settings.ownerChatId, settings.telegramBotToken,
        settings.smtpUser, settings.smtpPassword, settings.lockCodeHash,
        settings.lockCodeLength, settings.wipeCodeHash,
        runCatching { contacts.ownerTelegramId }.getOrDefault(""),
    )

    private fun rollback(
        settings: VigilSettings,
        contacts: TrustedContacts,
        prefs: android.content.SharedPreferences,
        before: Snapshot,
        addedContacts: List<String>,
    ) {
        runCatching {
            settings.backupTarget = before.backupTarget
            settings.alertEmail = before.alertEmail
            settings.ownerPhone = before.ownerPhone
            settings.rewardText = before.rewardText
            settings.hideServiceNotification = before.hideServiceNotification
            settings.serviceMode = before.serviceMode
            settings.hideLauncher = before.hideLauncher
            settings.dualCameraEvidenceEnabled = before.dualCameraEvidenceEnabled
            settings.capturePhotos = before.capturePhotos
            settings.captureVideos = before.captureVideos
            settings.captureAudio = before.captureAudio
            prefs.edit().putBoolean(CHARGER_ALERTS_KEY, before.chargerAlerts).apply()
            settings.ownerChatId = before.ownerChatId
            settings.telegramBotToken = before.telegramBotToken
            settings.smtpUser = before.smtpUser
            settings.smtpPassword = before.smtpPassword
            settings.lockCodeHash = before.lockCodeHash
            settings.lockCodeLength = before.lockCodeLength
            settings.wipeCodeHash = before.wipeCodeHash
            contacts.ownerTelegramId = before.ownerTelegramId
            addedContacts.forEach { contacts.remove(it) }
        }
    }

    // ------------------------------------------------------------ field checks

    private fun stringField(json: JSONObject, name: String, maxLength: Int): String? {
        if (!json.has(name) || json.isNull(name)) return null
        val value = json.get(name) as? String ?: throw corrupt()
        if (value.length > maxLength) throw corrupt()
        return value
    }

    private fun booleanField(json: JSONObject, name: String): Boolean? {
        if (!json.has(name) || json.isNull(name)) return null
        return json.get(name) as? Boolean ?: throw corrupt()
    }

    private fun intField(json: JSONObject, name: String): Int? {
        if (!json.has(name) || json.isNull(name)) return null
        val value = json.get(name) as? Number ?: throw corrupt()
        if (value.toDouble() != value.toInt().toDouble()) throw corrupt()
        return value.toInt()
    }

    private inline fun <reified T : Enum<T>> enumField(json: JSONObject, name: String): T? {
        val raw = stringField(json, name, 40) ?: return null
        return runCatching { enumValueOf<T>(raw) }.getOrElse { throw corrupt(it) }
    }

    /** Lock/wipe hashes are "base64(salt):base64(key)" (see SecretHash). */
    private fun hashField(json: JSONObject, name: String): String? {
        val value = stringField(json, name, 1024) ?: return null
        if (value.isEmpty()) return value
        val parts = value.split(":")
        if (parts.size != 2) throw corrupt()
        val decoded = parts.map { part ->
            try {
                Base64.getDecoder().decode(part)
            } catch (error: IllegalArgumentException) {
                throw corrupt(error)
            }
        }
        if (decoded[0].size < 8 || decoded[1].size < 16) throw corrupt()
        return value
    }
}
