package com.deeper.vigil.evidence

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class EvidenceCryptoTest {
    private val key = SecretKeySpec(ByteArray(32) { (it * 7).toByte() }, "AES")
    private val crypto = EvidenceCrypto { key }

    @Test
    fun encryptsAndDecryptsLargePayload() {
        val original = ByteArray(180_000) { (it % 251).toByte() }
        val encrypted = ByteArrayOutputStream()
        val written = crypto.encrypt(ByteArrayInputStream(original), encrypted, original.size.toLong())
        assertEquals(original.size.toLong(), written)
        assertNotEquals(original.toList(), encrypted.toByteArray().toList())

        val restored = ByteArrayOutputStream()
        val read = crypto.decrypt(ByteArrayInputStream(encrypted.toByteArray()), restored, original.size.toLong())
        assertEquals(original.size.toLong(), read)
        assertArrayEquals(original, restored.toByteArray())
    }

    @Test
    fun rejectsTamperedCiphertext() {
        val encrypted = ByteArrayOutputStream()
        crypto.encrypt(ByteArrayInputStream("private evidence".toByteArray()), encrypted, 100)
        val bytes = encrypted.toByteArray()
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 0x40).toByte()

        assertThrows(IOException::class.java) {
            crypto.decrypt(ByteArrayInputStream(bytes), ByteArrayOutputStream(), 100)
        }
    }

    @Test
    fun rejectsEvidenceRecordIdentityMismatch() {
        val encrypted = ByteArrayOutputStream()
        val data = "evidence tied to one event".toByteArray()
        crypto.encrypt(ByteArrayInputStream(data), encrypted, 100, "record-a|event-a".toByteArray())

        assertThrows(IOException::class.java) {
            crypto.decrypt(
                ByteArrayInputStream(encrypted.toByteArray()),
                ByteArrayOutputStream(),
                100,
                "record-b|event-a".toByteArray(),
            )
        }
    }

    @Test
    fun rejectsPayloadLargerThanConfiguredLimit() {
        assertThrows(IOException::class.java) {
            crypto.encrypt(ByteArrayInputStream(ByteArray(101)), ByteArrayOutputStream(), 100)
        }
    }

    @Test
    fun rejectsUnknownFormatVersion() {
        val encrypted = ByteArrayOutputStream()
        crypto.encrypt(ByteArrayInputStream(byteArrayOf(1)), encrypted, 10)
        val bytes = encrypted.toByteArray()
        bytes[5] = 99

        assertThrows(IOException::class.java) {
            crypto.decrypt(ByteArrayInputStream(bytes), ByteArrayOutputStream(), 10)
        }
    }

    @Test
    fun rejectsTruncatedHeader() {
        assertThrows(IOException::class.java) {
            crypto.decrypt(ByteArrayInputStream(byteArrayOf(0x56, 0x49, 0x47)), ByteArrayOutputStream(), 100)
        }
    }

    @Test
    fun rejectsTruncatedAuthenticationTag() {
        val encrypted = ByteArrayOutputStream()
        crypto.encrypt(ByteArrayInputStream("private evidence".toByteArray()), encrypted, 100)
        val truncated = encrypted.toByteArray().copyOf(encrypted.size() - 1)

        assertThrows(IOException::class.java) {
            crypto.decrypt(ByteArrayInputStream(truncated), ByteArrayOutputStream(), 100)
        }
    }
}
