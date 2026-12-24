package com.deeper.vigil.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.SmsManager
import android.telephony.SmsMessage
import com.deeper.vigil.data.EventLog
import com.deeper.vigil.data.LogEntry
import com.deeper.vigil.data.VigilSettings
import com.deeper.vigil.security.CommandHandler

/**
 * The fallback when there is no data at all: a text message with "vigil <command>".
 * Only the owner's own number is accepted.
 */
class SmsCommandReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "android.provider.Telephony.SMS_RECEIVED") return

        val messages = intent.extras?.let { extras ->
            @Suppress("DEPRECATION")
            val pdus = extras.get("pdus") as? Array<*> ?: return
            val format = extras.getString("format")
            pdus.mapNotNull { pdu ->
                runCatching {
                    @Suppress("DEPRECATION")
                    SmsMessage.createFromPdu(pdu as ByteArray, format)
                }.getOrNull()
            }
        }.orEmpty()

        val settings = VigilSettings(context)
        val owner = settings.ownerPhone.filter { it.isDigit() }

        messages.forEach { message ->
            val body = message.messageBody.orEmpty().trim()
            val sender = message.originatingAddress.orEmpty().filter { it.isDigit() }
            if (!body.startsWith("vigil", ignoreCase = true)) return@forEach

            if (owner.isEmpty() || !sender.endsWith(owner.takeLast(9))) {
                EventLog(context).add(
                    LogEntry(System.currentTimeMillis(), "رسالة أمر من رقم مش معروف", body, sender)
                )
                return@forEach
            }

            val command = body.removePrefix("vigil").removePrefix("Vigil").trim()
            val reply = CommandHandler.handle(context, command, "رسالة من $sender")
            runCatching {
                SmsManager.getDefault().sendTextMessage(message.originatingAddress, null, reply, null, null)
            }
        }
    }
}
