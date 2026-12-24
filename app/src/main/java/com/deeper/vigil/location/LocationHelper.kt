package com.deeper.vigil.location

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The last position the phone knows, without pulling in Play Services. */
object LocationHelper {

    @SuppressLint("MissingPermission")
    fun lastKnown(context: Context): Location? {
        val manager = context.getSystemService(LocationManager::class.java) ?: return null
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        return providers.mapNotNull { provider ->
            runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
        }.maxByOrNull { it.time }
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
