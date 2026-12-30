package com.deeper.vigil.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTransferTest {

    private val passphrase = "correct horse battery"
    private val plaintext =
        """{"settings":{"telegramBotToken":"123456:SECRET-TOKEN","rewardText":"فيه مكافأة"}}"""

    @Test
    fun roundtripRestoresPlaintext() {
        val envelope = SettingsTransfer.encrypt(plaintext, passphrase)
        assertEquals(plaintext, SettingsTransfer.decrypt(envelope, passphrase))
    }

    @Test
    fun envelopeIsVersionedAndContainsNoPlaintext() {
        val envelope = SettingsTransfer.encrypt(plaintext, passphrase)
        assertTrue(envelope.contains("\"magic\":\"VIGIL_SETTINGS\""))
        assertTrue(envelope.contains("\"version\":1"))
        assertTrue(envelope.contains("\"iterations\":120000"))
        assertFalse(envelope.contains("SECRET-TOKEN"))
        assertFalse(envelope.contains("مكافأة"))
    }

    @Test
    fun eachExportUsesFreshSaltAndIv() {
        val first = SettingsTransfer.encrypt(plaintext, passphrase)
        val second = SettingsTransfer.encrypt(plaintext, passphrase)
        assertNotEquals(first, second)
        assertEquals(plaintext, SettingsTransfer.decrypt(first, passphrase))
        assertEquals(plaintext, SettingsTransfer.decrypt(second, passphrase))
    }

    @Test
    fun wrongPassphraseThrows() {
        val envelope = SettingsTransfer.encrypt(plaintext, passphrase)
        assertThrows(SettingsTransferException::class.java) {
            SettingsTransfer.decrypt(envelope, "wrong passphrase entirely")
        }
    }

    @Test
    fun tamperedCiphertextThrows() {
        val envelope = SettingsTransfer.encrypt(plaintext, passphrase)
        val tampered = flipFirstBase64Char(envelope, "ciphertext")
        assertThrows(SettingsTransferException::class.java) {
            SettingsTransfer.decrypt(tampered, passphrase)
        }
    }

    @Test
    fun tamperedSaltThrows() {
        val envelope = SettingsTransfer.encrypt(plaintext, passphrase)
        val tampered = flipFirstBase64Char(envelope, "salt")
        assertThrows(SettingsTransferException::class.java) {
            SettingsTransfer.decrypt(tampered, passphrase)
        }
    }

    @Test
    fun tamperedVersionThrows() {
        val envelope = SettingsTransfer.encrypt(plaintext, passphrase)
        assertThrows(SettingsTransferException::class.java) {
            SettingsTransfer.decrypt(envelope.replace("\"version\":1", "\"version\":2"), passphrase)
        }
    }

    @Test
    fun garbageEnvelopeThrows() {
        assertThrows(SettingsTransferException::class.java) {
            SettingsTransfer.decrypt("not json at all", passphrase)
        }
        assertThrows(SettingsTransferException::class.java) {
            SettingsTransfer.decrypt("""{"magic":"OTHER","version":1}""", passphrase)
        }
        assertThrows(SettingsTransferException::class.java) {
            SettingsTransfer.decrypt("", passphrase)
        }
    }

    @Test
    fun shortPassphraseRejectedOnExport() {
        assertThrows(SettingsTransferException::class.java) {
            SettingsTransfer.encrypt(plaintext, "short")
        }
    }

    /** Changes one base64 character of [field] to a different valid character. */
    private fun flipFirstBase64Char(envelope: String, field: String): String {
        val marker = "\"$field\":\""
        val start = envelope.indexOf(marker) + marker.length
        val original = envelope[start]
        val flipped = if (original == 'A') 'B' else 'A'
        return envelope.substring(0, start) + flipped + envelope.substring(start + 1)
    }
}
