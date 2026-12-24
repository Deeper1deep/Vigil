package com.deeper.vigil.notify

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Alerts that could not be sent (no network, airplane mode) are queued here and retried,
 * so a thief switching the radio off does not silence the phone.
 */
data class PendingAlert(val at: Long, val title: String, val detail: String)

class PendingAlerts(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("vigil_pending", Context.MODE_PRIVATE)

    fun add(title: String, detail: String) {
        val items = list().toMutableList()
        items.add(PendingAlert(System.currentTimeMillis(), title, detail))
        save(items.take(MAX))
    }

    fun list(): List<PendingAlert> {
        val out = mutableListOf<PendingAlert>()
        runCatching {
            val array = JSONArray(prefs.getString(KEY, "[]").orEmpty())
            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                out += PendingAlert(item.optLong("at"), item.optString("title"), item.optString("detail"))
            }
        }
        return out
    }

    fun clear() = prefs.edit().putString(KEY, "[]").apply()

    private fun save(items: List<PendingAlert>) {
        val array = JSONArray()
        items.forEach {
            array.put(JSONObject().put("at", it.at).put("title", it.title).put("detail", it.detail))
        }
        prefs.edit().putString(KEY, array.toString()).apply()
    }

    private companion object {
        const val KEY = "queue"
        const val MAX = 50
    }
}
