package com.deeper.vigil.location

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.content.pm.PackageManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The last position the phone knows, without pulling in Play Services. */
object LocationHelper {

    fun accessState(context: Context): LocationAccessState {
        val hasPermission = context.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            context.checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val manager = context.getSystemService(LocationManager::class.java)
        val hasProvider = manager != null && listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
        ).any { provider -> runCatching { manager.isProviderEnabled(provider) }.getOrDefault(false) }
        return LocationAccessPolicy.evaluate(hasPermission, hasProvider)
    }

    /**
     * The newest position any provider already has. The fix is also added to the encrypted
     * [LocationHistory] with its real timestamp (deduplicated there), so repeated lookups of
     * the same stale fix do not pile up or look fresh.
     */
    @SuppressLint("MissingPermission")
    fun lastKnown(context: Context): Location? {
        if (accessState(context) == LocationAccessState.PERMISSION_DENIED) return null
        val manager = context.getSystemService(LocationManager::class.java) ?: return null
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        val fix = providers.mapNotNull { provider ->
            runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
        }.maxByOrNull { it.time }
        fix?.let { recordFix(context, it, "last_known") }
        return fix
    }

    /**
     * Asks for one fresh fix and waits for it. Returns null when the phone has no location
     * provider ready or the permission is missing, so the caller can say which it was.
     */
    @SuppressLint("MissingPermission")
    fun fresh(context: Context, timeoutMillis: Long = 12_000, source: String = "fresh"): Location? {
        if (accessState(context) != LocationAccessState.AVAILABLE) return null
        val manager = context.getSystemService(LocationManager::class.java) ?: return null
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .filter { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
        if (providers.isEmpty()) return null
        val latch = java.util.concurrent.CountDownLatch(1)
        var result: Location? = null
        val listener = object : android.location.LocationListener {
            override fun onLocationChanged(location: Location) {
                result = location
                latch.countDown()
            }
            override fun onProviderDisabled(provider: String) = Unit
            override fun onProviderEnabled(provider: String) = Unit
            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) = Unit
        }
        // Ask every enabled provider: indoors GPS may never fix while network location can.
        val registered = providers.any { provider ->
            runCatching {
                manager.requestSingleUpdate(provider, listener, android.os.Looper.getMainLooper())
                true
            }.getOrDefault(false)
        }
        if (!registered) return null
        val fix = try {
            runCatching { latch.await(timeoutMillis, java.util.concurrent.TimeUnit.MILLISECONDS) }
            result
        } finally {
            runCatching { manager.removeUpdates(listener) }
        }
        // A fix this flow already obtained goes into the encrypted history; no extra GPS.
        fix?.let { recordFix(context, it, source) }
        return fix
    }

    private fun recordFix(context: Context, location: Location, source: String) {
        runCatching {
            LocationHistory.recordEntry(
                context,
                LocationHistory.Entry(
                    at = if (location.time > 0L) location.time else System.currentTimeMillis(),
                    latitude = location.latitude,
                    longitude = location.longitude,
                    accuracyMeters = if (location.hasAccuracy()) location.accuracy else null,
                    source = source,
                ),
            )
        }
    }

    /**
     * What the phone knows, with how old the fix is. This is the last position the phone
     * recorded, not a live one, and the text says so.
     */
    fun describe(location: Location?): String {
        if (location == null) {
            return "مفيش موقع محفوظ على التليفون. يا الموقع مقفول، يا الصلاحية مش ممنوحة، يا التليفون ماسجلش موقع لسه."
        }
        val minutes = ((System.currentTimeMillis() - location.time) / 60_000L).coerceAtLeast(0)
        val age = when {
            minutes < 1 -> "من أقل من دقيقة"
            minutes < 60 -> "من $minutes دقيقة"
            minutes < 1440 -> "من ${minutes / 60} ساعة"
            else -> "من ${minutes / 1440} يوم"
        }
        val time = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(location.time))
        val accuracy = location.accuracy.toInt()
        val link = "https://maps.google.com/?q=${location.latitude},${location.longitude}"
        return "آخر موقع معروف للتليفون ($age - مش لايف):\n$link\nالدقة: $accuracy متر\nاتسجل الساعة: $time"
    }
}
