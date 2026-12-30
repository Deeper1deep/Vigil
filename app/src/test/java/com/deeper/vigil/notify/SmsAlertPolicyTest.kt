package com.deeper.vigil.notify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmsAlertPolicyTest {

    private fun should(
        critical: Boolean = true,
        enabled: Boolean = true,
        permission: Boolean = true,
        delivered: Boolean = false,
        sentToday: Int = 0,
        recipients: Int = 2,
    ) = SmsAlertPolicy.shouldSend(critical, enabled, permission, delivered, sentToday, recipients)

    @Test fun criticalUndeliveredAlertFallsBackToSms() {
        assertTrue(should())
    }

    @Test fun ordinaryAlertsNeverText() {
        assertFalse(should(critical = false))
    }

    @Test fun deliveredOrDisabledOrNoPermissionNeverTexts() {
        assertFalse(should(delivered = true))
        assertFalse(should(enabled = false))
        assertFalse(should(permission = false))
        assertFalse(should(recipients = 0))
    }

    @Test fun dailyCapStopsAtFive() {
        assertTrue(should(sentToday = 4))
        assertFalse(should(sentToday = 5))
        assertFalse(should(sentToday = 9))
        assertEquals(1, SmsAlertPolicy.allowedRecipients(sentToday = 4, recipientCount = 3))
        assertEquals(0, SmsAlertPolicy.allowedRecipients(sentToday = 5, recipientCount = 3))
        assertEquals(2, SmsAlertPolicy.allowedRecipients(sentToday = 0, recipientCount = 2))
    }

    @Test fun textIsShortAndTruncated() {
        val short = SmsAlertPolicy.text("الشريحة اتغيرت", "اتركبت شريحة جديدة")
        assertTrue(short.contains("الشريحة اتغيرت"))
        assertTrue(short.length <= SmsAlertPolicy.MAX_TEXT_CHARS)
        val long = SmsAlertPolicy.text("عنوان", "x".repeat(2_000))
        assertEquals(SmsAlertPolicy.MAX_TEXT_CHARS, long.length)
        assertTrue(long.endsWith("…"))
    }

    @Test fun recipientsNormalizeAndDedupe() {
        assertEquals(
            listOf("+201001234567", "01009998877"),
            SmsAlertPolicy.recipients(
                "+20 100-123-4567",
                listOf("01001234567", "0100 999 8877", "مش رقم", ""),
            ),
        )
        assertEquals("", SmsAlertPolicy.normalizePhone("123"))
        assertEquals("", SmsAlertPolicy.normalizePhone("+1234567890123456"))
    }
}
