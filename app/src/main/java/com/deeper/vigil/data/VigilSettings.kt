package com.deeper.vigil.data

import android.content.Context

enum class BackupTarget { OFF, TELEGRAM, DRIVE, BOTH }

/**
 * Small settings store. Photo backup goes to Telegram, to Google Drive, or to both,
 * and the owner picks which.
 *
 * TODO(P3): the Telegram token and the Drive refresh token move into EncryptedSharedPreferences
 * before the bot goes live. Plain preferences are fine for a scaffold, not for secrets.
 */
class VigilSettings(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("vigil_settings", Context.MODE_PRIVATE)

    var backupTarget: BackupTarget
        get() = runCatching {
            BackupTarget.valueOf(prefs.getString(KEY_BACKUP, BackupTarget.OFF.name).orEmpty())
        }.getOrDefault(BackupTarget.OFF)
        set(value) = prefs.edit().putString(KEY_BACKUP, value.name).apply()

    var telegramBotToken: String
        get() = prefs.getString(KEY_BOT_TOKEN, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_BOT_TOKEN, value.trim()).apply()

    var alertEmail: String
        get() = prefs.getString(KEY_EMAIL, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_EMAIL, value.trim()).apply()

    /** The code that opens Vigil's own lock screen and turns dead mode off. */
    var lockCode: String
        get() = prefs.getString(KEY_LOCK_CODE, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_LOCK_CODE, value.trim()).apply()

    /** The number shown to whoever finds the phone. */
    var ownerPhone: String
        get() = prefs.getString(KEY_OWNER_PHONE, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_OWNER_PHONE, value.trim()).apply()

    var rewardText: String
        get() = prefs.getString(KEY_REWARD, "فيه مكافأة لمن يرجّعه").orEmpty()
        set(value) = prefs.edit().putString(KEY_REWARD, value.trim()).apply()

    /** When true the phone shows a black screen and refuses to open. */
    var deadMode: Boolean
        get() = prefs.getBoolean(KEY_DEAD, false)
        set(value) = prefs.edit().putBoolean(KEY_DEAD, value).apply()

    /** The SIM operator the phone had when the owner set it up, to spot a swap. */
    var lastSimName: String
        get() = prefs.getString(KEY_SIM, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_SIM, value.trim()).apply()

    /** The lock screen has been armed by the owner or by a remote command. */
    var lockScreenArmed: Boolean
        get() = prefs.getBoolean(KEY_ARMED, false)
        set(value) = prefs.edit().putBoolean(KEY_ARMED, value).apply()

    private companion object {
        const val KEY_BACKUP = "backup_target"
        const val KEY_BOT_TOKEN = "telegram_bot_token"
        const val KEY_EMAIL = "alert_email"
        const val KEY_LOCK_CODE = "lock_code"
        const val KEY_OWNER_PHONE = "owner_phone"
        const val KEY_REWARD = "reward_text"
        const val KEY_DEAD = "dead_mode"
        const val KEY_ARMED = "lock_screen_armed"
        const val KEY_SIM = "last_sim_name"
    }
}
