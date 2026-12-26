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
    fun oversizedIndexIsRejectedWithoutBeingRewritten() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = context.getSharedPreferences("vigil_evidence_index", 0)
        val previousValue = preferences.getString("records", null)
        val oversized = org.json.JSONArray().apply {
            repeat(EvidenceStore.MAX_ITEMS + 1) { put(org.json.JSONObject()) }
        }.toString()
        try {
            assertTrue(preferences.edit().putString("records", oversized).commit())
            assertThrows(IOException::class.java) {
                EvidenceStore(context).list()
            }
            assertTrue("Oversized metadata must remain untouched",
                preferences.getString("records", null) == oversized)
        } finally {
            if (previousValue == null) {
                preferences.edit().remove("records").commit()
            } else {
                preferences.edit().putString("records", previousValue).commit()
            }
        }
    }

    @Test
    fun legacyIndexWithoutLocationRemainsReadable() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = context.getSharedPreferences("vigil_evidence_index", 0)
        val previousValue = preferences.getString("records", null)
        val id = UUID.randomUUID().toString()
        val legacyRecord = org.json.JSONArray().put(
            org.json.JSONObject()
                .put("id", id)
                .put("eventId", "legacy-event")
                .put("createdAt", 1_700_000_000_000L)
                .put("mediaType", EvidenceMediaType.IMAGE_JPEG.name)
                .put("fileName", "$id.jpg.enc")
                .put("sizeBytes", 12L)
                .put("source", "legacy")
                .put("state", EvidenceDeliveryState.PENDING.name)
                .put("attempts", 0)
                .put("lastError", "")
        ).toString()
        try {
            assertTrue(preferences.edit().putString("records", legacyRecord).commit())
            val record = EvidenceStore(context).list().single()
            assertTrue(record.location.isEmpty())
            assertTrue(record.eventId == "legacy-event")
        } finally {
            if (previousValue == null) {
                preferences.edit().remove("records").commit()
            } else {
                preferences.edit().putString("records", previousValue).commit()
            }
        }
    }

    @Test
    fun plaintextLegacyLocationIsNeverLoadedIntoEvidenceMetadata() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = context.getSharedPreferences("vigil_evidence_index", 0)
        val previousValue = preferences.getString("records", null)
        val id = UUID.randomUUID().toString()
        val sensitiveLocation = "https://maps.google.com/?q=31.2001,29.9187"
        val legacyRecord = org.json.JSONArray().put(
            org.json.JSONObject()
                .put("id", id)
                .put("eventId", "legacy-location")
                .put("createdAt", 1_700_000_000_000L)
                .put("mediaType", EvidenceMediaType.IMAGE_JPEG.name)
                .put("fileName", "$id.jpg.enc")
                .put("sizeBytes", 12L)
                .put("source", "legacy")
                .put("state", EvidenceDeliveryState.PENDING.name)
                .put("attempts", 0)
                .put("lastError", "")
                .put("location", sensitiveLocation)
        ).toString()
        try {
            assertTrue(preferences.edit().putString("records", legacyRecord).commit())
            val record = EvidenceStore(context).list().single()
            assertTrue("Plaintext legacy location must not be exposed", record.location.isEmpty())
        } finally {
            if (previousValue == null) {
                preferences.edit().remove("records").commit()
            } else {
                preferences.edit().putString("records", previousValue).commit()
            }
        }
    }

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
