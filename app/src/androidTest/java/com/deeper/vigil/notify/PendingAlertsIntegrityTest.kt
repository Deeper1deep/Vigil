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
    fun repeatedIdenticalAlertsAreRetainedAsSeparateEvents() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("vigil_pending", 0)
        val previous = prefs.getString("queue", null)
        try {
            check(prefs.edit().putString("queue", "[]").commit())
            val queue = PendingAlerts(context)
            queue.add("wrong unlock", "two failed attempts")
            queue.add("wrong unlock", "two failed attempts")
            assertEquals(2, queue.list().size)
        } finally {
            prefs.edit().apply {
                if (previous == null) remove("queue") else putString("queue", previous)
            }.commit()
        }
    }

    @Test
    fun removingOneIdenticalQueueEntryDoesNotRemoveItsTwin() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("vigil_pending", 0)
        val previous = prefs.getString("queue", null)
        val identical = """[{"at":123456789,"title":"same alert","detail":"same detail"},{"at":123456789,"title":"same alert","detail":"same detail"}]"""
        try {
            check(prefs.edit().putString("queue", identical).commit())
            val queue = PendingAlerts(context)
            queue.remove(queue.list().first())
            assertEquals(1, queue.list().size)
        } finally {
            prefs.edit().apply {
                if (previous == null) remove("queue") else putString("queue", previous)
            }.commit()
        }
    }

    @Test
    fun fullQueueRejectsNewAlertWithoutDiscardingExistingAlerts() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("vigil_pending", 0)
        val previous = prefs.getString("queue", null)
        val fullQueue = org.json.JSONArray().apply {
            repeat(50) { index ->
                put(org.json.JSONObject()
                    .put("at", index + 1L)
                    .put("title", "alert-$index")
                    .put("detail", "detail-$index"))
            }
        }.toString()
        try {
            check(prefs.edit().putString("queue", fullQueue).commit())
            val queue = PendingAlerts(context)
            assertThrows(IllegalStateException::class.java) {
                queue.add("new alert", "must not evict old alerts")
            }
            assertEquals(fullQueue, prefs.getString("queue", null))
            assertEquals(50, queue.list().size)
        } finally {
            prefs.edit().apply {
                if (previous == null) remove("queue") else putString("queue", previous)
            }.commit()
        }
    }

    @Test
    fun invalidAlertTitleIsRejectedWithoutChangingQueue() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("vigil_pending", 0)
        val previous = prefs.getString("queue", null)
        val existing = """[{"at":123456789,"title":"valid alert","detail":"existing"}]"""
        try {
            check(prefs.edit().putString("queue", existing).commit())
            assertThrows(IllegalArgumentException::class.java) {
                PendingAlerts(context).add("   ", "invalid title")
            }
            assertEquals(existing, prefs.getString("queue", null))
        } finally {
            prefs.edit().apply {
                if (previous == null) remove("queue") else putString("queue", previous)
            }.commit()
        }
    }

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
