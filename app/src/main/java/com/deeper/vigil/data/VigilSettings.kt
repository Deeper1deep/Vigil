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

    private companion object {
        const val KEY_BACKUP = "backup_target"
        const val KEY_BOT_TOKEN = "telegram_bot_token"
        const val KEY_EMAIL = "alert_email"
    }
}
