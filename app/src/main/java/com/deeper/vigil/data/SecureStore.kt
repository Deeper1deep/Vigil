package com.deeper.vigil.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Keystore-backed storage for credentials and authentication material.
 *
 * Fail closed: if encryption is unavailable or becomes unreadable, secrets are neither read
 * from nor written to a plaintext fallback. Legacy fallback preferences are removed.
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
        }.getOrNull()
        usable = securePreferences != null

        // This file was used by an older insecure fallback. Never read or retain it.
        runCatching { appContext.deleteSharedPreferences(FILE_FALLBACK) }
    }

    fun get(key: String): String {
        val preferences = securePreferences ?: return ""
        if (!usable) return ""
        return try {
            preferences.getString(key, "").orEmpty()
        } catch (_: Exception) {
            usable = false
            ""
        }
    }

    fun remove(key: String) {
        val preferences = securePreferences
        check(usable && preferences != null) {
            "Secure storage is unavailable; refusing to mutate secrets in plaintext"
        }
        try {
            check(preferences.edit().remove(key).commit()) {
                "Unable to remove encrypted secret"
            }
        } catch (error: Exception) {
            usable = false
            throw IllegalStateException("Secure storage failed; secret removal was not confirmed", error)
        }
    }

    fun put(key: String, value: String) {
        val preferences = securePreferences
        check(usable && preferences != null) {
            "Secure storage is unavailable; refusing to persist secrets in plaintext"
        }
        try {
            check(preferences.edit().putString(key, value).commit()) {
                "Unable to persist encrypted secret"
            }
        } catch (error: Exception) {
            usable = false
            throw IllegalStateException("Secure storage failed; secret was not saved", error)
        }
    }

    private companion object {
        const val FILE_SECURE = "vigil_secure"
        const val FILE_FALLBACK = "vigil_secure_fallback"
    }
}
