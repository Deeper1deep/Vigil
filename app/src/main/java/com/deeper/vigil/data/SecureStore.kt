package com.deeper.vigil.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Keystore-backed storage for credentials and personal data.
 *
 * Fail closed for secrets: if encryption is unavailable or becomes unreadable, secrets are
 * neither read from nor written to a plaintext fallback (see [put]/[remove], which throw).
 * Legacy fallback preferences are removed.
 *
 * Personal-but-not-secret values (alert email, owner phone, trusted contacts, location
 * history) use the [tryPut]/[getOrNull] variants instead: their owners decide whether a
 * plaintext fallback is better than losing the value, and log when they take it. Location
 * history never falls back to plaintext.
 *
 * Prefer [shared] over constructing directly: opening EncryptedSharedPreferences touches the
 * keystore, and background receivers / the Telegram poll loop construct settings often. Only
 * a working instance is cached, so a transient keystore failure is retried by the next caller
 * instead of bricking the process.
 */
class SecureStore(context: Context) {

    private val appContext = context.applicationContext
    private val securePreferences: SharedPreferences?

    @Volatile
    private var usable = false

    val encrypted: Boolean
        get() = usable

    init {
        securePreferences = runCatching {
            val masterKey = MasterKey.Builder(appContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                appContext,
                FILE_SECURE,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }.onFailure {
            Log.w(TAG, "Encrypted storage could not be opened; secure values are unavailable")
        }.getOrNull()
        usable = securePreferences != null

        // This file was used by an older insecure fallback. Never read or retain it.
        runCatching { appContext.deleteSharedPreferences(FILE_FALLBACK) }
    }

    fun get(key: String): String = getOrNull(key).orEmpty()

    /**
     * The stored value, or null when the key is absent *or* encrypted storage is unavailable.
     * Unlike [get], this distinguishes "stored empty string" from "nothing stored", which the
     * plaintext-to-encrypted migration needs. A read failure marks this instance unusable so
     * [shared] hands the next caller a fresh attempt.
     */
    fun getOrNull(key: String): String? {
        val preferences = securePreferences ?: return null
        if (!usable) return null
        return synchronized(LOCK) {
            try {
                if (preferences.contains(key)) preferences.getString(key, null) else null
            } catch (_: Exception) {
                usable = false
                Log.w(TAG, "Encrypted storage read failed; secure values are unavailable")
                null
            }
        }
    }

    fun contains(key: String): Boolean = getOrNull(key) != null

    /** Stores [value] encrypted; false (never a plaintext write) when that is not possible. */
    fun tryPut(key: String, value: String): Boolean {
        val preferences = securePreferences ?: return false
        if (!usable) return false
        return synchronized(LOCK) {
            try {
                preferences.edit().putString(key, value).commit().also { saved ->
                    if (!saved) Log.w(TAG, "Encrypted storage write was not confirmed")
                }
            } catch (_: Exception) {
                usable = false
                Log.w(TAG, "Encrypted storage write failed; value was not saved encrypted")
                false
            }
        }
    }

    /** Removes [key]; false when encrypted storage is unavailable or the removal failed. */
    fun tryRemove(key: String): Boolean {
        val preferences = securePreferences ?: return false
        if (!usable) return false
        return synchronized(LOCK) {
            try {
                preferences.edit().remove(key).commit()
            } catch (_: Exception) {
                usable = false
                Log.w(TAG, "Encrypted storage removal failed")
                false
            }
        }
    }

    fun remove(key: String) {
        check(tryRemove(key)) {
            "Secure storage is unavailable; refusing to mutate secrets in plaintext"
        }
    }

    fun put(key: String, value: String) {
        check(tryPut(key, value)) {
            "Secure storage is unavailable; refusing to persist secrets in plaintext"
        }
    }

    companion object {
        private const val TAG = "VigilSecureStore"
        private const val FILE_SECURE = "vigil_secure"
        private const val FILE_FALLBACK = "vigil_secure_fallback"
        private val LOCK = Any()

        @Volatile
        private var cached: SecureStore? = null

        /**
         * Process-wide instance while it stays usable. A failed instance is never cached, and
         * an instance that later becomes unusable is replaced on the next call, so background
         * receivers keep working across a transient keystore failure.
         */
        fun shared(context: Context): SecureStore {
            cached?.takeIf { it.encrypted }?.let { return it }
            return synchronized(LOCK) {
                cached?.takeIf { it.encrypted } ?: SecureStore(context).also { fresh ->
                    if (fresh.encrypted) cached = fresh
                }
            }
        }
    }
}
