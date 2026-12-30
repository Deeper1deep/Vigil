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
    fun onlyCredentialAndRecipientSmtpResponsesArePermanent() {
        // Intentionally changed: 552 used to count as permanent, but Gmail
        // also uses it for temporary size/rate conditions, so evidence was
        // being given up on forever. Only 535/550/551/553 are permanent now.
        org.junit.Assert.assertTrue(isPermanentSmtpResponse("535 Authentication failed"))
        org.junit.Assert.assertTrue(isPermanentSmtpResponse("550 Mailbox unavailable"))
        org.junit.Assert.assertTrue(isPermanentSmtpResponse("551 User not local"))
        org.junit.Assert.assertTrue(isPermanentSmtpResponse("553 Mailbox name not allowed"))
    }

    @Test
    fun transientAndUnknownSmtpResponsesRemainRetryable() {
        for (reply in listOf(
            "421 Service not available",
            "450 Mailbox busy",
            "451 Temporary local problem",
            "452 Too many recipients",
            "503 Bad sequence of commands",
            "552 Message size exceeded",
            "554 Transaction failed",
            "not an SMTP response",
            "",
        )) {
            org.junit.Assert.assertFalse(reply, isPermanentSmtpResponse(reply))
        }
    }

    @Test
    fun onlyRecipientRejectionsDropASingleRecipient() {
        org.junit.Assert.assertTrue(isRecipientPermanentlyRejected("550 Mailbox unavailable"))
        org.junit.Assert.assertTrue(isRecipientPermanentlyRejected("551 User not local"))
        org.junit.Assert.assertTrue(isRecipientPermanentlyRejected("553 Mailbox name not allowed"))
        org.junit.Assert.assertFalse(isRecipientPermanentlyRejected("535 Authentication failed"))
        org.junit.Assert.assertFalse(isRecipientPermanentlyRejected("450 Mailbox busy"))
        org.junit.Assert.assertFalse(isRecipientPermanentlyRejected("250 OK"))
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
