package com.deeper.vigil.evidence

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class EvidenceStoreIndexTest {
    @Test
    fun malformedIndexFailsClosedAndLeavesEvidenceFilesUntouched() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = context.getSharedPreferences("vigil_evidence_index", 0)
        val previousValue = preferences.getString("records", null)
        val evidenceDirectory = File(context.noBackupFilesDir, "vigil_evidence")
        assertTrue(evidenceDirectory.exists() || evidenceDirectory.mkdirs())
        val preservedFile = File(evidenceDirectory, "index-corruption-${UUID.randomUUID()}.jpg.enc")
        val originalBytes = byteArrayOf(7, 11, 19, 23)
        preservedFile.writeBytes(originalBytes)

        try {
            assertTrue(preferences.edit().putString("records", "{malformed-json").commit())

            assertThrows(IOException::class.java) {
                EvidenceStore(context).list()
            }

            assertTrue("Existing evidence file must not be deleted", preservedFile.isFile)
            assertArrayEquals(originalBytes, preservedFile.readBytes())
        } finally {
            if (previousValue == null) {
                preferences.edit().remove("records").commit()
            } else {
                preferences.edit().putString("records", previousValue).commit()
            }
            preservedFile.delete()
        }
    }
}
