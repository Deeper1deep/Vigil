package com.deeper.vigil.data

import android.content.Context

enum class BackupTarget { OFF, TELEGRAM, DRIVE, BOTH }

/**
 * Settings store.
 *
 * The lock code is kept only as a salted PBKDF2 hash, and the bot token and alert email live in
 * EncryptedSharedPreferences backed by the Android Keystore. Nothing secret goes to plain
 * preferences, and nothing secret is ever written to logcat.
 */
class VigilSettings(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("vigil_settings", Context.MODE_PRIVATE)
    private val secure = SecureStore(context)

    /** False when the keystore store could not be opened; the UI warns instead of pretending. */
    val secureStorageAvailable: Boolean get() = secure.encrypted

    var backupTarget: BackupTarget
        get() = runCatching {
            BackupTarget.valueOf(prefs.getString(KEY_BACKUP, BackupTarget.OFF.name).orEmpty())
        }.getOrDefault(BackupTarget.OFF)
        set(value) = prefs.edit().putString(KEY_BACKUP, value.name).apply()

    var telegramBotToken: String
        get() = secure.get(KEY_BOT_TOKEN)
        set(value) = secure.put(KEY_BOT_TOKEN, value.trim())

    /** Where the alerts are sent. Not a secret, but personal. */
    var alertEmail: String
        get() = prefs.getString(KEY_EMAIL, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_EMAIL, value.trim()).apply()

    /** The Gmail address the app sends from, and its app password. Both stay encrypted. */
    var smtpUser: String
        get() = secure.get(KEY_SMTP_USER)
        set(value) = secure.put(KEY_SMTP_USER, value.trim())

    var smtpPassword: String
        get() = secure.get(KEY_SMTP_PASSWORD)
        set(value) = secure.put(KEY_SMTP_PASSWORD, value.trim())

    val emailConfigured: Boolean
        get() = alertEmail.isNotEmpty() && smtpUser.isNotEmpty() && smtpPassword.isNotEmpty()

    /** Salted hash of the lock code. There is no getter for the code itself, on purpose. */
    var lockCodeHash: String
        get() = secure.get(KEY_LOCK_HASH)
        set(value) = secure.put(KEY_LOCK_HASH, value)

    val hasLockCode: Boolean get() = lockCodeHash.isNotEmpty()

    /** The number shown to whoever finds the phone. Not a secret, but personal. */
    var ownerPhone: String
        get() = prefs.getString(KEY_OWNER_PHONE, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_OWNER_PHONE, value.trim()).apply()

    var rewardText: String
        get() = prefs.getString(KEY_REWARD, "فيه مكافأة لمن يرجّعه").orEmpty()
        set(value) = prefs.edit().putString(KEY_REWARD, value.trim()).apply()

    var lastSimName: String
        get() = prefs.getString(KEY_SIM, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_SIM, value.trim()).apply()

    var deadMode: Boolean
        get() = prefs.getBoolean(KEY_DEAD, false)
        set(value) = prefs.edit().putBoolean(KEY_DEAD, value).apply()

    var lockScreenArmed: Boolean
        get() = prefs.getBoolean(KEY_ARMED, false)
        set(value) = prefs.edit().putBoolean(KEY_ARMED, value).apply()

    private companion object {
        const val KEY_BACKUP = "backup_target"
        const val KEY_BOT_TOKEN = "telegram_bot_token"
        const val KEY_EMAIL = "alert_email"
        const val KEY_SMTP_USER = "smtp_user"
        const val KEY_SMTP_PASSWORD = "smtp_password"
        const val KEY_LOCK_HASH = "lock_code_hash"
        const val KEY_OWNER_PHONE = "owner_phone"
        const val KEY_REWARD = "reward_text"
        const val KEY_SIM = "last_sim_name"
        const val KEY_DEAD = "dead_mode"
        const val KEY_ARMED = "lock_screen_armed"
    }
}
