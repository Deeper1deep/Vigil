package com.deeper.vigil.evidence

import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal fun interface EvidenceKeyProvider {
    fun getOrCreateKey(): SecretKey
}

/** Streaming AES-256-GCM file encryption with an authenticated, versioned header. */
internal class EvidenceCrypto(
    private val keyProvider: EvidenceKeyProvider,
) {
    @Throws(IOException::class)
    fun encrypt(input: InputStream, output: OutputStream, maxPlaintextBytes: Long, associatedData: ByteArray = byteArrayOf()): Long {
        val cipher = try {
            Cipher.getInstance(TRANSFORMATION).apply {
                init(Cipher.ENCRYPT_MODE, keyProvider.getOrCreateKey())
            }
        } catch (error: GeneralSecurityException) {
            throw IOException("Unable to initialize evidence encryption", error)
        }
        val iv = cipher.iv ?: throw IOException("Evidence encryption did not provide an IV")
        if (iv.size != GCM_IV_BYTES) throw IOException("Unexpected evidence encryption IV length")

        output.write(MAGIC)
        output.write(FORMAT_VERSION)
        output.write(iv.size)
        output.write(iv)
        cipher.updateAAD(authenticatedHeader(iv, associatedData))

        var total = 0L
        val buffer = ByteArray(BUFFER_SIZE)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (count == 0) continue
            total += count
            if (total > maxPlaintextBytes) throw IOException("Evidence file exceeds size limit")
            val encrypted = cipher.update(buffer, 0, count)
            if (encrypted != null && encrypted.isNotEmpty()) output.write(encrypted)
        }
        try {
            val finalBytes = cipher.doFinal()
            if (finalBytes.isNotEmpty()) output.write(finalBytes)
        } catch (error: GeneralSecurityException) {
            throw IOException("Unable to finalize evidence encryption", error)
        }
        output.flush()
        return total
    }

    @Throws(IOException::class)
    fun decrypt(input: InputStream, output: OutputStream, maxPlaintextBytes: Long, associatedData: ByteArray = byteArrayOf()): Long {
        val data = DataInputStream(input)
        val magic = ByteArray(MAGIC.size)
        try {
            data.readFully(magic)
        } catch (error: Exception) {
            throw IOException("Evidence file header is incomplete", error)
        }
        if (!magic.contentEquals(MAGIC)) throw IOException("Unknown evidence file format")
        val version = try {
            data.readUnsignedByte()
        } catch (error: Exception) {
            throw IOException("Evidence file version is missing", error)
        }
        if (version != FORMAT_VERSION) throw IOException("Unsupported evidence file version")
        val ivLength = try {
            data.readUnsignedByte()
        } catch (error: Exception) {
            throw IOException("Evidence file IV length is missing", error)
        }
        if (ivLength != GCM_IV_BYTES) throw IOException("Invalid evidence file IV length")
        val iv = ByteArray(ivLength)
        try {
            data.readFully(iv)
        } catch (error: Exception) {
            throw IOException("Evidence file IV is incomplete", error)
        }

        val cipher = try {
            Cipher.getInstance(TRANSFORMATION).apply {
                init(Cipher.DECRYPT_MODE, keyProvider.getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
                updateAAD(authenticatedHeader(iv, associatedData))
            }
        } catch (error: GeneralSecurityException) {
            throw IOException("Unable to initialize evidence decryption", error)
        }

        var total = 0L
        val buffer = ByteArray(BUFFER_SIZE)
        while (true) {
            val count = data.read(buffer)
            if (count < 0) break
            if (count == 0) continue
            val plain = try {
                cipher.update(buffer, 0, count)
            } catch (error: GeneralSecurityException) {
                throw IOException("Evidence decryption failed", error)
            }
            if (plain != null && plain.isNotEmpty()) {
                total += plain.size
                if (total > maxPlaintextBytes) throw IOException("Evidence file exceeds size limit")
                output.write(plain)
            }
        }
        try {
            val finalBytes = cipher.doFinal()
            if (finalBytes.isNotEmpty()) {
                total += finalBytes.size
                if (total > maxPlaintextBytes) throw IOException("Evidence file exceeds size limit")
                output.write(finalBytes)
            }
        } catch (error: GeneralSecurityException) {
            throw IOException("Evidence authentication failed; file may be damaged or altered", error)
        }
        output.flush()
        return total
    }

    private fun authenticatedHeader(iv: ByteArray, associatedData: ByteArray): ByteArray =
        MAGIC + byteArrayOf(FORMAT_VERSION.toByte(), iv.size.toByte()) + iv + associatedData

    private companion object {
        val MAGIC = byteArrayOf(0x56, 0x49, 0x47, 0x45, 0x56) // VIGEV
        const val FORMAT_VERSION = 1
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_IV_BYTES = 12
        const val GCM_TAG_BITS = 128
        const val BUFFER_SIZE = 8 * 1024
    }
}
