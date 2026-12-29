package com.deeper.vigil.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EventLogIntegrityTest {

    @Test
    fun corruptedLogFailsClosedAndCannotBeOverwrittenByNewEvent() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("vigil_log", 0)
        val previous = prefs.getString("entries", null)
        val corrupted = "[{not-valid-json"
        try {
            assertTrue(prefs.edit().putString("entries", corrupted).commit())
            val log = EventLog(context)

            assertThrows(IllegalStateException::class.java) { log.list() }
            assertThrows(IllegalStateException::class.java) {
                log.add(LogEntry(System.currentTimeMillis(), "New event", "detail", "test"))
            }
            assertEquals(corrupted, prefs.getString("entries", null))
        } finally {
            prefs.edit().apply {
                if (previous == null) remove("entries") else putString("entries", previous)
            }.commit()
        }
    }

    @Test
    fun incompleteOrInvalidEntryIsRejectedWithoutRewrite() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("vigil_log", 0)
        val previous = prefs.getString("entries", null)
        val invalid = """[{"at":0,"title":"","detail":"detail","actor":"test"}]"""
        try {
            assertTrue(prefs.edit().putString("entries", invalid).commit())
            assertThrows(IllegalStateException::class.java) { EventLog(context).list() }
            assertEquals(invalid, prefs.getString("entries", null))
        } finally {
            prefs.edit().apply {
                if (previous == null) remove("entries") else putString("entries", previous)
            }.commit()
        }
    }

    @Test
    fun validEventsArePersistedNewestFirst() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("vigil_log", 0)
        val previous = prefs.getString("entries", null)
        try {
            assertTrue(prefs.edit().putString("entries", "[]").commit())
            val log = EventLog(context)
            log.add(LogEntry(100L, "older", "", "test"))
            log.add(LogEntry(200L, "newer", "detail", "test"))

            assertEquals(listOf("newer", "older"), log.list().map { it.title })
        } finally {
            prefs.edit().apply {
                if (previous == null) remove("entries") else putString("entries", previous)
            }.commit()
        }
    }
    @Test
    fun bestEffortLoggingReportsFailureWithoutOverwritingCorruptedEvidence() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("vigil_log", 0)
        val previous = prefs.getString("entries", null)
        val corrupted = "[{broken"
        try {
            assertTrue(prefs.edit().putString("entries", corrupted).commit())
            val log = EventLog(context)

            assertEquals(false, log.tryAdd(LogEntry(System.currentTimeMillis(), "Security event", "detail", "test")))
            assertEquals(corrupted, prefs.getString("entries", null))
            assertThrows(IllegalStateException::class.java) { log.list() }
        } finally {
            prefs.edit().apply {
                if (previous == null) remove("entries") else putString("entries", previous)
            }.commit()
        }
    }

}
