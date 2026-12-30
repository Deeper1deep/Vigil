package com.deeper.vigil.notify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertGatePolicyTest {

    @Test fun criticalTitlesAreClassified() {
        // Break-in (count embedded), SIM, admin disable, wipe, dead mode, live location.
        assertTrue(AlertGatePolicy.isCritical("3 محاولات فتح غلط"))
        assertTrue(AlertGatePolicy.isCritical("محاولات فتح كتير"))
        assertTrue(AlertGatePolicy.isCritical("محاولة فاشلة لفتح قفل Android"))
        assertTrue(AlertGatePolicy.isCritical("الشريحة اتغيرت"))
        assertTrue(AlertGatePolicy.isCritical("الحماية اتوقفت"))
        assertTrue(AlertGatePolicy.isCritical("محاولة مسح بكود غلط"))
        assertTrue(AlertGatePolicy.isCritical("مسح عن بعد"))
        assertTrue(AlertGatePolicy.isCritical("وضع ميت"))
        assertTrue(AlertGatePolicy.isCritical("موقع مباشر"))
        assertFalse(AlertGatePolicy.isCritical("البطارية على وشك تخلص"))
        assertFalse(AlertGatePolicy.isCritical("طلب موقع"))
        assertFalse(AlertGatePolicy.isCritical("تنبيه تجريبي من Vigil"))
    }

    @Test fun criticalBypassesDuplicateAndBudget() {
        assertEquals(
            AlertGatePolicy.Decision.SEND,
            AlertGatePolicy.decide(
                critical = true, muted = false,
                duplicateRecent = true, windowFull = true,
            ),
        )
    }

    @Test fun nonCriticalStillSuppressed() {
        assertEquals(
            AlertGatePolicy.Decision.SUPPRESS_DUPLICATE,
            AlertGatePolicy.decide(
                critical = false, muted = false,
                duplicateRecent = true, windowFull = false,
            ),
        )
        assertEquals(
            AlertGatePolicy.Decision.SUPPRESS_BUDGET,
            AlertGatePolicy.decide(
                critical = false, muted = false,
                duplicateRecent = false, windowFull = true,
            ),
        )
        assertEquals(
            AlertGatePolicy.Decision.SEND,
            AlertGatePolicy.decide(
                critical = false, muted = false,
                duplicateRecent = false, windowFull = false,
            ),
        )
    }

    @Test fun explicitMuteAppliesToEverything() {
        assertEquals(
            AlertGatePolicy.Decision.SUPPRESS_MUTED,
            AlertGatePolicy.decide(
                critical = true, muted = true,
                duplicateRecent = false, windowFull = false,
            ),
        )
    }
}
