package com.deeper.vigil.evidence

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

enum class EvidenceMediaType(val mimeType: String, val extension: String) {
    IMAGE_JPEG("image/jpeg", "jpg"),
    IMAGE_PNG("image/png", "png"),
    IMAGE_WEBP("image/webp", "webp"),
    VIDEO_MP4("video/mp4", "mp4"),
    AUDIO_MP4("audio/mp4", "m4a"),
    AUDIO_3GPP("audio/3gpp", "3gp");

    companion object {
        fun fromMimeType(value: String?): EvidenceMediaType? {
            val normalized = value?.substringBefore(';')?.trim()?.lowercase() ?: return null
            return entries.firstOrNull { it.mimeType == normalized }
        }
    }
}

enum class EvidenceDeliveryState { PENDING, FAILED, DELIVERED }

data class EvidenceRecord(
    val id: String,
    val eventId: String,
    val createdAt: Long,
    val mediaType: EvidenceMediaType,
    val fileName: String,
    val sizeBytes: Long,
    val source: String,
    val state: EvidenceDeliveryState,
    val attempts: Int,
    val lastError: String,
    val deliveredTargets: Set<String> = emptySet(),
)

/**
 * Private, app-internal evidence storage and durable delivery queue.
 *
 * Media must be explicitly supplied by an owner-authorized capture flow or Android's
 * system photo picker. This class does not start camera/microphone capture from a receiver,
 * does not expose files to other apps, and never uploads media by itself.
 */
class EvidenceStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val directory = File(appContext.noBackupFilesDir, DIRECTORY_NAME)

    @Synchronized
    @Throws(IOException::class)
    fun importFromUri(uri: Uri, eventId: String, source: String = "owner_selected"): EvidenceRecord {
        require(eventId.isNotBlank()) { "eventId must not be blank" }
        val resolver = appContext.contentResolver
        val mediaType = EvidenceMediaType.fromMimeType(resolver.getType(uri))
            ?: throw IllegalArgumentException("Unsupported evidence MIME type")

        val current = readRecords()
        if (current.size >= MAX_ITEMS) throw IOException("Evidence queue is full")
        if (current.sumOf { it.sizeBytes } >= MAX_TOTAL_BYTES) throw IOException("Evidence storage limit reached")

        if (!directory.exists() && !directory.mkdirs()) {
            throw IOException("Unable to create private evidence directory")
        }

        val id = UUID.randomUUID().toString()
        val fileName = "$id.${mediaType.extension}"
        val destination = File(directory, fileName)
        var copied = 0L

        try {
            val input = resolver.openInputStream(uri) ?: throw IOException("Unable to open selected media")
            input.use { sourceStream ->
                destination.outputStream().buffered().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val count = sourceStream.read(buffer)
                        if (count < 0) break
                        copied += count
                        if (copied > MAX_FILE_BYTES) throw IOException("Evidence file exceeds 50 MB")
                        if (current.sumOf { it.sizeBytes } + copied > MAX_TOTAL_BYTES) {
                            throw IOException("Evidence storage limit reached")
                        }
                        output.write(buffer, 0, count)
                    }
                }
            }
            if (copied == 0L) throw IOException("Selected evidence file is empty")
            val record = EvidenceRecord(
                id = id,
                eventId = eventId,
                createdAt = System.currentTimeMillis(),
                mediaType = mediaType,
                fileName = fileName,
                sizeBytes = copied,
                source = source.take(MAX_SOURCE_LENGTH),
                state = EvidenceDeliveryState.PENDING,
                attempts = 0,
                lastError = "",
            )
            saveRecords(current + record)
            return record
        } catch (error: Exception) {
            destination.delete()
            throw error
        }
    }

    @Synchronized
    fun list(): List<EvidenceRecord> = readRecords().sortedByDescending { it.createdAt }

    @Synchronized
    fun pending(): List<EvidenceRecord> = readRecords()
        .filter { it.state != EvidenceDeliveryState.DELIVERED }
        .sortedBy { it.createdAt }

    @Synchronized
    fun fileFor(record: EvidenceRecord): File? {
        val safeName = File(record.fileName).name
        if (safeName != record.fileName) return null
        val file = File(directory, safeName)
        return file.takeIf { it.isFile && it.length() == record.sizeBytes }
    }

    @Synchronized
    fun markTargetDelivered(id: String, target: String): Boolean = update(id) {
        it.copy(
            state = EvidenceDeliveryState.PENDING,
            lastError = "",
            deliveredTargets = it.deliveredTargets + target,
        )
    }

    @Synchronized
    fun markDelivered(id: String): Boolean = update(id) {
        it.copy(state = EvidenceDeliveryState.DELIVERED, lastError = "")
    }

    @Synchronized
    fun markFailed(id: String, error: String): Boolean = update(id) {
        it.copy(
            state = EvidenceDeliveryState.FAILED,
            attempts = it.attempts + 1,
            lastError = error.take(MAX_ERROR_LENGTH),
        )
    }

    @Synchronized
    fun delete(id: String): Boolean {
        val records = readRecords()
        val record = records.firstOrNull { it.id == id } ?: return false
        File(directory, record.fileName).delete()
        saveRecords(records.filterNot { it.id == id })
        return true
    }

    private fun update(id: String, transform: (EvidenceRecord) -> EvidenceRecord): Boolean {
        val records = readRecords()
        var found = false
        val updated = records.map {
            if (it.id == id) {
                found = true
                transform(it)
            } else it
        }
        if (found) saveRecords(updated)
        return found
    }

    private fun readRecords(): List<EvidenceRecord> {
        val raw = prefs.getString(KEY_RECORDS, "[]").orEmpty()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.getJSONObject(index)
                    val mediaType = EvidenceMediaType.valueOf(item.getString("mediaType"))
                    val state = EvidenceDeliveryState.valueOf(item.getString("state"))
                    val fileName = item.getString("fileName")
                    if (File(fileName).name != fileName) continue
                    add(
                        EvidenceRecord(
                            id = item.getString("id"),
                            eventId = item.getString("eventId"),
                            createdAt = item.getLong("createdAt"),
                            mediaType = mediaType,
                            fileName = fileName,
                            sizeBytes = item.getLong("sizeBytes"),
                            source = item.optString("source"),
                            state = state,
                            attempts = item.optInt("attempts"),
                            lastError = item.optString("lastError"),
                            deliveredTargets = item.optJSONArray("deliveredTargets")?.let { targets ->
                                buildSet {
                                    for (targetIndex in 0 until targets.length()) {
                                        add(targets.optString(targetIndex))
                                    }
                                }
                            } ?: emptySet(),
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun saveRecords(records: List<EvidenceRecord>) {
        val array = JSONArray()
        records.takeLast(MAX_ITEMS).forEach { record ->
            array.put(
                JSONObject()
                    .put("id", record.id)
                    .put("eventId", record.eventId)
                    .put("createdAt", record.createdAt)
                    .put("mediaType", record.mediaType.name)
                    .put("fileName", record.fileName)
                    .put("sizeBytes", record.sizeBytes)
                    .put("source", record.source)
                    .put("state", record.state.name)
                    .put("attempts", record.attempts)
                    .put("lastError", record.lastError)
                    .put("deliveredTargets", JSONArray().apply {
                        record.deliveredTargets.forEach(::put)
                    })
            )
        }
        check(prefs.edit().putString(KEY_RECORDS, array.toString()).commit()) {
            "Unable to persist evidence metadata"
        }
    }

    companion object {
        const val MAX_FILE_BYTES = 50L * 1024 * 1024
        const val MAX_TOTAL_BYTES = 250L * 1024 * 1024
        const val MAX_ITEMS = 100
        private const val PREFS_NAME = "vigil_evidence_index"
        private const val KEY_RECORDS = "records"
        private const val DIRECTORY_NAME = "vigil_evidence"
        private const val MAX_SOURCE_LENGTH = 64
        private const val MAX_ERROR_LENGTH = 240
    }
}
