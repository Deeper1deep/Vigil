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
        val timestamp = System.currentTimeMillis()
        val identical = """[{"at":$timestamp,"title":"same alert","detail":"same detail"},{"at":$timestamp,"title":"same alert","detail":"same detail"}]"""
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
                    .put("at", System.currentTimeMillis() + index)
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
    @Test
    fun telegramDeliveryIsPersistedPerTargetAcrossQueueInstances() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("vigil_pending", 0)
        val previous = prefs.getString("queue", null)
        try {
            check(prefs.edit().putString("queue", "[]").commit())
            val firstQueue = PendingAlerts(context)
            firstQueue.add("alert", "detail")
            val item = firstQueue.list().single()

            firstQueue.markTelegramTargetDelivered(item, "botA:chat1")
            firstQueue.markTelegramTargetPermanentlyFailed(item, "botA:chat2")
            firstQueue.markAttemptFailed(item)

            val reloaded = PendingAlerts(context).list().single()
            assertEquals(setOf("botA:chat1"), reloaded.telegramDeliveredTargets)
            assertEquals(setOf("botA:chat2"), reloaded.telegramPermanentlyFailedTargets)
            assertEquals(false, reloaded.telegramDelivered)
            assertEquals(1, reloaded.attempts)
        } finally {
            prefs.edit().apply {
                if (previous == null) remove("queue") else putString("queue", previous)
            }.commit()
        }
    }

    @Test
    fun changingTelegramTargetDoesNotInheritAnotherTargetsDeliveryState() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("vigil_pending", 0)
        val previous = prefs.getString("queue", null)
        try {
            check(prefs.edit().putString("queue", "[]").commit())
            val queue = PendingAlerts(context)
            queue.add("alert", "detail")
            val item = queue.list().single()
            queue.markTelegramTargetDelivered(item, "oldBot:123")

            val reloaded = PendingAlerts(context).list().single()
            assertEquals(true, "newBot:123" !in reloaded.telegramDeliveredTargets)
            assertEquals(true, "newBot:123" !in reloaded.telegramPermanentlyFailedTargets)
        } finally {
            prefs.edit().apply {
                if (previous == null) remove("queue") else putString("queue", previous)
            }.commit()
        }
    }

    @Test
    fun legacyTelegramDeliveredFlagRemainsReadable() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("vigil_pending", 0)
        val previous = prefs.getString("queue", null)
        val legacy = """[{"at":${System.currentTimeMillis()},"title":"old alert","detail":"old detail","telegramDelivered":true}]"""
        try {
            check(prefs.edit().putString("queue", legacy).commit())
            val item = PendingAlerts(context).list().single()
            assertEquals(true, item.telegramDelivered)
            assertEquals(emptySet<String>(), item.telegramDeliveredTargets)
        } finally {
            prefs.edit().apply {
                if (previous == null) remove("queue") else putString("queue", previous)
            }.commit()
        }
    }

    @Test
    fun expiredAlertsArePrunedBeforeTheyCanBeFlushed() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("vigil_pending", 0)
        val previous = prefs.getString("queue", null)
        val expiredAt = System.currentTimeMillis() - 8L * 24 * 60 * 60 * 1000
        val expired = org.json.JSONArray().put(
            org.json.JSONObject()
                .put("at", expiredAt)
                .put("title", "expired alert")
                .put("detail", "must not be sent")
        ).toString()
        try {
            check(prefs.edit().putString("queue", expired).commit())
            assertEquals(emptyList<PendingAlert>(), PendingAlerts(context).list())
            assertEquals("[]", prefs.getString("queue", null))
        } finally {
            prefs.edit().apply {
                if (previous == null) remove("queue") else putString("queue", previous)
            }.commit()
        }
    }

    @Test
    fun emailPermanentFailureSurvivesRestartAndCanBeClearedAfterCredentialChange() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("vigil_pending", 0)
        val previous = prefs.getString("queue", null)
        try {
            check(prefs.edit().putString("queue", "[]").commit())
            val queue = PendingAlerts(context)
            queue.add("email alert", "detail")
            queue.markEmailPermanentlyFailed(queue.list().single())

            assertEquals(true, PendingAlerts(context).list().single().emailPermanentlyFailed)
            PendingAlerts(context).clearEmailPermanentFailures()
            assertEquals(false, PendingAlerts(context).list().single().emailPermanentlyFailed)
        } finally {
            prefs.edit().apply {
                if (previous == null) remove("queue") else putString("queue", previous)
            }.commit()
        }
    }

    @Test
    fun deliveryStateUpdateAffectsOnlyOneOfTwoIdenticalEvents() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("vigil_pending", 0)
        val previous = prefs.getString("queue", null)
        try {
            check(prefs.edit().putString("queue", "[]").commit())
            val queue = PendingAlerts(context)
            queue.add("same", "same")
            queue.add("same", "same")
            val pair = queue.list()
            assertEquals(2, pair.size)
            check(pair[0].id != pair[1].id)

            queue.markTelegramTargetDelivered(pair[0], "target-hash")
            val reloaded = PendingAlerts(context).list()
            assertEquals(setOf("target-hash"), reloaded.first { it.id == pair[0].id }.telegramDeliveredTargets)
            assertEquals(emptySet<String>(), reloaded.first { it.id == pair[1].id }.telegramDeliveredTargets)
        } finally {
            prefs.edit().apply {
                if (previous == null) remove("queue") else putString("queue", previous)
            }.commit()
        }
    }

}
