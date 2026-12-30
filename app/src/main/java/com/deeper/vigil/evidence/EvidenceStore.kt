package com.deeper.vigil.evidence

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import com.deeper.vigil.location.LocationHelper
import com.deeper.vigil.data.EventLog
import com.deeper.vigil.data.LogEntry
import com.deeper.vigil.data.SecureStore

/**
 * Removes only expired decrypted delivery copies directly inside the app cache directory.
 * Canonical-parent validation prevents a matching symlink from targeting another directory.
 */
internal fun cleanupStaleDeliveryFiles(
    cacheDirectory: File,
    nowMillis: Long,
    maxAgeMillis: Long,
): Int {
    require(maxAgeMillis > 0) { "maxAgeMillis must be positive" }
    val canonicalCache = cacheDirectory.canonicalFile
    return cacheDirectory.listFiles()
        .orEmpty()
        .count { file ->
            val modifiedAt = file.lastModified()
            val isExpired = modifiedAt > 0L &&
                modifiedAt <= nowMillis &&
                nowMillis - modifiedAt >= maxAgeMillis
            if (
                file.isFile &&
                (file.name.startsWith("vigil-delivery-") || file.name.startsWith(".vigil-decrypt-")) &&
                file.canonicalFile.parentFile == canonicalCache &&
                isExpired
            ) {
                file.delete()
            } else {
                false
            }
        }
}


/**
 * Removes abandoned encrypted-import/migration work files after a process crash.
 * Only UUID-named work files directly inside the private evidence directory are eligible.
 */
internal fun cleanupStaleEvidenceWorkFiles(
    evidenceDirectory: File,
    nowMillis: Long,
    maxAgeMillis: Long,
): Int {
    require(maxAgeMillis > 0) { "maxAgeMillis must be positive" }
    val canonicalDirectory = evidenceDirectory.canonicalFile
    return evidenceDirectory.listFiles().orEmpty().count { file ->
        val name = file.name
        val isWorkFile = name.startsWith(".") &&
            (name.endsWith(".importing") || name.endsWith(".migrating")) &&
            runCatching { UUID.fromString(name.substring(1).substringBeforeLast('.')).toString() == name.substring(1).substringBeforeLast('.') }
                .getOrDefault(false)
        val modifiedAt = file.lastModified()
        val isExpired = modifiedAt > 0L && modifiedAt <= nowMillis && nowMillis - modifiedAt >= maxAgeMillis
        if (
            isWorkFile && file.isFile && file.canonicalFile.parentFile == canonicalDirectory && isExpired
        ) file.delete() else false
    }
}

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

enum class EvidenceDeliveryState { PENDING, FAILED, FAILED_PERMANENT, DELIVERED }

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
    val permanentlyFailedTargets: Set<String> = emptySet(),
    val location: String = "",
    /**
     * H7 quarantine: the stored file failed decrypt/parse, so it will never
     * become deliverable by retrying. Quarantined records are excluded from
     * delivery and from every retry/recovery path, stay visible via
     * [EvidenceStore.quarantinedCount], and leave only when the owner
     * deletes them. Other records are unaffected.
     */
    val quarantined: Boolean = false,
)

/** The stored evidence file itself is damaged/altered; retrying cannot fix it. */
class EvidenceCorruptException(message: String, cause: Throwable? = null) :
    IOException(message, cause)

private val CORRUPT_EVIDENCE_MESSAGES = setOf(
    "Unknown evidence file format",
    "Unsupported evidence file version",
    "Invalid evidence file IV length",
    "Evidence file header is incomplete",
    "Evidence file IV is incomplete",
    "Evidence file version is missing",
    "Evidence file IV length is missing",
    "Evidence file exceeds size limit",
    "Evidence authentication failed; file may be damaged or altered",
)

/**
 * True only for failures that prove the stored bytes are bad (bad header,
 * GCM authentication, size mismatch). Transient problems — disk full while
 * staging, rename failures, keystore temporarily unavailable — stay
 * retryable and must never quarantine good evidence.
 */
internal fun isCorruptEvidenceError(error: Throwable): Boolean {
    var current: Throwable? = error
    while (current != null) {
        if (current is EvidenceCorruptException) return true
        if (current is javax.crypto.AEADBadTagException) return true
        if (current.message in CORRUPT_EVIDENCE_MESSAGES) return true
        current = current.cause
    }
    return false
}

internal fun hasUnresolvedDeliveryTarget(record: EvidenceRecord, targets: Set<String>): Boolean =
    !record.quarantined &&
        record.state != EvidenceDeliveryState.DELIVERED && targets.any { target ->
        target !in record.deliveredTargets && target !in record.permanentlyFailedTargets
    }

/**
 * Picks the oldest DELIVERED records to evict so one more import of
 * [incomingBytes] fits under both caps. Undelivered records are never
 * evicted: when even evicting every delivered record cannot make room this
 * returns null and the caller keeps the existing "queue full" failure.
 * Returns an empty list when the import already fits.
 */
internal fun selectDeliveredEvictions(
    records: List<EvidenceRecord>,
    incomingBytes: Long,
    maxItems: Int = EvidenceStore.MAX_ITEMS,
    maxTotalBytes: Long = EvidenceStore.MAX_TOTAL_BYTES,
): List<EvidenceRecord>? {
    require(incomingBytes >= 0L) { "incomingBytes cannot be negative" }
    require(maxItems > 0) { "maxItems must be positive" }
    require(maxTotalBytes > 0L) { "maxTotalBytes must be positive" }
    var remainingItems = records.size
    var remainingBytes = records.sumOf { it.sizeBytes }
    fun fits(): Boolean =
        remainingItems + 1 <= maxItems && remainingBytes + incomingBytes <= maxTotalBytes
    if (fits()) return emptyList()
    val evictions = mutableListOf<EvidenceRecord>()
    val deliveredOldestFirst = records
        .filter { it.state == EvidenceDeliveryState.DELIVERED && !it.quarantined }
        .sortedBy { it.createdAt }
    for (candidate in deliveredOldestFirst) {
        evictions.add(candidate)
        remainingItems--
        remainingBytes -= candidate.sizeBytes
        if (fits()) return evictions
    }
    return null
}

/** Manual recovery: forget every permanent failure so the record retries. */
internal fun clearPermanentFailures(record: EvidenceRecord): EvidenceRecord =
    if (record.quarantined || record.permanentlyFailedTargets.isEmpty()) {
        record
    } else {
        record.copy(
            permanentlyFailedTargets = emptySet(),
            state = if (record.state == EvidenceDeliveryState.FAILED_PERMANENT) {
                EvidenceDeliveryState.PENDING
            } else {
                record.state
            },
        )
    }

/**
 * Reconciles one record against the currently configured delivery targets.
 *
 * A permanently-failed target that is no longer configured is stale — the
 * owner changed the SMTP account/recipient or the Telegram bot/chat since
 * the failure — so it is cleared and the record becomes retryable against
 * the current targets. A delivered target for the same destination under an
 * old key (same Telegram chat, same email recipient, different credentials)
 * is renamed to the current key instead of re-sending a duplicate. When
 * every current target has the file, the record is DELIVERED even if it was
 * previously stuck at FAILED_PERMANENT over a stale target.
 */
internal fun reconcileRecordTargets(
    record: EvidenceRecord,
    currentTargets: Set<String>,
): EvidenceRecord {
    if (record.quarantined || currentTargets.isEmpty()) return record
    val keptPermanent = record.permanentlyFailedTargets.intersect(currentTargets)
    var delivered = record.deliveredTargets
    for (target in currentTargets) {
        if (target in delivered) continue
        val equivalent = delivered.firstOrNull { stale ->
            stale !in currentTargets && isSameDeliveryDestination(stale, target)
        }
        if (equivalent != null) delivered = delivered - equivalent + target
    }
    val state = when {
        record.state == EvidenceDeliveryState.DELIVERED -> record.state
        currentTargets.all { it in delivered } -> EvidenceDeliveryState.DELIVERED
        record.state == EvidenceDeliveryState.FAILED_PERMANENT &&
            currentTargets.any { it !in delivered && it !in keptPermanent } ->
            EvidenceDeliveryState.PENDING
        else -> record.state
    }
    return if (
        keptPermanent == record.permanentlyFailedTargets &&
        delivered == record.deliveredTargets &&
        state == record.state
    ) {
        record
    } else {
        record.copy(
            state = state,
            deliveredTargets = delivered,
            permanentlyFailedTargets = keptPermanent,
        )
    }
}

private fun isSameDeliveryDestination(stale: String, current: String): Boolean {
    if (stale.startsWith("telegram:") && current.startsWith("telegram:")) {
        val staleChat = telegramChatId(stale)
        return staleChat != null && staleChat == telegramChatId(current)
    }
    if (stale.startsWith("email:") && current.startsWith("email:")) {
        val recipient = emailTargetRecipients(current).singleOrNull() ?: return false
        return recipient in emailTargetRecipients(stale)
    }
    return false
}

/** "telegram:<chatId>:<token fingerprint>"; older keys may omit the fingerprint. */
private fun telegramChatId(target: String): String? =
    target.removePrefix("telegram:").substringBeforeLast(':').takeIf { it.isNotBlank() }

/**
 * Recipients named by an email target key. Current keys are
 * "email:<smtp user>:<recipient>:<password fingerprint>"; legacy keys are
 * "email:<recipient>[,<recipient>...]".
 */
private fun emailTargetRecipients(target: String): List<String> {
    val remainder = target.removePrefix("email:")
    return if (':' in remainder) {
        listOfNotNull(remainder.split(':').getOrNull(1)?.trim()?.lowercase()?.takeIf { it.isNotEmpty() })
    } else {
        remainder.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
    }
}

/**
 * Private, app-internal evidence storage and durable delivery queue.
 *
 * Media comes from the owner-enabled capture flow or Android's system photo picker.
 * This class does not expose files to other apps and never uploads media by itself.
 */
class EvidenceStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val secureStore = SecureStore(appContext)
    private val directory = File(appContext.noBackupFilesDir, DIRECTORY_NAME)
    private val crypto = EvidenceCrypto(AndroidEvidenceKeyProvider)

    @Throws(IOException::class)
    fun importFromUri(uri: Uri, eventId: String, source: String = "owner_selected"): EvidenceRecord {
        val resolver = appContext.contentResolver
        val mediaType = EvidenceMediaType.fromMimeType(resolver.getType(uri))
            ?: throw IllegalArgumentException("Unsupported evidence MIME type")
        return importStream(mediaType, eventId, source) {
            resolver.openInputStream(uri) ?: throw IOException("Unable to open selected media")
        }
    }

    /** Imports a capture file the app itself just recorded; caller deletes the plaintext after. */
    @Throws(IOException::class)
    fun importFromFile(
        file: File,
        mediaType: EvidenceMediaType,
        eventId: String,
        source: String,
    ): EvidenceRecord = importStream(mediaType, eventId, source) { FileInputStream(file) }

    private fun importStream(
        mediaType: EvidenceMediaType,
        eventId: String,
        source: String,
        open: () -> InputStream,
    ): EvidenceRecord {
        synchronized(INDEX_LOCK) {
        require(eventId.isNotBlank()) { "eventId must not be blank" }
        cleanupStaleEvidenceWorkFiles(directory, System.currentTimeMillis(), STALE_EVIDENCE_WORK_FILE_AGE_MS)

        val current = readRecords()
        // Fail fast when even an empty import cannot fit after evicting every
        // delivered record; the exact eviction set is chosen once the real
        // size is known, so undelivered evidence is never dropped for room.
        if (selectDeliveredEvictions(current, incomingBytes = 0L) == null) {
            throw capacityFailure(current)
        }

        if (!directory.exists() && !directory.mkdirs()) {
            throw IOException("Unable to create private evidence directory")
        }

        val id = UUID.randomUUID().toString()
        val fileName = "$id.${mediaType.extension}.enc"
        val destination = File(directory, fileName)
        val temporary = File(directory, ".$id.importing")
        var copied = 0L

        try {
            val input = open()
            input.use { sourceStream ->
                temporary.outputStream().buffered().use { output ->
                    copied = crypto.encrypt(sourceStream, output, MAX_FILE_BYTES, evidenceAad(id, eventId, mediaType))
                }
            }
            if (copied == 0L) throw IOException("Selected evidence file is empty")
            // Make room by evicting the oldest already-delivered records.
            // Null means the store is full of undelivered evidence, which is
            // never evicted: keep the original failure instead.
            val evictions = selectDeliveredEvictions(current, copied)
                ?: throw capacityFailure(current)
            if (!temporary.renameTo(destination)) throw IOException("Unable to finalize encrypted evidence file")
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
                location = "",
            )
            val evictedIds = evictions.map { it.id }.toSet()
            saveRecords(current.filterNot { it.id in evictedIds } + record)
            // The index no longer references the evicted records; remove their
            // encrypted files and stored locations best-effort, like delete().
            evictions.forEach { evicted ->
                runCatching { secureStore.remove(locationKey(evicted.id)) }
                val storedName = File(evicted.fileName).name
                if (storedName == evicted.fileName) {
                    File(directory, storedName).delete()
                    if (storedName.endsWith(".enc")) {
                        File(directory, storedName.removeSuffix(".enc")).delete()
                    }
                }
            }
            logCapacityChange(current, evictions, record)
            val location = runCatching {
                LocationHelper.lastKnown(appContext)?.let(LocationHelper::describe).orEmpty()
            }.getOrDefault("").take(MAX_LOCATION_LENGTH)
            if (location.isNotBlank()) {
                runCatching { secureStore.put(locationKey(id), location) }
            }
            return record.copy(location = location)
        } catch (error: Exception) {
            if (temporary.exists() && !temporary.delete()) {
                error.addSuppressed(IOException("Unable to remove incomplete encrypted import file"))
            }
            // Once renamed, preserve the encrypted destination on metadata-commit failure.
            // SharedPreferences.commit() can report a disk error after its in-memory state changed;
            // deleting the file here could leave a durable index pointing at missing evidence.
            throw error
        }
            }
    }

    fun list(): List<EvidenceRecord> = synchronized(INDEX_LOCK) {
        cleanupStaleEvidenceWorkFiles(directory, System.currentTimeMillis(), STALE_EVIDENCE_WORK_FILE_AGE_MS)
        readRecords()
            .map { it.copy(location = secureStore.get(locationKey(it.id)).take(MAX_LOCATION_LENGTH)) }
            .sortedByDescending { it.createdAt }
    }

    fun pending(targets: Set<String>): List<EvidenceRecord> = synchronized(INDEX_LOCK) {
        cleanupStaleEvidenceWorkFiles(directory, System.currentTimeMillis(), STALE_EVIDENCE_WORK_FILE_AGE_MS)
        readRecords()
            .filter { record -> hasUnresolvedDeliveryTarget(record, targets) }
            .map { it.copy(location = secureStore.get(locationKey(it.id)).take(MAX_LOCATION_LENGTH)) }
            .sortedBy { it.createdAt }
    }

    /**
     * Returns a short-lived decrypted copy for a single delivery attempt.
     * The caller must always invoke deleteDeliveryFile in a finally block.
     */
    @Throws(IOException::class)
    fun fileFor(record: EvidenceRecord): File? {
        synchronized(INDEX_LOCK) {
        cleanupStaleEvidenceWorkFiles(directory, System.currentTimeMillis(), STALE_EVIDENCE_WORK_FILE_AGE_MS)
        val currentRecord = readRecords().firstOrNull { it.id == record.id } ?: return null
        val safeName = File(currentRecord.fileName).name
        if (safeName != currentRecord.fileName) return null
        val stored = File(directory, safeName)
        if (!stored.isFile) return null

        val encryptedRecord = if (safeName.endsWith(".enc")) currentRecord else migrateLegacyFile(currentRecord, stored)
        val legacyName = "${encryptedRecord.id}.${encryptedRecord.mediaType.extension}"
        val legacyFile = File(directory, legacyName)
        val encryptedFile = File(directory, encryptedRecord.fileName)
        if (legacyFile != encryptedFile && legacyFile.exists() && !legacyFile.delete()) {
            throw IOException("Unable to remove legacy plaintext evidence copy")
        }
        if (!encryptedFile.isFile || encryptedFile.length() > MAX_FILE_BYTES + ENCRYPTION_OVERHEAD_BYTES) {
            throw EvidenceCorruptException(
                "Encrypted evidence file is missing or exceeds its size limit"
            )
        }

        // Decrypt into a staging file first: GCM may emit plaintext before
        // doFinal() verifies the tag, so unauthenticated bytes must never
        // appear under a delivery file name.
        val staging = File.createTempFile(".vigil-decrypt-", ".tmp", appContext.cacheDir)
        val deliveryFile = File(appContext.cacheDir, "vigil-delivery-${UUID.randomUUID()}.${encryptedRecord.mediaType.extension}")
        try {
            val decryptedSize = FileInputStream(encryptedFile).buffered().use { input ->
                staging.outputStream().buffered().use { output ->
                    crypto.decrypt(input, output, MAX_FILE_BYTES, evidenceAad(encryptedRecord.id, encryptedRecord.eventId, encryptedRecord.mediaType))
                }
            }
            if (decryptedSize != encryptedRecord.sizeBytes) {
                throw EvidenceCorruptException(
                    "Evidence size does not match its authenticated metadata"
                )
            }
            if (!staging.renameTo(deliveryFile)) {
                throw IOException("Unable to publish authenticated evidence file")
            }
            return deliveryFile
        } catch (error: Exception) {
            if (staging.exists() && !staging.delete()) {
                error.addSuppressed(IOException("Unable to remove incomplete evidence staging file"))
            }
            if (deliveryFile.exists() && !deliveryFile.delete()) {
                error.addSuppressed(IOException("Unable to remove unpublished delivery file"))
            }
            if (isCorruptEvidenceError(error)) {
                throw if (error is EvidenceCorruptException) error
                else EvidenceCorruptException(
                    error.message ?: "Evidence file is damaged or altered", error
                )
            }
            if (error is IOException) throw error
            throw IOException("Unable to decrypt evidence file", error)
        }
            }
    }

    /** Remove decrypted delivery copies left behind by a process that died during upload. */
    fun cleanupStaleDeliveryFiles(nowMillis: Long = System.currentTimeMillis()): Int =
        synchronized(INDEX_LOCK) {
            cleanupStaleDeliveryFiles(appContext.cacheDir, nowMillis, STALE_DELIVERY_FILE_AGE_MS)
        }

    fun deleteDeliveryFile(file: File) = synchronized(INDEX_LOCK) {
        runCatching {
            if (file.canonicalFile.parentFile == appContext.cacheDir.canonicalFile &&
                file.name.startsWith("vigil-delivery-")
            ) {
                file.delete()
            }
        }
    }

    /** Encrypts files created by the previous plaintext format without deleting the original first. */
    @Throws(IOException::class)
    private fun migrateLegacyFile(record: EvidenceRecord, legacyFile: File): EvidenceRecord {
        if (legacyFile.length() != record.sizeBytes || legacyFile.length() > MAX_FILE_BYTES) {
            throw EvidenceCorruptException("Legacy evidence file is missing or changed")
        }
        val encryptedName = "${record.id}.${record.mediaType.extension}.enc"
        val encryptedFile = File(directory, encryptedName)
        val temporary = File(directory, ".${record.id}.migrating")
        try {
            FileInputStream(legacyFile).buffered().use { input ->
                temporary.outputStream().buffered().use { output ->
                    val encryptedSize = crypto.encrypt(input, output, MAX_FILE_BYTES, evidenceAad(record.id, record.eventId, record.mediaType))
                    if (encryptedSize != record.sizeBytes) throw EvidenceCorruptException("Legacy evidence size changed during migration")
                }
            }
            if (encryptedFile.exists() && !encryptedFile.delete()) {
                throw IOException("Unable to replace stale encrypted evidence")
            }
            if (!temporary.renameTo(encryptedFile)) throw IOException("Unable to finalize encrypted evidence migration")
            val records = readRecords()
            val updated = records.map { if (it.id == record.id) it.copy(fileName = encryptedName) else it }
            try {
                saveRecords(updated)
            } catch (error: Exception) {
                encryptedFile.delete()
                throw error
            }
            if (legacyFile.exists() && !legacyFile.delete()) {
                // Metadata already points to the authenticated encrypted copy. A later fileFor()
                // call will retry removal; never silently leave plaintext behind.
                throw IOException("Encrypted evidence was migrated, but the legacy plaintext copy could not be removed")
            }
            return record.copy(fileName = encryptedName)
        } finally {
            temporary.delete()
        }
    }

    /** New SMTP credentials may fix a 535: let email targets retry instead of failing forever. */
    fun clearPermanentEmailFailures(): Boolean = synchronized(INDEX_LOCK) {
        val records = readRecords()
        val updated = records.map { record ->
            if (record.quarantined) return@map record
            val kept = record.permanentlyFailedTargets.filterNot { it.startsWith("email:") }.toSet()
            if (kept == record.permanentlyFailedTargets) record
            else record.copy(
                permanentlyFailedTargets = kept,
                state = if (record.state == EvidenceDeliveryState.FAILED_PERMANENT) {
                    EvidenceDeliveryState.PENDING
                } else {
                    record.state
                },
            )
        }
        if (updated != records) saveRecords(updated)
        true
    }

    /**
     * Owner-requested recovery (LogScreen retry button): clears every
     * permanent failure and returns those records to PENDING so the next
     * delivery run retries all configured destinations. Returns how many
     * records were cleared.
     */
    fun clearPermanentlyFailed(): Int = synchronized(INDEX_LOCK) {
        val records = readRecords()
        val updated = records.map(::clearPermanentFailures)
        val cleared = records.zip(updated).count { (before, after) -> before != after }
        if (cleared > 0) saveRecords(updated)
        cleared
    }

    /**
     * Credential-change recovery: clears permanent failures recorded against
     * targets that are no longer configured (SMTP user/recipient/password or
     * Telegram bot/chat changed) and renames equivalent delivered targets to
     * the current key so nothing is re-sent. Callers must pass the full set
     * of configured targets, even when a run will only attempt one channel,
     * or the skipped channel's failures would look stale. Returns how many
     * records changed.
     */
    fun clearStalePermanentlyFailedTargets(currentTargets: Set<String>): Int =
        synchronized(INDEX_LOCK) {
            if (currentTargets.isEmpty()) return@synchronized 0
            val records = readRecords()
            val updated = records.map { reconcileRecordTargets(it, currentTargets) }
            val changed = records.zip(updated).count { (before, after) -> before != after }
            if (changed > 0) saveRecords(updated)
            changed
        }

    fun markTargetDelivered(id: String, target: String): Boolean = synchronized(INDEX_LOCK) { update(id) {
        it.copy(
            state = EvidenceDeliveryState.PENDING,
            lastError = if (it.permanentlyFailedTargets.isEmpty()) "" else it.lastError,
            deliveredTargets = it.deliveredTargets + target,
        )
    } }

    fun markTargetPermanentlyFailed(id: String, target: String, error: String): Boolean = synchronized(INDEX_LOCK) { update(id) {
        it.copy(
            state = EvidenceDeliveryState.PENDING,
            lastError = error.take(MAX_ERROR_LENGTH),
            permanentlyFailedTargets = it.permanentlyFailedTargets + target,
        )
    } }

    fun markPermanentlyFailed(id: String, error: String): Boolean = synchronized(INDEX_LOCK) { update(id) {
        it.copy(
            state = EvidenceDeliveryState.FAILED_PERMANENT,
            attempts = it.attempts + 1,
            lastError = error.take(MAX_ERROR_LENGTH),
        )
    } }

    fun markDelivered(id: String): Boolean = synchronized(INDEX_LOCK) { update(id) {
        it.copy(state = EvidenceDeliveryState.DELIVERED, lastError = "")
    } }

    fun markFailed(id: String, error: String): Boolean = synchronized(INDEX_LOCK) { update(id) {
        it.copy(
            state = EvidenceDeliveryState.FAILED,
            attempts = it.attempts + 1,
            lastError = if (it.permanentlyFailedTargets.isEmpty()) error.take(MAX_ERROR_LENGTH) else it.lastError,
        )
    } }

    /**
     * H7: move a record whose file failed decrypt/parse into quarantine.
     * It is never retried, never blocks other records, and its delivery
     * bookkeeping (delivered/permanently-failed targets) is left untouched.
     */
    fun markQuarantined(id: String, error: String): Boolean =
        synchronized(INDEX_LOCK) {
            update(id, allowQuarantined = true) {
                it.copy(quarantined = true, lastError = error.take(MAX_ERROR_LENGTH))
            }
        }

    fun quarantinedCount(): Int = synchronized(INDEX_LOCK) {
        readRecords().count { it.quarantined }
    }

    /** Owner-requested removal of every quarantined record and its file. */
    fun deleteQuarantined(): Int {
        synchronized(INDEX_LOCK) {
            val records = readRecords()
            val quarantined = records.filter { it.quarantined }
            if (quarantined.isEmpty()) return 0
            // Persist the removal first, exactly like delete(): if the commit
            // fails, files and index stay consistent and nothing is lost.
            saveRecords(records.filterNot { it.quarantined })
            quarantined.forEach { record ->
                runCatching { secureStore.remove(locationKey(record.id)) }
                val storedName = File(record.fileName).name
                if (storedName == record.fileName) {
                    File(directory, storedName).delete()
                    if (storedName.endsWith(".enc")) {
                        File(directory, storedName.removeSuffix(".enc")).delete()
                    }
                }
            }
            return quarantined.size
        }
    }

    fun delete(id: String): Boolean {
        synchronized(INDEX_LOCK) {
        val records = readRecords()
        val record = records.firstOrNull { it.id == id } ?: return false
        val storedName = File(record.fileName).name
        // Persist the removal first. If metadata commit fails, the encrypted evidence file
        // remains intact and the record can still be recovered.
        saveRecords(records.filterNot { it.id == id })
        runCatching { secureStore.remove(locationKey(id)) }
        if (storedName == record.fileName) {
            File(directory, storedName).delete()
            if (storedName.endsWith(".enc")) File(directory, storedName.removeSuffix(".enc")).delete()
        }
        return true
            }
    }

    private fun capacityFailure(records: List<EvidenceRecord>): IOException =
        if (records.count { it.state != EvidenceDeliveryState.DELIVERED } >= MAX_ITEMS) {
            IOException("Evidence queue is full")
        } else {
            IOException("Evidence storage limit reached")
        }

    /**
     * Warns once when usage crosses 80% of either cap, and whenever delivered
     * records were evicted to make room, so the owner can see why old
     * on-device copies disappeared. Best-effort: logging never blocks import.
     */
    private fun logCapacityChange(
        before: List<EvidenceRecord>,
        evictions: List<EvidenceRecord>,
        added: EvidenceRecord,
    ) {
        val afterItems = before.size - evictions.size + 1
        val afterBytes = before.sumOf { it.sizeBytes } -
            evictions.sumOf { it.sizeBytes } + added.sizeBytes
        val crossedWarning = (before.size < MAX_ITEMS * 4 / 5 && afterItems >= MAX_ITEMS * 4 / 5) ||
            (before.sumOf { it.sizeBytes } < MAX_TOTAL_BYTES * 4 / 5 &&
                afterBytes >= MAX_TOTAL_BYTES * 4 / 5)
        if (evictions.isEmpty() && !crossedWarning) return
        val usage = "الاستخدام الحالي: $afterItems من $MAX_ITEMS ملف، " +
            "${afterBytes / (1024L * 1024L)} من ${MAX_TOTAL_BYTES / (1024L * 1024L)} ميجابايت."
        EventLog(appContext).tryAdd(
            LogEntry(
                at = System.currentTimeMillis(),
                title = if (evictions.isNotEmpty()) {
                    "تم حذف أدلة قديمة مُسلّمة لتوفير مساحة"
                } else {
                    "مساحة تخزين الأدلة قربت تمتلئ"
                },
                detail = if (evictions.isNotEmpty()) {
                    "اتحذف ${evictions.size} دليل قديم كان اتسلّم بالفعل علشان يفضي مكان لدليل جديد. " +
                        "الأدلة اللي لسه ما اتسلّمتش ما اتمسحتش. $usage"
                } else {
                    "تخزين الأدلة على الجهاز وصل لأكتر من 80% من الحد الأقصى. " +
                        "لما يمتلئ، أقدم الأدلة المُسلّمة هتتحذف تلقائيًا. $usage"
                },
                actor = "تخزين الأدلة",
            )
        )
    }

    private fun evidenceAad(id: String, eventId: String, mediaType: EvidenceMediaType): ByteArray =
        "$id|$eventId|${mediaType.name}".toByteArray(Charsets.UTF_8)

    private fun update(
        id: String,
        allowQuarantined: Boolean = false,
        transform: (EvidenceRecord) -> EvidenceRecord,
    ): Boolean {
        val records = readRecords()
        var found = false
        val updated = records.map {
            if (it.id == id && (allowQuarantined || !it.quarantined)) {
                found = true
                transform(it)
            } else it
        }
        if (found) saveRecords(updated)
        return found
    }

    private fun readRecords(): List<EvidenceRecord> {
        val raw = prefs.getString(KEY_RECORDS, "[]").orEmpty()
        return try {
            val array = JSONArray(raw)
            if (array.length() > MAX_ITEMS) {
                throw IOException("Evidence index exceeds its record limit")
            }
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.getJSONObject(index)
                    val mediaType = EvidenceMediaType.valueOf(item.getString("mediaType"))
                    val state = EvidenceDeliveryState.valueOf(item.getString("state"))
                    val id = item.getString("id")
                    if (runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false).not()) {
                        throw IOException("Evidence index contains an invalid record ID")
                    }
                    val fileName = item.getString("fileName")
                    val legacyName = "$id.${mediaType.extension}"
                    if (fileName != legacyName && fileName != "$legacyName.enc") {
                        throw IOException("Evidence index contains an unsafe file name")
                    }
                    val sizeBytes = item.getLong("sizeBytes")
                    if (sizeBytes !in 1..MAX_FILE_BYTES) {
                        throw IOException("Evidence index contains an invalid evidence size")
                    }
                    add(
                        EvidenceRecord(
                            id = id,
                            eventId = item.getString("eventId").also {
                                if (it.isBlank()) throw IOException("Evidence index contains a blank event ID")
                            },
                            createdAt = item.getLong("createdAt"),
                            mediaType = mediaType,
                            fileName = fileName,
                            sizeBytes = sizeBytes,
                            source = item.optString("source"),
                            state = state,
                            attempts = item.optInt("attempts"),
                            lastError = item.optString("lastError"),
                            deliveredTargets = item.optJSONArray("deliveredTargets")?.let { targets ->
                                buildSet {
                                    for (targetIndex in 0 until targets.length()) {
                                        val target = targets.optString(targetIndex)
                                        if (target.isBlank()) throw IOException("Evidence index contains an invalid delivery target")
                                        add(target)
                                    }
                                }
                            } ?: emptySet(),
                            permanentlyFailedTargets = item.optJSONArray("permanentlyFailedTargets")?.let { targets ->
                                buildSet {
                                    for (targetIndex in 0 until targets.length()) {
                                        val target = targets.optString(targetIndex)
                                        if (target.isBlank()) throw IOException("Evidence index contains an invalid delivery target")
                                        add(target)
                                    }
                                }
                            } ?: emptySet(),
                            quarantined = item.optBoolean("quarantined", false),
                        )
                    )
                }
            }
        } catch (error: Exception) {
            if (error is IOException) throw error
            throw IOException("Evidence index is unreadable; refusing to overwrite or discard stored records", error)
        }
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
                    .put("permanentlyFailedTargets", JSONArray().apply {
                        record.permanentlyFailedTargets.forEach(::put)
                    })
                    .put("quarantined", record.quarantined)
            )
        }
        check(prefs.edit().putString(KEY_RECORDS, array.toString()).commit()) {
            "Unable to persist evidence metadata"
        }
    }

    companion object {
        /** How many records are quarantined (damaged, never retried). */
        fun quarantinedCount(context: Context): Int =
            EvidenceStore(context).quarantinedCount()

        /** Deletes every quarantined record + file; returns how many. */
        fun deleteQuarantined(context: Context): Int =
            EvidenceStore(context).deleteQuarantined()

        private val INDEX_LOCK = Any()
        const val MAX_FILE_BYTES = 50L * 1024 * 1024
        const val MAX_TOTAL_BYTES = 250L * 1024 * 1024
        const val MAX_ITEMS = 100
        const val STALE_DELIVERY_FILE_AGE_MS = 60L * 60L * 1000L
        const val STALE_EVIDENCE_WORK_FILE_AGE_MS = 24L * 60L * 60L * 1000L
        private const val PREFS_NAME = "vigil_evidence_index"
        private const val KEY_RECORDS = "records"
        private const val DIRECTORY_NAME = "vigil_evidence"
        private const val MAX_SOURCE_LENGTH = 64
        private const val MAX_ERROR_LENGTH = 240
        private const val MAX_LOCATION_LENGTH = 512
        private const val LOCATION_KEY_PREFIX = "evidence_location_"
        private fun locationKey(id: String) = LOCATION_KEY_PREFIX + id
        private const val ENCRYPTION_OVERHEAD_BYTES = 64L
    }
}
