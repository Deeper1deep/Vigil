package com.deeper.vigil.notify

import java.io.File
import java.io.RandomAccessFile
import org.junit.Assert.fail
import org.junit.Test

class EmailSenderConfigurationTest {

    @Test
    fun missingSenderFailsInsteadOfReportingSilentSuccess() {
        assertInvalid {
            EmailSender.send("", "app-password", listOf("owner@example.com"), "subject", "body")
        }
    }

    @Test
    fun missingAppPasswordFailsBeforeOpeningNetworkConnection() {
        assertInvalid {
            EmailSender.send("device@example.com", "", listOf("owner@example.com"), "subject", "body")
        }
    }

    @Test
    fun missingRecipientFailsBeforeOpeningNetworkConnection() {
        assertInvalid {
            EmailSender.send("device@example.com", "app-password", emptyList(), "subject", "body")
        }
    }

    @Test
    fun malformedRecipientFailsBeforeOpeningNetworkConnection() {
        assertInvalid {
            EmailSender.send("device@example.com", "app-password", listOf("not-an-email"), "subject", "body")
        }
    }


    @Test
    fun oversizedAttachmentIsRejectedBeforeOpeningNetworkConnection() {
        val file = File.createTempFile("vigil-email-test", ".bin")
        try {
            RandomAccessFile(file, "rw").use { it.setLength(EmailSender.MAX_ATTACHMENT_BYTES + 1) }
            try {
                EmailSender.sendWithAttachment(
                    "device@example.com",
                    "app-password",
                    listOf("owner@example.com"),
                    "subject",
                    "body",
                    EmailAttachment(file, "application/octet-stream"),
                )
                fail("Expected oversized evidence to be permanently rejected")
            } catch (_: EmailAttachmentTooLargeException) {
                // The delivery worker can now distinguish a permanent size limit from a retryable network failure.
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun smtpFiveHundredResponsesArePermanent() {
        org.junit.Assert.assertTrue(isPermanentSmtpResponse("535 Authentication failed"))
        org.junit.Assert.assertTrue(isPermanentSmtpResponse("552 Message size exceeded"))
    }

    @Test
    fun smtpFourHundredAndMalformedResponsesRemainRetryable() {
        org.junit.Assert.assertFalse(isPermanentSmtpResponse("451 Temporary local problem"))
        org.junit.Assert.assertFalse(isPermanentSmtpResponse("not an SMTP response"))
    }

    @Test
    fun mimeTypeHeaderInjectionIsRejectedBeforeOpeningNetworkConnection() {
        val file = File.createTempFile("vigil-email-test", ".jpg")
        try {
            file.writeBytes(byteArrayOf(1))
            assertInvalid {
                EmailSender.sendWithAttachment(
                    "device@example.com",
                    "app-password",
                    listOf("owner@example.com"),
                    "subject",
                    "body",
                    EmailAttachment(file, "image/jpeg\r\nX-Injected: true"),
                )
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun appPasswordSpacesFromGoogleDisplayAreRemoved() {
        org.junit.Assert.assertEquals(
            "abcdefghijklmnop",
            normalizeGmailAppPassword("abcd efgh ijkl mnop"),
        )
        org.junit.Assert.assertEquals(
            "abcdefghijklmnop",
            normalizeGmailAppPassword("  abcd\tefgh\nijkl mnop  "),
        )
        org.junit.Assert.assertEquals("", normalizeGmailAppPassword("   "))
    }

    @Test
    fun groupedEvidenceTotalOverCapIsRejectedBeforeNetwork() {
        val file = File.createTempFile("vigil-email-test", ".mp4")
        try {
            RandomAccessFile(file, "rw").use {
                it.setLength(EmailSender.MAX_ATTACHMENT_BYTES - 10)
            }
            try {
                EmailSender.sendEvidence(
                    "device@example.com",
                    "app-password",
                    listOf("owner@example.com"),
                    "subject",
                    "plain",
                    "<html></html>",
                    inlineImages = listOf(
                        EmailInlineImage(
                            cid = "vigil-preview-1-1",
                            mimeType = "image/gif",
                            bytes = ByteArray(64),
                            fileName = "preview-1.gif",
                        )
                    ),
                    attachments = listOf(EmailAttachment(file, "video/mp4")),
                )
                fail("Expected attachments plus previews over the cap to be rejected")
            } catch (_: EmailAttachmentTooLargeException) {
                // Chunking in EvidenceDelivery keeps real events under the cap.
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun inlineImageCidInjectionIsRejectedBeforeNetwork() {
        val file = File.createTempFile("vigil-email-test", ".jpg")
        try {
            file.writeBytes(byteArrayOf(1))
            assertInvalid {
                EmailSender.sendEvidence(
                    "device@example.com",
                    "app-password",
                    listOf("owner@example.com"),
                    "subject",
                    "plain",
                    "<html></html>",
                    inlineImages = listOf(
                        EmailInlineImage(
                            cid = "x\r\nX-Injected: true",
                            mimeType = "image/jpeg",
                            bytes = byteArrayOf(1),
                            fileName = "preview-1.jpg",
                        )
                    ),
                    attachments = listOf(EmailAttachment(file, "image/jpeg")),
                )
            }
        } finally {
            file.delete()
        }
    }

    private fun assertInvalid(block: () -> Unit) {
        try {
            block()
            fail("Expected invalid email configuration to throw")
        } catch (_: IllegalArgumentException) {
            // Expected: invalid configuration must never be treated as a successful send.
        }
    }
}
