package com.deeper.vigil.data

import android.content.Context
import android.util.Log
import java.security.SecureRandom

enum class BackupTarget { OFF, TELEGRAM, DRIVE, BOTH }

/**
 * How the protection stays alive.
 *
 * SILENT is an ordinary background service without a foreground notification. Modern Android
 * and OEM battery policies may stop it and may also block a background restart; the heartbeat is
 * best-effort, not a keep-alive guarantee. VISIBLE uses a foreground notification and is the
 * more dependable continuous mode. SCHEDULED avoids a long-running service and relies on
 * WorkManager/periodic wake-ups, so command and delivery latency is expected.
 */
enum class ServiceMode { SILENT, VISIBLE, SCHEDULED }

/**
 * Settings store.
 *
 * The lock code is kept only as a salted PBKDF2 hash. The bot token, SMTP credentials, alert
 * email, owner phone and owner chat id live in EncryptedSharedPreferences backed by the
 * Android Keystore. Nothing secret goes to plain preferences, and no stored value is ever
 * written to logcat.
 *
 * Alert email / owner phone / owner chat id used to be plaintext. They are migrated on first
 * read or write (see [migratedValue]): copied to encrypted storage, then the plaintext copy is
 * deleted. If encrypted storage is unavailable the plaintext value is kept and used, so a
 * keystore failure never bricks alerts or SMS owner matching; the next successful access
 * completes the migration.
 */
class VigilSettings(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("vigil_settings", Context.MODE_PRIVATE)
    private val secure = SecureStore.shared(context)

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

    /** Where the alerts are sent. Not a secret, but personal: encrypted at rest. */
    var alertEmail: String
        get() = migratedValue(KEY_EMAIL)
        set(value) = setMigratedValue(KEY_EMAIL, value.trim())

    /** The Gmail address the app sends from, and its app password. Both stay encrypted. */
    var smtpUser: String
        get() = secure.get(KEY_SMTP_USER)
        set(value) = secure.put(KEY_SMTP_USER, value.trim())

    var smtpPassword: String
        get() = secure.get(KEY_SMTP_PASSWORD)
        set(value) = secure.put(KEY_SMTP_PASSWORD, value.filterNot { it.isWhitespace() })

    val emailConfigured: Boolean
        get() = alertEmail.isNotEmpty() && smtpUser.isNotEmpty() && smtpPassword.isNotEmpty()

    /** Salted hash of the lock code. There is no getter for the code itself, on purpose. */
    var lockCodeHash: String
        get() = secure.get(KEY_LOCK_HASH)
        set(value) = secure.put(KEY_LOCK_HASH, value)

    val hasLockCode: Boolean get() = lockCodeHash.isNotEmpty()

    /** The number shown to whoever finds the phone. Not a secret, but personal: encrypted. */
    var ownerPhone: String
        get() = migratedValue(KEY_OWNER_PHONE)
        set(value) = setMigratedValue(KEY_OWNER_PHONE, value.trim())

    var rewardText: String
        get() = prefs.getString(KEY_REWARD, "فيه مكافأة لمن يرجّعه").orEmpty()
        set(value) = prefs.edit().putString(KEY_REWARD, value.trim()).apply()

    var lastSimName: String
        get() = prefs.getString(KEY_SIM, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_SIM, value.trim()).apply()

    /**
     * Android 13+ keeps SMS permissions switched off for apps installed outside a store until the
     * owner allows restricted settings from the app's own page in system settings. When a request
     * comes back denied with no dialog left to show, this records it so the app can say so instead
     * of offering a button that silently does nothing.
     */
    var smsRestricted: Boolean
        get() = prefs.getBoolean(KEY_SMS_RESTRICTED, false)
        set(value) = prefs.edit().putBoolean(KEY_SMS_RESTRICTED, value).apply()

    var phoneStateRestricted: Boolean
        get() = prefs.getBoolean(KEY_PHONE_RESTRICTED, false)
        set(value) = prefs.edit().putBoolean(KEY_PHONE_RESTRICTED, value).apply()

    /** What the last Telegram check found, so the screen can name the missing part. */
    var botState: String
        get() = prefs.getString(KEY_BOT_STATE, "UNKNOWN").orEmpty()
        set(value) = prefs.edit().putString(KEY_BOT_STATE, value).apply()

    var botUsername: String
        get() = prefs.getString(KEY_BOT_USERNAME, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_BOT_USERNAME, value).apply()

    /**
     * True when the owner asked for no permanent notification. Android still requires a
     * foreground notification, so it is posted on a minimum-importance, silent channel; the
     * heartbeat below is what brings the service back when a phone kills it anyway.
     */
    var hideServiceNotification: Boolean
        get() = prefs.getBoolean(KEY_HIDE_NOTIFICATION, true)
        set(value) = prefs.edit().putBoolean(KEY_HIDE_NOTIFICATION, value).apply()

    /**
     * Fresh installs default to VISIBLE: silent background mode is routinely killed by
     * Android/OEM battery policy, so protection must not start out unreliable. A mode the
     * owner already saved is never overridden by this default.
     */
    var serviceMode: ServiceMode
        get() = runCatching {
            ServiceMode.valueOf(prefs.getString(KEY_SERVICE_MODE, ServiceMode.VISIBLE.name).orEmpty())
        }.getOrDefault(ServiceMode.VISIBLE)
        set(value) { prefs.edit().putString(KEY_SERVICE_MODE, value.name).commit() }

    var serviceStartedAt: Long
        get() = prefs.getLong(KEY_SERVICE_STARTED, 0L)
        set(value) = prefs.edit().putLong(KEY_SERVICE_STARTED, value).apply()

    var serviceRestarts: Int
        get() = prefs.getInt(KEY_SERVICE_RESTARTS, 0)
        set(value) = prefs.edit().putInt(KEY_SERVICE_RESTARTS, value).apply()

    /** True only when the owner chose to hide the launcher icon. Never a build default. */
    var hideLauncher: Boolean
        get() = prefs.getBoolean(KEY_HIDE_LAUNCHER, false)
        set(value) = prefs.edit().putBoolean(KEY_HIDE_LAUNCHER, value).apply()

    var deadMode: Boolean
        get() = prefs.getBoolean(KEY_DEAD, false)
        set(value) { prefs.edit().putBoolean(KEY_DEAD, value).commit() }

    var lockScreenArmed: Boolean
        get() = prefs.getBoolean(KEY_ARMED, false)
        set(value) { prefs.edit().putBoolean(KEY_ARMED, value).commit() }

    /** How many digits the lock code has, so the lock screen knows when to check it. */
    var lockCodeLength: Int
        get() = prefs.getInt(KEY_CODE_LENGTH, 4).coerceIn(4, 8)
        set(value) = prefs.edit().putInt(KEY_CODE_LENGTH, value).apply()

    /** Wrong tries and the lockout deadline survive a restart, so the five-try lock cannot be reset. */
    var lockAttempts: Int
        get() = prefs.getInt(KEY_ATTEMPTS, 0)
        set(value) { prefs.edit().putInt(KEY_ATTEMPTS, value).commit() }

    var lockoutUntil: Long
        get() = prefs.getLong(KEY_LOCKOUT, 0L)
        set(value) { prefs.edit().putLong(KEY_LOCKOUT, value).commit() }

    /** A second credential, separate from the lock code, for the irreversible remote wipe. */
    var wipeCodeHash: String
        get() = secure.get(KEY_WIPE_HASH)
        set(value) = secure.put(KEY_WIPE_HASH, value)

    val hasWipeCode: Boolean get() = wipeCodeHash.isNotEmpty()

    var wipeFailures: Int
        get() = prefs.getInt(KEY_WIPE_FAILURES, 0)
        set(value) { prefs.edit().putInt(KEY_WIPE_FAILURES, value).commit() }

    var wipeLockedUntil: Long
        get() = prefs.getLong(KEY_WIPE_LOCKED, 0L)
        set(value) { prefs.edit().putLong(KEY_WIPE_LOCKED, value).commit() }

    /** Telegram update offset, persisted only after the update has been handled. */
    var telegramOffset: Long
        get() = prefs.getLong(KEY_TG_OFFSET, 0L)
        set(value) = prefs.edit().putLong(KEY_TG_OFFSET, value).apply()

    /** Synchronously acknowledge a handled Telegram update; false means it must be retried. */
    fun commitTelegramOffset(value: Long): Boolean {
        if (value < 0L) return false
        return prefs.edit().putLong(KEY_TG_OFFSET, value).commit()
    }

    /**
     * A random word the owner has to include in every SMS command, so knowing the phone number
     * is not enough to command the phone by text. Generated once, then shown in Settings.
     */
    val smsSecret: String
        get() {
            if (!secure.encrypted) return "غير متاح"
            val existing = secure.get(KEY_SMS_SECRET)
            if (!secure.encrypted) return "غير متاح"
            // Rotate legacy short secrets so upgraded installs receive the stronger format too.
            if (existing.length >= 16) return existing
            val fresh = newSmsSecret()
            return runCatching {
                secure.put(KEY_SMS_SECRET, fresh)
                fresh
            }.getOrDefault("غير متاح")
        }

    /** True when a secret already exists, without generating one as a side effect. */
    val hasSmsSecret: Boolean
        get() = secure.encrypted && secure.get(KEY_SMS_SECRET).length >= 16

    /**
     * Replaces the SMS command secret. The old secret stops working the moment the new one
     * is stored; returns the new secret to show the owner exactly once, or null when
     * encrypted storage is unavailable (nothing is changed then).
     */
    fun rotateSmsSecret(): String? {
        if (!secure.encrypted) return null
        val fresh = newSmsSecret()
        return runCatching {
            secure.put(KEY_SMS_SECRET, fresh)
            check(secure.get(KEY_SMS_SECRET) == fresh) { "secret rotation did not persist" }
            fresh
        }.getOrNull()
    }

    private fun newSmsSecret(): String {
        val random = SecureRandom()
        return com.deeper.vigil.security.SmsSecretPolicy.generate { bound -> random.nextInt(bound) }
    }

    /**
     * Critical-alert SMS fallback when Telegram/email cannot deliver. Default on; it only
     * ever sends while SEND_SMS is granted, so a fresh install without the permission is
     * effectively off until the owner grants it in Settings.
     */
    var smsAlertsEnabled: Boolean
        get() = prefs.getBoolean(KEY_SMS_ALERTS, true)
        set(value) = prefs.edit().putBoolean(KEY_SMS_ALERTS, value).apply()

    /** Opt-in alert when the charger is connected or disconnected. Default off. */
    var chargerAlerts: Boolean
        get() = prefs.getBoolean(KEY_CHARGER_ALERTS, false)
        set(value) = prefs.edit().putBoolean(KEY_CHARGER_ALERTS, value).apply()

    /**
     * While this is in the future, alerts stay on the phone and are not sent out. /stop sets it,
     * /resume clears it. Commands from the bot keep working either way.
     */
    var mutedUntil: Long
        get() = prefs.getLong(KEY_MUTED_UNTIL, 0L)
        set(value) = prefs.edit().putLong(KEY_MUTED_UNTIL, value).apply()

    /** The owner's private chat with the bot. Commands from any other chat are refused. */
    var ownerChatId: String
        get() = migratedValue(KEY_TG_CHAT)
        set(value) = setMigratedValue(KEY_TG_CHAT, value.trim())

    /** Owner-controlled master switch for camera evidence; disabled on fresh installs. */
    var dualCameraEvidenceEnabled: Boolean
        get() = prefs.getBoolean("dual_camera_evidence_enabled", false)
        set(value) { prefs.edit().putBoolean("dual_camera_evidence_enabled", value).apply() }

    var capturePhotos: Boolean
        get() = prefs.getBoolean(KEY_CAPTURE_PHOTOS, true)
        set(value) = prefs.edit().putBoolean(KEY_CAPTURE_PHOTOS, value).apply()

    var captureVideos: Boolean
        get() = prefs.getBoolean(KEY_CAPTURE_VIDEOS, true)
        set(value) = prefs.edit().putBoolean(KEY_CAPTURE_VIDEOS, value).apply()

    var captureAudio: Boolean
        get() = prefs.getBoolean(KEY_CAPTURE_AUDIO, true)
        set(value) = prefs.edit().putBoolean(KEY_CAPTURE_AUDIO, value).apply()

    var pendingCapture: Boolean
        get() = prefs.getBoolean(KEY_PENDING_CAPTURE, false)
        set(value) { prefs.edit().putBoolean(KEY_PENDING_CAPTURE, value).commit() }

    var pendingCaptureSteps: Set<String>
        get() = prefs.getStringSet(KEY_PENDING_STEPS, emptySet()).orEmpty()
        set(value) { prefs.edit().putStringSet(KEY_PENDING_STEPS, value.toSet()).commit() }

    var lastCaptureAt: Long
        get() = prefs.getLong(KEY_LAST_CAPTURE, 0L)
        set(value) { prefs.edit().putLong(KEY_LAST_CAPTURE, value).commit() }

    /**
     * Journal of the capture sequence currently running (plan + completed steps, encoded by
     * CaptureService). Written with commit() before the sequence and after every saved step,
     * so a process kill mid-sequence leaves exactly the remaining steps recoverable instead
     * of losing them or re-capturing finished ones. Empty when no sequence is in flight.
     */
    var captureJournal: String
        get() = prefs.getString(KEY_CAPTURE_JOURNAL, "").orEmpty()
        set(value) { prefs.edit().putString(KEY_CAPTURE_JOURNAL, value).commit() }

    /**
     * Reads a personal value that used to live in plaintext [prefs] under the same key it now
     * uses in encrypted storage.
     *
     * A plaintext copy still present means either a pre-migration install or a fallback write
     * made while encrypted storage was unavailable; either way it is the newest copy, so it is
     * re-migrated (copied encrypted, then deleted) and returned. When the copy cannot be made
     * the plaintext is kept and returned rather than bricking the caller, and the migration is
     * retried on the next access.
     */
    private fun migratedValue(key: String): String = synchronized(LOCK) {
        val plain = runCatching {
            if (prefs.contains(key)) prefs.getString(key, null) else null
        }.getOrNull()
        if (plain != null) {
            if (secure.getOrNull(key) == plain || secure.tryPut(key, plain)) {
                if (!prefs.edit().remove(key).commit()) {
                    Log.w(TAG, "Migrated value kept a plaintext copy that could not be deleted")
                }
            } else {
                warnMigrationDeferred()
            }
            return@synchronized plain
        }
        secure.getOrNull(key).orEmpty()
    }

    /** Writes encrypted and removes any plaintext copy; plaintext fallback, throws only if both fail. */
    private fun setMigratedValue(key: String, value: String) {
        synchronized(LOCK) {
            if (secure.tryPut(key, value)) {
                if (prefs.contains(key) && !prefs.edit().remove(key).commit()) {
                    Log.w(TAG, "Encrypted value kept a plaintext copy that could not be deleted")
                }
            } else {
                warnMigrationDeferred()
                check(prefs.edit().putString(key, value).commit()) {
                    "Unable to persist setting in encrypted or plaintext storage"
                }
            }
        }
    }

    private fun warnMigrationDeferred() {
        val now = System.currentTimeMillis()
        if (now - lastMigrationWarnAt >= MIGRATION_WARN_INTERVAL_MS) {
            lastMigrationWarnAt = now
            Log.w(TAG, "Encrypted storage unavailable; personal settings stay in plaintext for now")
        }
    }

    private companion object {
        const val TAG = "VigilSettings"
        val LOCK = Any()
        const val MIGRATION_WARN_INTERVAL_MS = 60 * 60_000L

        @Volatile
        var lastMigrationWarnAt: Long = 0L

        const val KEY_SMS_SECRET = "sms_secret"
        const val KEY_SMS_ALERTS = "sms_alerts_enabled"
        const val KEY_CODE_LENGTH = "lock_code_length"
        const val KEY_ATTEMPTS = "lock_attempts"
        const val KEY_LOCKOUT = "lockout_until"
        const val KEY_WIPE_HASH = "wipe_code_hash"
        const val KEY_WIPE_FAILURES = "wipe_failures"
        const val KEY_WIPE_LOCKED = "wipe_locked_until"
        const val KEY_TG_OFFSET = "telegram_offset"
        const val KEY_TG_CHAT = "telegram_owner_chat"
        const val KEY_BACKUP = "backup_target"
        const val KEY_BOT_TOKEN = "telegram_bot_token"
        const val KEY_EMAIL = "alert_email"
        const val KEY_SMTP_USER = "smtp_user"
        const val KEY_SMTP_PASSWORD = "smtp_password"
        const val KEY_LOCK_HASH = "lock_code_hash"
        const val KEY_OWNER_PHONE = "owner_phone"
        const val KEY_REWARD = "reward_text"
        const val KEY_SIM = "last_sim_name"
        const val KEY_BOT_STATE = "bot_state"
        const val KEY_BOT_USERNAME = "bot_username"
        const val KEY_SMS_RESTRICTED = "sms_restricted"
        const val KEY_PHONE_RESTRICTED = "phone_state_restricted"
        const val KEY_SERVICE_MODE = "service_mode"
        const val KEY_HIDE_NOTIFICATION = "hide_service_notification"
        const val KEY_SERVICE_STARTED = "service_started_at"
        const val KEY_SERVICE_RESTARTS = "service_restarts"
        const val KEY_HIDE_LAUNCHER = "hide_launcher"
        const val KEY_DEAD = "dead_mode"
        const val KEY_ARMED = "lock_screen_armed"
        const val KEY_MUTED_UNTIL = "muted_until"
        const val KEY_CHARGER_ALERTS = "charger_alerts"
        const val KEY_CAPTURE_PHOTOS = "capture_photos"
        const val KEY_CAPTURE_VIDEOS = "capture_videos"
        const val KEY_CAPTURE_AUDIO = "capture_audio"
        const val KEY_LAST_CAPTURE = "last_capture_at"
        const val KEY_PENDING_CAPTURE = "pending_capture"
        const val KEY_PENDING_STEPS = "pending_capture_steps"
        const val KEY_CAPTURE_JOURNAL = "capture_journal"
    }
}
