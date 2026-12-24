package com.deeper.vigil.notify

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

    private fun assertInvalid(block: () -> Unit) {
        try {
            block()
            fail("Expected invalid email configuration to throw")
        } catch (_: IllegalArgumentException) {
            // Expected: invalid configuration must never be treated as a successful send.
        }
    }
}
