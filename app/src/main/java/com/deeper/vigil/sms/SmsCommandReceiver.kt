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
import java.security.MessageDigest

/**
 * The fallback when there is no data at all: a text message with "vigil <secret> <command>".
 *
 * Three things have to hold before anything runs: the text comes from the owner's number
 * (or a number he promoted with /add), it carries the secret this installation
 * generated, and it is fresh. A phone number alone is not
 * authentication, because a sender id can be spoofed. Remote wipe is refused over SMS entirely:
 * it is irreversible and a text message is the weakest channel the app has.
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
        val log = EventLog(context)
        if (!settings.secureStorageAvailable) {
            log.tryAdd(
                LogEntry(
                    System.currentTimeMillis(),
                    "أوامر الرسائل متوقفة",
                    "التخزين المشفر غير متاح؛ تم رفض أوامر SMS بدل استخدام سر غير محمي.",
                    "التليفون",
                )
            )
            return
        }
        val secret = settings.smsSecret
        if (!settings.secureStorageAvailable || secret.isBlank() || secret == "غير متاح") {
            log.tryAdd(
                LogEntry(
                    System.currentTimeMillis(),
                    "أوامر الرسائل متوقفة",
                    "تعذر قراءة سر SMS من التخزين المشفر؛ تم رفض جميع الأوامر.",
                    "التليفون",
                )
            )
            return
        }

        messages.forEach { message ->
            val body = message.messageBody.orEmpty().trim()
            val sender = message.originatingAddress.orEmpty()
            val words = body.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (words.size < 3 || !words[0].equals("vigil", ignoreCase = true)) return@forEach

            val age = System.currentTimeMillis() - message.timestampMillis
            val fingerprint = MessageDigest.getInstance("SHA-256")
                .digest("$sender|\u0000${message.timestampMillis}|\u0000$body".toByteArray(Charsets.UTF_8))
                .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
            val replayPrefs = context.getSharedPreferences(REPLAY_PREFS, Context.MODE_PRIVATE)
            val seen = replayPrefs.getStringSet(KEY_SEEN, emptySet()).orEmpty()
            // One pure decision for every rejection reason, in the original order:
            // owner number, freshness, secret, wipe refusal, replay.
            val controllerDigits = runCatching {
                com.deeper.vigil.data.TrustedContacts(context).controllerPhoneDigits()
            }.getOrDefault(emptyList())
            when (com.deeper.vigil.security.SmsCommandPolicy.decide(
                senderDigits = sender.filter { it.isDigit() },
                ownerDigits = owner,
                controllerDigits = controllerDigits,
                ageMs = age,
                candidateSecret = words[1],
                storedSecret = secret,
                command = words[2],
                fingerprint = fingerprint,
                seenFingerprints = seen,
            )) {
                com.deeper.vigil.security.SmsCommandPolicy.Decision.REJECT_UNKNOWN_NUMBER -> {
                    log.tryAdd(LogEntry(System.currentTimeMillis(), "رسالة أمر من رقم مش معروف", "تم رفض أمر SMS من رقم غير موثوق؛ محتوى الرسالة لم يُسجل.", sender))
                    return@forEach
                }
                com.deeper.vigil.security.SmsCommandPolicy.Decision.REJECT_STALE -> {
                    log.tryAdd(LogEntry(System.currentTimeMillis(), "رسالة أمر خارج نافذة الصلاحية", "تم رفض أمر SMS قديم أو بتاريخ غير صالح؛ محتوى الرسالة لم يُسجل.", sender))
                    return@forEach
                }
                com.deeper.vigil.security.SmsCommandPolicy.Decision.REJECT_WRONG_SECRET -> {
                    log.tryAdd(LogEntry(System.currentTimeMillis(), "رسالة أمر بسر غلط", "تم رفض أمر SMS بسبب سر غير صحيح؛ محتوى الرسالة لم يُسجل.", sender))
                    return@forEach
                }
                com.deeper.vigil.security.SmsCommandPolicy.Decision.REJECT_WIPE -> {
                    log.tryAdd(LogEntry(System.currentTimeMillis(), "محاولة مسح برسالة", "المسح مش مسموح من SMS", sender))
                    reply(context, message, "المسح مش بيتنفذ من رسالة. استخدم تليجرام.")
                    return@forEach
                }
                com.deeper.vigil.security.SmsCommandPolicy.Decision.REJECT_REPLAY -> {
                    log.tryAdd(LogEntry(System.currentTimeMillis(), "رسالة أمر مكررة", "تم رفض إعادة تنفيذ نفس رسالة SMS.", sender))
                    return@forEach
                }
                com.deeper.vigil.security.SmsCommandPolicy.Decision.ALLOW -> Unit
            }

            // Receivers may run concurrently. Claim the fingerprint atomically in-process
            // before executing so two deliveries cannot both pass the replay check; the
            // policy check above is re-verified against the freshest set inside the lock.
            val replayDecision = synchronized(REPLAY_LOCK) {
                val current = replayPrefs.getStringSet(KEY_SEEN, emptySet()).orEmpty().toSet()
                when {
                    fingerprint in current -> ReplayDecision.DUPLICATE
                    replayPrefs.edit()
                        .putStringSet(KEY_SEEN, (current + fingerprint).toList().takeLast(MAX_SEEN_MESSAGES).toSet())
                        .commit() -> ReplayDecision.ACCEPTED
                    else -> ReplayDecision.PERSISTENCE_FAILED
                }
            }
            when (replayDecision) {
                ReplayDecision.DUPLICATE -> {
                    log.tryAdd(LogEntry(System.currentTimeMillis(), "رسالة أمر مكررة", "تم رفض إعادة تنفيذ نفس رسالة SMS.", sender))
                    return@forEach
                }
                ReplayDecision.PERSISTENCE_FAILED -> {
                    log.tryAdd(LogEntry(System.currentTimeMillis(), "تعذر حفظ حماية إعادة الرسائل", "تم رفض الأمر لأن سجل منع التكرار لم يُحفظ.", sender))
                    return@forEach
                }
                ReplayDecision.ACCEPTED -> Unit
            }

            val command = words.drop(2).joinToString(" ")
            // Commands run off the receiver's main thread: /update is a blocking
            // network call and /loc can wait for a fresh fix, neither of which may
            // hold a broadcast. goAsync keeps the process alive for the answer; the
            // replay fingerprint above was already claimed synchronously, so a
            // redelivery during execution is still refused. The same owner-number +
            // secret + freshness checks above gate every command, new ones included;
            // only wipe stays refused over SMS.
            val pendingResult = goAsync()
            val appContext = context.applicationContext
            Thread({
                try {
                    val answer = runCatching {
                        CommandHandler.handle(
                            appContext, command, "رسالة من $sender",
                            // Only the owner's own number counts as owner (for /add);
                            // a promoted controller number runs normal commands only.
                            isOwner = com.deeper.vigil.security.SmsCommandPolicy
                                .sameNumber(sender.filter { it.isDigit() }, owner),
                            isPrivateChat = true,
                        )
                    }.getOrElse { "حصل خطأ أثناء تنفيذ الأمر." }
                    reply(appContext, message, answer)
                } finally {
                    pendingResult.finish()
                }
            }, "vigil-sms-command").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun reply(context: Context, message: SmsMessage, text: String) {
        val target = message.originatingAddress ?: return
        runCatching {
            // Long replies (/help, /history, /lost) do not fit one SMS segment;
            // sendTextMessage would fail or truncate them, so split properly.
            @Suppress("DEPRECATION")
            val sms = SmsManager.getDefault()
            val parts = sms.divideMessage(text)
            if (parts.size <= 1) {
                sms.sendTextMessage(target, null, text, null, null)
            } else {
                sms.sendMultipartTextMessage(target, null, parts, null, null)
            }
        }.onFailure {
            EventLog(context).tryAdd(
                LogEntry(System.currentTimeMillis(), "الرد على الرسالة مابعتش", it.message.orEmpty(), target)
            )
        }
    }

    private enum class ReplayDecision { ACCEPTED, DUPLICATE, PERSISTENCE_FAILED }

    private companion object {
        val REPLAY_LOCK = Any()
        const val REPLAY_PREFS = "vigil_sms_replay"
        const val KEY_SEEN = "seen_fingerprints"
        const val MAX_SEEN_MESSAGES = 64
    }
}
