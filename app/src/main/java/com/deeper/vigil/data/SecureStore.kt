package com.deeper.vigil.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Keystore-backed storage for credentials and authentication material.
 *
 * Fail closed: if encryption is unavailable, secrets are neither read from nor written to a
 * plaintext fallback. Any legacy fallback file is deleted rather than silently trusted.
 */
class SecureStore(context: Context) {

    private val appContext = context.applicationContext
    private val securePreferences: SharedPreferences?

    val encrypted: Boolean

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
        }.getOrNull()
        encrypted = securePreferences != null

        if (!encrypted) {
            // Remove data written by older versions that fell back to plaintext preferences.
            runCatching { appContext.deleteSharedPreferences(FILE_FALLBACK) }
        }
    }

    fun get(key: String): String =
        securePreferences?.getString(key, "").orEmpty()

    fun put(key: String, value: String) {
        checkNotNull(securePreferences) {
            "Secure storage is unavailable; refusing to persist secrets in plaintext"
        }.edit().putString(key, value).commit().also { saved ->
            check(saved) { "Unable to persist encrypted secret" }
        }
    }

    private companion object {
        const val FILE_SECURE = "vigil_secure"
        const val FILE_FALLBACK = "vigil_secure_fallback"
    }
}
