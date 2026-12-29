package com.deeper.vigil.evidence

import java.io.File
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StaleEvidenceWorkCleanupTest {
    @Test
    fun removesOnlyExpiredUuidImportAndMigrationFiles() {
        val directory = createTempDir(prefix = "vigil-evidence-work-")
        try {
            val now = 200_000_000L
            val age = 24L * 60L * 60L * 1000L
            val importing = directory.createWorkFile(".${UUID.randomUUID()}.importing", now - age)
            val migrating = directory.createWorkFile(".${UUID.randomUUID()}.migrating", now - age)
            val fresh = directory.createWorkFile(".${UUID.randomUUID()}.importing", now - age + 1)
            val unrelated = directory.createWorkFile(".not-a-uuid.importing", now - age)
            val evidence = directory.createWorkFile("${UUID.randomUUID()}.jpg.enc", now - age)

            assertEquals(2, cleanupStaleEvidenceWorkFiles(directory, now, age))
            assertFalse(importing.exists())
            assertFalse(migrating.exists())
            assertTrue(fresh.exists())
            assertTrue(unrelated.exists())
            assertTrue(evidence.exists())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun rejectsNonPositiveAge() {
        val directory = createTempDir(prefix = "vigil-evidence-work-")
        try {
            org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
                cleanupStaleEvidenceWorkFiles(directory, 1000L, 0L)
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    private fun File.createWorkFile(name: String, modifiedAt: Long): File =
        File(this, name).apply {
            writeText("encrypted work in progress")
            check(setLastModified(modifiedAt))
        }
}
