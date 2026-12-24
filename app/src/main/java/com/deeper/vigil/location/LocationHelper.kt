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

    fun describe(location: Location?): String {
        if (location == null) return "مفيش موقع متسجل. الموقع ممكن يكون مقفول أو الصلاحية مش ممنوحة."
        val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(location.time))
        val accuracy = location.accuracy.toInt()
        val link = "https://maps.google.com/?q=${location.latitude},${location.longitude}"
        return "المكان: $link\nالدقة: $accuracy متر\nآخر تحديث: $time"
    }
}
