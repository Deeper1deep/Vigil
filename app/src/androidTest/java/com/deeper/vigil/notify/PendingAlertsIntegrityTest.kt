package com.deeper.vigil.notify

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4

@RunWith(AndroidJUnit4::class)
class PendingAlertsIntegrityTest {

    @Test
    fun malformedQueueIsNotTreatedAsEmptyOrOverwritten() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("vigil_pending", 0)
        val previous = prefs.getString("queue", null)
        val malformed = "{not-valid-json"
        try {
            check(prefs.edit().putString("queue", malformed).commit())

            assertThrows(IllegalStateException::class.java) {
                PendingAlerts(context).list()
            }
            assertThrows(IllegalStateException::class.java) {
                PendingAlerts(context).add("new alert", "new detail")
            }
            assertEquals(malformed, prefs.getString("queue", null))
        } finally {
            prefs.edit().apply {
                if (previous == null) remove("queue") else putString("queue", previous)
            }.commit()
        }
    }
}
