package com.deeper.vigil.security

import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * The lock code is never stored. Only a PBKDF2 hash with a random salt is kept,
 * so reading the preferences file does not reveal the code.
 */
object SecretHash {

    private const val ITERATIONS = 120_000
    private const val KEY_BITS = 256
    private const val SALT_BYTES = 16

    fun hash(secret: String): String {
        val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
        val key = derive(secret, salt)
        return Base64.encodeToString(salt, Base64.NO_WRAP) + ":" + Base64.encodeToString(key, Base64.NO_WRAP)
    }

    fun verify(secret: String, stored: String): Boolean {
        if (secret.isEmpty() || stored.isEmpty()) return false
        val parts = stored.split(":")
        if (parts.size != 2) return false
        return runCatching {
            val salt = Base64.decode(parts[0], Base64.NO_WRAP)
            val expected = Base64.decode(parts[1], Base64.NO_WRAP)
            MessageDigest.isEqual(derive(secret, salt), expected)
        }.getOrDefault(false)
    }

    private fun derive(secret: String, salt: ByteArray): ByteArray {
        val password = secret.toCharArray()
        val spec = PBEKeySpec(password, salt, ITERATIONS, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            password.fill('\u0000')
        }
    }
}
