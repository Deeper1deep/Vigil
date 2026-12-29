package com.deeper.vigil.notify

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmailTemplateTest {

    @Test
    fun htmlUsesAppIdentityAndEscapesDetail() {
        val html = EmailTemplate.html("طلب الموقع", "<script>alert(1)</script>", 0L, "Galaxy A35")
        assertTrue(html.contains("#0B1018"))
        assertTrue(html.contains("#4D8DFF"))
        assertTrue(html.contains("cid:${EmailTemplate.LOGO_CID}"))
        assertFalse(html.contains("<script>"))
        assertTrue(html.contains("&lt;script&gt;"))
    }

    @Test
    fun mapsUrlBecomesButton() {
        val html = EmailTemplate.html(
            "طلب الموقع",
            "الموقع: https://maps.google.com/?q=31.2,29.9",
            0L,
            "Galaxy A35",
        )
        assertTrue(html.contains("افتح الموقع في الخرائط"))
        assertTrue(html.contains("href=\"https://maps.google.com/?q=31.2,29.9\""))
    }

    @Test
    fun subjectAndPlainTextAreProfessional() {
        assertTrue(EmailTemplate.subject("طلب الموقع").startsWith("تنبيه Vigil:"))
        val plain = EmailTemplate.plainText("طلب الموقع", "التفاصيل", 0L, "Galaxy A35")
        assertTrue(plain.contains("الجهاز: Galaxy A35"))
        assertTrue(EmailTemplate.LOGO_PNG_BASE64.isNotBlank())
    }
}
