package com.deeper.vigil.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Preferences backed by the Android Keystore, for the things that must not sit in plain text:
 * the bot token, the alert email, and the lock code hash.
 *
 * If the keystore cannot be used the store falls back to plain preferences and says so, so the
 * app can warn instead of pretending the secrets are protected.
 */
class SecureStore(context: Context) {

    private val appContext = context.applicationContext

    val prefs: SharedPreferences
    val encrypted: Boolean

    init {
        val secure = runCatching {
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

        encrypted = secure != null
        prefs = secure ?: appContext.getSharedPreferences(FILE_FALLBACK, Context.MODE_PRIVATE)
    }

    fun get(key: String): String = prefs.getString(key, "").orEmpty()

    fun put(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    private companion object {
        const val FILE_SECURE = "vigil_secure"
        const val FILE_FALLBACK = "vigil_secure_fallback"
    }
}
