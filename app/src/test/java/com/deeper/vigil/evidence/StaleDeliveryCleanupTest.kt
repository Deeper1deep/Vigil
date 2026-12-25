package com.deeper.vigil.evidence

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class StaleDeliveryCleanupTest {
    @Test
    fun deletesOnlyExpiredDeliveryCopiesInsideCacheDirectory() {
        val cache = createTempDir(prefix = "vigil-cache-test-")
        try {
            val now = 10_000_000L
            val age = 60L * 60L * 1000L
            val expired = cache.createFile("vigil-delivery-expired.jpg", now - age)
            val fresh = cache.createFile("vigil-delivery-fresh.jpg", now - age + 1)
            val unrelated = cache.createFile("thumbnail-expired.jpg", now - age)
            val futureDated = cache.createFile("vigil-delivery-future.jpg", now + 1)

            val deleted = cleanupStaleDeliveryFiles(cache, now, age)

            assertEquals(1, deleted)
            assertFalse(expired.exists())
            assertTrue(fresh.exists())
            assertTrue(unrelated.exists())
            assertTrue(futureDated.exists())
        } finally {
            cache.deleteRecursively()
        }
    }

    @Test
    fun rejectsNonPositiveExpiryAge() {
        val cache = createTempDir(prefix = "vigil-cache-test-")
        try {
            assertThrows(IllegalArgumentException::class.java) {
                cleanupStaleDeliveryFiles(cache, 10_000L, 0L)
            }
        } finally {
            cache.deleteRecursively()
        }
    }

    private fun File.createFile(name: String, modifiedAt: Long): File =
        File(this, name).apply {
            writeText("temporary plaintext")
            check(setLastModified(modifiedAt))
        }
}
