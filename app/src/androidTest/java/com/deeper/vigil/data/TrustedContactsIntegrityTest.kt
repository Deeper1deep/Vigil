package com.deeper.vigil.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

@RunWith(AndroidJUnit4::class)
class TrustedContactsIntegrityTest {

    @Test
    fun corruptedContactsFailClosedAndCannotBeOverwritten() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("vigil_trusted", 0)
        val previous = prefs.getString("trusted_contacts", null)
        val corrupted = "[{not-valid-json"
        try {
            assertTrue(prefs.edit().putString("trusted_contacts", corrupted).commit())
            val contacts = TrustedContacts(context)

            assertThrows(IllegalStateException::class.java) { contacts.list() }
            assertThrows(IllegalStateException::class.java) { contacts.add("123456789", "new contact") }
            assertThrows(IllegalStateException::class.java) { contacts.remove("123456789") }

            assertEquals(corrupted, prefs.getString("trusted_contacts", null))
        } finally {
            prefs.edit().apply {
                if (previous == null) remove("trusted_contacts") else putString("trusted_contacts", previous)
            }.commit()
        }
    }

    @Test
    fun unknownContactChannelIsRejectedInsteadOfBecomingTelegramAccess() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("vigil_trusted", 0)
        val previous = prefs.getString("trusted_contacts", null)
        val invalid = """[{"value":"someone@example.com","label":"someone","channel":"MAIL"}]"""
        try {
            assertTrue(prefs.edit().putString("trusted_contacts", invalid).commit())
            assertThrows(IllegalStateException::class.java) {
                TrustedContacts(context).list()
            }
            assertEquals(invalid, prefs.getString("trusted_contacts", null))
        } finally {
            prefs.edit().apply {
                if (previous == null) remove("trusted_contacts") else putString("trusted_contacts", previous)
            }.commit()
        }
    }

    @Test
    fun telegramRecipientsRequireNumericChatIdsAndEmailIsNormalized() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("vigil_trusted", 0)
        val previous = prefs.getString("trusted_contacts", null)
        val previousOwner = prefs.getString("owner_telegram_id", null)
        try {
            assertTrue(prefs.edit().putString("trusted_contacts", "[]").putString("owner_telegram_id", "987654321").commit())
            val contacts = TrustedContacts(context)

            assertNull(contacts.add("@trusted_user", "Trusted"))
            assertEquals("123456789", contacts.add("123456789", "Trusted")?.value)
            assertEquals("friend@example.com", contacts.add("Friend@Example.com", "Friend")?.value)
            assertNull(contacts.add("not-an-email@", "Invalid"))

            assertEquals(listOf("123456789"), contacts.telegramIds())
            assertEquals(listOf("friend@example.com"), contacts.emails())
            contacts.remove("123456789")
            assertTrue(contacts.telegramIds().isEmpty())
        } finally {
            prefs.edit().apply {
                if (previous == null) remove("trusted_contacts") else putString("trusted_contacts", previous)
                if (previousOwner == null) remove("owner_telegram_id") else putString("owner_telegram_id", previousOwner)
            }.commit()
        }
    }
    @Test
    fun concurrentUpdatesFromSeparateInstancesDoNotLoseContacts() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("vigil_trusted", 0)
        val previous = prefs.getString("trusted_contacts", null)
        try {
            assertTrue(prefs.edit().putString("trusted_contacts", "[]").commit())
            val first = TrustedContacts(context)
            val second = TrustedContacts(context)
            val start = CountDownLatch(1)
            val done = CountDownLatch(2)
            val errors = Collections.synchronizedList(mutableListOf<Throwable>())

            thread {
                try {
                    start.await()
                    first.add("123456789", "First")
                } catch (error: Throwable) {
                    errors.add(error)
                } finally {
                    done.countDown()
                }
            }
            thread {
                try {
                    start.await()
                    second.add("987654321", "Second")
                } catch (error: Throwable) {
                    errors.add(error)
                } finally {
                    done.countDown()
                }
            }

            start.countDown()
            assertTrue("Concurrent contact updates timed out", done.await(30, TimeUnit.SECONDS))
            assertTrue("Concurrent contact update failed: $errors", errors.isEmpty())
            assertEquals(setOf("123456789", "987654321"), TrustedContacts(context).telegramIds().toSet())
        } finally {
            prefs.edit().apply {
                if (previous == null) remove("trusted_contacts") else putString("trusted_contacts", previous)
            }.commit()
        }
    }

    @Test
    fun ownerTelegramIdAcceptsOnlyNumericPrivateChatIds() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("vigil_trusted", 0)
        val previous = prefs.getString("owner_telegram_id", null)
        try {
            val contacts = TrustedContacts(context)
            contacts.ownerTelegramId = "123456789"
            assertEquals("123456789", contacts.ownerTelegramId)

            contacts.ownerTelegramId = "@owner"
            assertEquals("", contacts.ownerTelegramId)
            contacts.ownerTelegramId = "123456789012345678901"
            assertEquals("", contacts.ownerTelegramId)
        } finally {
            prefs.edit().apply {
                if (previous == null) remove("owner_telegram_id") else putString("owner_telegram_id", previous)
            }.commit()
        }
    }

}
