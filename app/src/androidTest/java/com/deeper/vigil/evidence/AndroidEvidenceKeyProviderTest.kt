package com.deeper.vigil.evidence

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4

@RunWith(AndroidJUnit4::class)
class AndroidEvidenceKeyProviderTest {
    @Test
    fun createsNonExportableKeyAndReusesItForDecryption() {
        val firstKey = AndroidEvidenceKeyProvider.getOrCreateKey()
        val secondKey = AndroidEvidenceKeyProvider.getOrCreateKey()

        assertEquals("AES", firstKey.algorithm)
        assertNull("Android Keystore key material must not be exportable", firstKey.encoded)
        assertNull(secondKey.encoded)

        val crypto = EvidenceCrypto(AndroidEvidenceKeyProvider)
        val original = "evidence encrypted with Android Keystore".toByteArray()
        val encrypted = ByteArrayOutputStream()
        crypto.encrypt(ByteArrayInputStream(original), encrypted, 1024, "record-1|event-1".toByteArray())

        val restored = ByteArrayOutputStream()
        crypto.decrypt(
            ByteArrayInputStream(encrypted.toByteArray()),
            restored,
            1024,
            "record-1|event-1".toByteArray(),
        )
        assertArrayEquals(original, restored.toByteArray())
    }

    @Test
    fun rejectsTamperingWhenUsingAndroidKeystoreKey() {
        val crypto = EvidenceCrypto(AndroidEvidenceKeyProvider)
        val encrypted = ByteArrayOutputStream()
        crypto.encrypt(ByteArrayInputStream("sensitive evidence".toByteArray()), encrypted, 1024)
        val altered = encrypted.toByteArray().also { bytes ->
            bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
        }

        try {
            crypto.decrypt(ByteArrayInputStream(altered), ByteArrayOutputStream(), 1024)
            throw AssertionError("Tampered ciphertext was accepted")
        } catch (_: java.io.IOException) {
            // GCM authentication must reject modified ciphertext.
        }
    }

    @Test
    fun rejectsTamperedTagForLargePlaintext() {
        // Larger than the crypto buffer: decrypt may emit plaintext via
        // cipher.update() before doFinal() verifies the GCM tag, so callers
        // must never publish output before decrypt() returns successfully.
        val crypto = EvidenceCrypto(AndroidEvidenceKeyProvider)
        val original = ByteArray(64 * 1024) { (it % 251).toByte() }
        val encrypted = ByteArrayOutputStream()
        crypto.encrypt(ByteArrayInputStream(original), encrypted, 1024 * 1024)
        val altered = encrypted.toByteArray().also { bytes ->
            bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
        }
        try {
            crypto.decrypt(ByteArrayInputStream(altered), ByteArrayOutputStream(), 1024 * 1024)
            throw AssertionError("Tampered GCM tag was accepted for large plaintext")
        } catch (_: java.io.IOException) {
            // Expected: authentication failure must surface as IOException.
        }
    }
}
