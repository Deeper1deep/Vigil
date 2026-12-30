package com.deeper.vigil.location

import android.content.Context
import android.util.Log
import com.deeper.vigil.data.SecureStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The last positions the phone already obtained for another reason (a `/loc` fix, a live
 * session, a last-known lookup), kept so the owner can ask where the phone has been.
 *
 * This never starts GPS by itself: [record] is only called with a fix some existing flow
 * already paid for. Entries live in [SecureStore] encrypted preferences — location history
 * is exactly the data that must not sit in plaintext — and when encrypted storage is
 * unavailable the fix is dropped (logged) rather than written in the clear.
 *
 * Retention: at most [LocationHistoryPolicy.MAX_ENTRIES] entries, nothing older than
 * [LocationHistoryPolicy.MAX_AGE_MS], and consecutive near-identical fixes (under 25 m and
 * under 5 minutes apart) are deduplicated so a stationary phone in a live session does not
 * fill the history with copies of the same spot.
 */
object LocationHistory {

    data class Entry(
        val at: Long,
        val latitude: Double,
        val longitude: Double,
        val accuracyMeters: Float?,
        val source: String,
    )

    private const val TAG = "VigilLocationHistory"
    private const val KEY_HISTORY = "location_history_v1"
    private const val SECURE_RETRY_INTERVAL_MS = 60_000L

    private val LOCK = Any()

    @Volatile
    private var lastSecureFailureAt: Long = 0L

    /** Records a fix obtained just now. Invalid coordinates are ignored. */
    fun record(
        context: Context,
        latitude: Double,
        longitude: Double,
        accuracyMeters: Float?,
        source: String,
    ) {
        recordEntry(
            context,
            Entry(System.currentTimeMillis(), latitude, longitude, accuracyMeters, source),
        )
    }

    /**
     * Records a fix with the time it was actually taken, so a stale last-known position is
     * never presented as where the phone is now. Used by [LocationHelper]; the public
     * [record] stamps the current time.
     */
    internal fun recordEntry(context: Context, entry: Entry) {
        if (!LocationHistoryPolicy.isValid(entry)) return
        synchronized(LOCK) {
            // Recording is best-effort and can be called from frequent last-known lookups;
            // do not hammer a failing keystore on every call.
            val now = System.currentTimeMillis()
            if (now - lastSecureFailureAt < SECURE_RETRY_INTERVAL_MS) return
            val secure = SecureStore.shared(context)
            if (!secure.encrypted) {
                lastSecureFailureAt = now
                Log.w(TAG, "Encrypted storage unavailable; location fix was not recorded")
                return
            }
            val existing = readEntries(secure)
            if (!secure.encrypted) {
                // The read failed; writing now would replace the whole history with one fix.
                lastSecureFailureAt = System.currentTimeMillis()
                Log.w(TAG, "Location history could not be read; fix was not recorded")
                return
            }
            val stamped = entry.copy(
                at = entry.at.coerceIn(1L, now),
                source = LocationHistoryPolicy.sanitizeSource(entry.source),
            )
            if (!LocationHistoryPolicy.shouldRecord(stamped, existing)) return
            val updated = LocationHistoryPolicy.prune(existing + stamped, now)
            if (!secure.tryPut(KEY_HISTORY, LocationHistoryPolicy.encode(updated))) {
                lastSecureFailureAt = System.currentTimeMillis()
                Log.w(TAG, "Location history could not be saved encrypted; fix was not recorded")
            }
        }
    }

    /** Newest first, already pruned to the retention window. Empty when unavailable. */
    fun entries(context: Context): List<Entry> = synchronized(LOCK) {
        val secure = SecureStore.shared(context)
        if (!secure.encrypted) return@synchronized emptyList()
        val stored = readEntries(secure)
        val pruned = LocationHistoryPolicy.prune(stored, System.currentTimeMillis())
        if (pruned.size != stored.size) {
            // Opportunistically persist the prune so expired positions do not linger at rest
            // until the next fix happens to be recorded.
            if (pruned.isEmpty()) secure.tryRemove(KEY_HISTORY)
            else secure.tryPut(KEY_HISTORY, LocationHistoryPolicy.encode(pruned))
        }
        pruned
    }

    fun clear(context: Context) {
        synchronized(LOCK) {
            val secure = SecureStore.shared(context)
            if (!secure.tryRemove(KEY_HISTORY)) {
                Log.w(TAG, "Location history could not be cleared; encrypted storage unavailable")
            }
        }
    }

    /** Arabic summary for the owner, newest first, each entry with a maps link. */
    fun formatForOwner(context: Context, limit: Int = 10): String {
        val secure = SecureStore.shared(context)
        if (!secure.encrypted) {
            return "سجل الموقع غير متاح دلوقتي لأن التخزين المشفر مش شغال على التليفون."
        }
        return LocationHistoryPolicy.format(entries(context), limit)
    }

    private fun readEntries(secure: SecureStore): List<Entry> =
        secure.getOrNull(KEY_HISTORY)?.let(LocationHistoryPolicy::decode).orEmpty()
}

/**
 * Pure retention / dedupe / serialization / formatting rules, kept Android-free so they can
 * be unit-tested without a device (same pattern as [LocationAccessPolicy]).
 *
 * Serialization is one entry per line, `at|latitude|longitude|accuracyOrEmpty|source`, with
 * the source sanitized of separators on the way in. Malformed lines are skipped on decode:
 * history is best-effort, unlike trusted contacts where corruption must fail closed.
 */
internal object LocationHistoryPolicy {

    const val MAX_ENTRIES = 200
    const val MAX_AGE_MS = 30L * 24 * 60 * 60_000L
    const val DEDUPE_DISTANCE_METERS = 25.0
    const val DEDUPE_WINDOW_MS = 5 * 60_000L
    private const val MAX_SOURCE_LENGTH = 40

    fun isValid(entry: LocationHistory.Entry): Boolean =
        entry.at > 0L &&
            entry.latitude.isFinite() && entry.latitude in -90.0..90.0 &&
            entry.longitude.isFinite() && entry.longitude in -180.0..180.0 &&
            (entry.accuracyMeters == null ||
                (entry.accuracyMeters.isFinite() && entry.accuracyMeters >= 0f))

    fun sanitizeSource(source: String): String =
        source.replace('|', ' ').replace('\n', ' ').replace('\r', ' ')
            .trim().take(MAX_SOURCE_LENGTH).ifEmpty { "unknown" }

    /**
     * False when an existing entry already says the same thing: the entry nearest in time is
     * under [DEDUPE_DISTANCE_METERS] away and under [DEDUPE_WINDOW_MS] apart. Comparing
     * against the nearest in time (not just the newest) also stops a stale last-known fix
     * from being re-recorded every time something looks it up.
     */
    fun shouldRecord(candidate: LocationHistory.Entry, existing: List<LocationHistory.Entry>): Boolean {
        val nearest = existing.minByOrNull { kotlin.math.abs(it.at - candidate.at) } ?: return true
        val nearInTime = kotlin.math.abs(nearest.at - candidate.at) < DEDUPE_WINDOW_MS
        if (!nearInTime) return true
        return distanceMeters(candidate, nearest) >= DEDUPE_DISTANCE_METERS
    }

    /** Newest first, nothing older than [MAX_AGE_MS] before [now], at most [MAX_ENTRIES]. */
    fun prune(entries: List<LocationHistory.Entry>, now: Long): List<LocationHistory.Entry> =
        entries
            .filter { it.at >= now - MAX_AGE_MS }
            .sortedByDescending { it.at }
            .take(MAX_ENTRIES)

    fun distanceMeters(a: LocationHistory.Entry, b: LocationHistory.Entry): Double {
        val earthRadius = 6_371_000.0
        val dLat = Math.toRadians(b.latitude - a.latitude)
        val dLng = Math.toRadians(b.longitude - a.longitude)
        val lat1 = Math.toRadians(a.latitude)
        val lat2 = Math.toRadians(b.latitude)
        val h = sin(dLat / 2) * sin(dLat / 2) +
            cos(lat1) * cos(lat2) * sin(dLng / 2) * sin(dLng / 2)
        return 2 * earthRadius * atan2(sqrt(h), sqrt(1 - h))
    }

    fun encode(entries: List<LocationHistory.Entry>): String =
        entries.joinToString("\n") { entry ->
            listOf(
                entry.at.toString(),
                entry.latitude.toString(),
                entry.longitude.toString(),
                entry.accuracyMeters?.toString().orEmpty(),
                sanitizeSource(entry.source),
            ).joinToString("|")
        }

    fun decode(raw: String): List<LocationHistory.Entry> =
        raw.lineSequence().mapNotNull { line ->
            val parts = line.split("|")
            if (parts.size != 5) return@mapNotNull null
            val at = parts[0].toLongOrNull() ?: return@mapNotNull null
            val latitude = parts[1].toDoubleOrNull() ?: return@mapNotNull null
            val longitude = parts[2].toDoubleOrNull() ?: return@mapNotNull null
            val accuracy = if (parts[3].isEmpty()) null else parts[3].toFloatOrNull()
                ?: return@mapNotNull null
            LocationHistory.Entry(at, latitude, longitude, accuracy, sanitizeSource(parts[4]))
                .takeIf { isValid(it) }
        }.toList()

    fun sourceLabel(source: String): String = when (source.lowercase()) {
        "live" -> "موقع مباشر"
        "fresh" -> "موقع حديث"
        "last_known" -> "آخر موقع معروف"
        "gps" -> "GPS"
        "network" -> "شبكة"
        "fused" -> "مدمج"
        else -> source
    }

    fun format(
        entries: List<LocationHistory.Entry>,
        limit: Int = 10,
        timeZone: TimeZone = TimeZone.getDefault(),
        locale: Locale = Locale.getDefault(),
    ): String {
        val shown = entries.sortedByDescending { it.at }.take(limit.coerceAtLeast(0))
        if (shown.isEmpty()) {
            return "مفيش مواقع متسجلة لسه. أول ما التليفون يجيب موقع، هيظهر هنا."
        }
        val timeFormat = SimpleDateFormat("dd/MM HH:mm", locale).apply {
            this.timeZone = timeZone
        }
        return buildString {
            append("آخر ${shown.size} موقع متسجل (الأحدث الأول):")
            shown.forEach { entry ->
                append("\n\n")
                append(timeFormat.format(Date(entry.at)))
                append(" — ")
                append(sourceLabel(entry.source))
                entry.accuracyMeters?.let { append(" — الدقة: ${it.toInt()} متر") }
                append("\nhttps://maps.google.com/?q=${entry.latitude},${entry.longitude}")
            }
        }
    }
}
