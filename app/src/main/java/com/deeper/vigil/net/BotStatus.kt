package com.deeper.vigil.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.deeper.vigil.data.VigilSettings
import com.deeper.vigil.data.TrustedContacts
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * What the Telegram side is actually doing, so the screen can say which part is missing instead
 * of a bare "not active". Three separate facts: is there a token, does Telegram accept it, and has
 * the owner Telegram ID is configured locally and the owner has opened a private chat with the bot.
 */
enum class BotState { NO_TOKEN, NO_NETWORK, REJECTED, WAITING_FOR_OWNER, READY, UNKNOWN }

object BotStatus {

    fun check(context: Context) {
        val settings = VigilSettings(context)
        val token = settings.telegramBotToken
        if (token.isEmpty()) {
            settings.botState = BotState.NO_TOKEN.name
            return
        }
        if (!online(context)) {
            settings.botState = BotState.NO_NETWORK.name
            return
        }
        val body = runCatching { getMe(token) }.getOrNull()
        if (body == null) {
            settings.botState = BotState.REJECTED.name
            settings.botUsername = ""
            return
        }
        settings.botUsername = body.optJSONObject("result")?.optString("username").orEmpty()
        val ownerId = TrustedContacts(context).ownerTelegramId
        settings.botState = if (ownerId.isBlank() || settings.ownerChatId.isBlank()) {
            BotState.WAITING_FOR_OWNER.name
        } else {
            BotState.READY.name
        }
    }

    fun state(context: Context): BotState {
        val settings = VigilSettings(context)
        if (settings.telegramBotToken.isEmpty()) return BotState.NO_TOKEN
        return runCatching { BotState.valueOf(settings.botState) }.getOrDefault(BotState.UNKNOWN)
    }

    private fun online(context: Context): Boolean {
        // Without ACCESS_NETWORK_STATE (preview) these calls throw SecurityException.
        return runCatching {
            val manager = context.getSystemService(ConnectivityManager::class.java)
                ?: return@runCatching false
            val network = manager.activeNetwork ?: return@runCatching false
            val caps = manager.getNetworkCapabilities(network) ?: return@runCatching false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.getOrDefault(false)
    }

    private fun getMe(token: String): JSONObject? {
        val connection = (URL("https://api.telegram.org/bot$token/getMe").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 15_000
        }
        return try {
            val code = connection.responseCode
            val text = if (code == 200) {
                connection.inputStream.bufferedReader().use { it.readText() }
            } else {
                ""
            }
            val json = JSONObject(text.ifEmpty { "{}" })
            if (json.optBoolean("ok")) json else null
        } catch (error: Exception) {
            null
        } finally {
            connection.disconnect()
        }
    }
}
