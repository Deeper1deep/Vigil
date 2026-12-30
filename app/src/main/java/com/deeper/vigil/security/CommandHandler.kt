package com.deeper.vigil.security

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.RingtoneManager
import android.os.BatteryManager
import com.deeper.vigil.DeadModeActivity
import android.content.IntentFilter
import com.deeper.vigil.LockActivity
import com.deeper.vigil.data.VigilSettings
import com.deeper.vigil.location.LiveLocation
import com.deeper.vigil.location.LocationHelper
import com.deeper.vigil.notify.AlertDispatcher
import com.deeper.vigil.notify.NetworkPanel
import com.deeper.vigil.notify.RingState
import com.deeper.vigil.security.SecretHash

/** Runs one command and returns what to send back. Every command is logged with who sent it. */
object CommandHandler {

    fun handle(context: Context, rawCommand: String, actor: String): String {
        val settings = VigilSettings(context)
        val parts = rawCommand.trim().trimStart('/').split(" ").filter { it.isNotEmpty() }
        val command = parts.firstOrNull()?.lowercase() ?: return "أمر فاضي."
        val argument = parts.getOrNull(1)?.lowercase()

        return when (command) {
            // Silence the noise from anywhere, without opening the app: /stop stops the ring and
            // mutes every outgoing alert for a while. /resume turns the alerts back on.
            "stop", "mute" -> {
                val minutes = argument?.toIntOrNull()?.coerceIn(1, 240) ?: 30
                settings.mutedUntil = System.currentTimeMillis() + minutes * 60_000L
                RingState.stop(context)
                log(context, "كتم التنبيهات", "الرنة اتوقفت والتنبيهات مكتومة $minutes دقيقة", actor)
                "تمام. الرنة اتوقفت، والتنبيهات مكتومة $minutes دقيقة.\n" +
                    "الأوامر لسه شغالة زي ما هي. للرجوع: /resume"
            }

            "resume", "unmute" -> {
                settings.mutedUntil = 0L
                log(context, "التنبيهات رجعت", "الكتم اتلغى بأمر منك", actor)
                "التنبيهات رجعت شغالة."
            }

            "lock" -> {
                settings.lockScreenArmed = true
                val locked = AdminActions.lockNow(context)
                val shown = runCatching {
                    context.startActivity(
                        Intent(context, LockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                    true
                }.getOrDefault(false)
                log(
                    context,
                    "قفل عن بعد",
                    when {
                        locked && shown -> "الشاشة اتقفلت وشاشة القفل ظهرت"
                        shown -> "شاشة القفل ظهرت، لكن قفل الشاشة نفسه ماشتغلش (مدير الجهاز مش مفعّل)"
                        else -> "ماعرفتش أعرض شاشة القفل"
                    },
                    actor,
                )
                when {
                    locked && shown -> "اتقفل ✅"
                    shown -> "شاشة القفل ظهرت. قفل الشاشة نفسه ماشتغلش لأن مدير الجهاز مش مفعّل."
                    else -> "ماعرفتش أقفل التليفون. اتأكد إن مدير الجهاز مفعّل، وإن التليفون مش في وضع مشغول."
                }
            }

            "ring" -> {
                if (argument == "stop") {
                    val wasRinging = RingState.isRinging()
                    RingState.stop(context)
                    log(
                        context,
                        "رنة عن بعد",
                        if (wasRinging) "الرنة اتوقفت بأمر منك" else "مفيش رنة شغالة",
                        actor,
                    )
                    if (wasRinging) "الرنة اتوقفت." else "مفيش رنة شغالة دلوقتي."
                } else {
                    val rang = ringNow(context)
                    log(
                        context,
                        "رنة عن بعد",
                        if (rang) "التليفون بيرن بأعلى صوت" else "الرنة ماشتغلتش",
                        actor,
                    )
                    if (rang) "بيرن دلوقتي 🔔\nللإيقاف: /ring stop\n$lastRingDetail" else "ماعرفتش أشغّل الرنة. اتأكد من صلاحيات الصوت والتليفون مش في وضع صامت كامل."
                }
            }

            "loc" -> {
                if (argument == "stop") {
                    LiveLocation.stop(context)
                    return "الموقع المباشر اتوقف."
                }
                val location = if (argument == "now") {
                    LocationHelper.fresh(context) ?: LocationHelper.lastKnown(context)
                } else {
                    LocationHelper.lastKnown(context)
                }
                val text = LocationHelper.describe(location)
                log(context, "طلب موقع", text.replace("\n", " · "), actor)
                when (LiveLocation.start(context)) {
                    LiveLocation.StartResult.STARTED ->
                        "$text\n\nبدأت جلسة موقع مباشر: نقطة كل 30 ثانية لمدة 15 دقيقة.\nللإيقاف: /loc stop"
                    LiveLocation.StartResult.ALREADY_RUNNING ->
                        "$text\n\nجلسة الموقع المباشر شغالة بالفعل، وتم تمديدها لمدة 15 دقيقة.\nللإيقاف: /loc stop"
                    LiveLocation.StartResult.PERMISSION_DENIED ->
                        "$text\n\nلم تبدأ جلسة الموقع المباشر: صلاحية الموقع غير ممنوحة. افتح إعدادات التطبيق واسمح بالموقع ثم أعد المحاولة."
                    LiveLocation.StartResult.LOCATION_DISABLED ->
                        "$text\n\nلم تبدأ جلسة الموقع المباشر: فعّل خدمات الموقع على الهاتف ثم أعد المحاولة."
                }
            }

            "dead" -> {
                settings.deadMode = true
                val locked = AdminActions.lockNow(context)
                val shown = runCatching {
                    context.startActivity(
                        Intent(context, DeadModeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                    true
                }.getOrDefault(false)
                log(context, "وضع ميت", if (shown) "الشاشة بقت سودة" else "الشاشة السودة مظهرتش", actor)
                if (shown) {
                    "الوضع الميت شغال. للخروج: /normal" + if (locked) "" else " (قفل الشاشة نفسه ماشتغلش)"
                } else {
                    "ماعرفتش أعرض الشاشة السودة. جرّب تاني والتليفون مفتوح."
                }
            }

            "normal" -> {
                settings.deadMode = false
                settings.lockScreenArmed = false
                // Tell a running dead-mode screen to close itself; the flag alone would leave it black.
                context.sendBroadcast(
                    Intent(DeadModeActivity.ACTION_DEAD_MODE_OFF).setPackage(context.packageName),
                    DeadModeActivity.INTERNAL_BROADCAST_PERMISSION,
                )
                // ACTION_CLOSE_SYSTEM_DIALOGS is protected by a signature-level permission.
                // A regular app must not broadcast it; Android closes its own system UI as needed.
                log(context, "رجوع للوضع الطبيعي", "الوضع الميت اتقفل", actor)
                "رجعت طبيعي ✅"
            }

            "wipe" -> {
                val now = System.currentTimeMillis()
                if (settings.wipeLockedUntil > now) {
                    "المسح مقفول مؤقتًا بعد محاولات كتير. جرّب بعد ${(settings.wipeLockedUntil - now) / 60_000L + 1} دقيقة."
                } else if (!settings.hasWipeCode) {
                    "مفيش كود مسح متظبط في الإعدادات، والمسح مش هيتنفذ من غير كود مخصص ليه."
                } else {
                    val code = parts.getOrNull(2).orEmpty()
                    if (argument != "confirm" || code.isEmpty()) {
                        "الأمر دا بيمسح كل حاجة على التليفون ومش بيتفك.\nلو متأكد ابعت: /wipe confirm <كود المسح>"
                    } else if (!SecretHash.verify(code, settings.wipeCodeHash)) {
                        val failures = settings.wipeFailures + 1
                        settings.wipeFailures = failures
                        if (failures >= 3) {
                            settings.wipeLockedUntil = now + 15 * 60_000L
                            settings.wipeFailures = 0
                        }
                        AlertDispatcher.dispatch(
                            context,
                            "محاولة مسح بكود غلط",
                            "محاولة رقم $failures من $actor",
                            actor,
                        )
                        "الكود غلط. المسح مابدأش."
                    } else {
                        settings.wipeFailures = 0
                        val started = AdminActions.wipe(context, confirm = true)
                        log(
                            context,
                            "مسح عن بعد",
                            if (started) "بدأ المسح" else "المسح مابدأش — مدير الجهاز مش مفعّل",
                            actor,
                        )
                        if (started) "المسح بدأ." else "المسح مابدأش: مدير الجهاز مش مفعّل."
                    }
                }
            }

            "net" -> {
                NetworkPanel.post(context)
                log(context, "طلب الشبكة", "من $actor", actor)
                "وضع الطيران وبيانات الموبايل مش مسموح لتطبيق عادي يفتحهم أو يقفلهم - ديه حماية من أندرويد نفسه.\n" +
                    "بعتلك إشعار فيه زرارين: وضع الطيران، وبيانات الموبايل. دوسة واحدة على كل واحد."
            }

            "diag" -> {
                val report = Diagnostics.report(context)
                log(context, "طلب تشخيص", "من $actor", actor)
                report
            }

            "status" -> {
                log(context, "طلب حالة", "من $actor", actor)
                val battery = context.getSystemService(BatteryManager::class.java)
                    ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
                "الحالة:\nمدير الجهاز: ${if (isDeviceAdmin(context)) "مفعّل" else "مقفول"}\n" +
                    "الوضع الميت: ${if (settings.deadMode) "شغال" else "مقفول"}\n" +
                    "تصوير الأدلة: ${Diagnostics.captureStatusText(context)}\n" +
                    "أدلة معلقة: ${Diagnostics.pendingEvidenceCount(context)?.toString() ?: "مش معروف"}\n" +
                    "البطارية: $battery%"
            }

            else -> {
                // Never persist arbitrary command arguments; they may contain credentials.
                log(context, "أمر مش معروف", "أمر غير معروف: /$command", actor)
                "أمر مش معروف: /$command"
            }
        }
    }

    /**
     * The "رن" button on the home screen goes through the same path as /ring, so the sound can be
     * stopped from the notification and it never runs past its minute. Tapping it again stops it.
     */
    fun startRing(context: Context): Boolean {
        if (RingState.isRinging()) {
            RingState.stop(context)
            log(context, "رنة من Vigil", "الرنة اتوقفت من التطبيق", "انت")
            return true
        }
        val rang = ringNow(context)
        log(
            context,
            "رنة من Vigil",
            if (rang) "التليفون بيرن بأعلى صوت." else "الرنة ماشتغلتش.",
            "انت",
        )
        return rang
    }

    /**
     * Rings at full volume even when the phone is on silent: the Do Not Disturb access the app
     * asks for is what lets it lift the filter for the alarm, and the volumes are put back after.
     */
    fun ringNow(context: Context): Boolean {
        RingState.stop(context)
        val audio = context.getSystemService(AudioManager::class.java) ?: return false
        val notificationManager = context.getSystemService(android.app.NotificationManager::class.java)
        val hadDndAccess = notificationManager?.isNotificationPolicyAccessGranted == true
        val previousFilter = if (hadDndAccess) notificationManager?.currentInterruptionFilter else null
        val previousAlarm = runCatching { audio.getStreamVolume(AudioManager.STREAM_ALARM) }.getOrNull()

        if (hadDndAccess) {
            runCatching {
                notificationManager?.setInterruptionFilter(android.app.NotificationManager.INTERRUPTION_FILTER_ALL)
            }
        }
        runCatching {
            audio.setStreamVolume(
                AudioManager.STREAM_ALARM,
                audio.getStreamMaxVolume(AudioManager.STREAM_ALARM),
                0,
            )
        }
        val alarmVolume = runCatching { audio.getStreamVolume(AudioManager.STREAM_ALARM) }.getOrDefault(-1)
        val maxVolume = runCatching { audio.getStreamMaxVolume(AudioManager.STREAM_ALARM) }.getOrDefault(-1)

        // Play it, do not just turn the volume up. Alarm stream first, then the ringtone, and a
        // generated tone if the phone has no alarm sound set at all.
        val stop = playAlarm(context)
        if (stop == null) {
            restore(audio, previousAlarm, notificationManager, hadDndAccess, previousFilter)
            return false
        }
        RingState.start(context) {
            runCatching { stop() }
            restore(audio, previousAlarm, notificationManager, hadDndAccess, previousFilter)
        }
        Thread {
            runCatching { Thread.sleep(60_000) }
            RingState.stop(context)
        }.apply { isDaemon = true }.start()
        lastRingDetail = "الصوت: $alarmVolume من $maxVolume، وإذن عدم الإزعاج: " +
            if (hadDndAccess) "ممنوح" else "مش ممنوح"
        return true
    }

    /** Holds the last thing worth telling the owner about the ring, for the reply text. */
    @Volatile
    var lastRingDetail: String = ""

    /** Starts the loudest sound this phone will make, and returns how to stop it. */
    private fun playAlarm(context: Context): (() -> Unit)? {
        val candidates = listOf(
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
        ).filterNotNull()

        for (uri in candidates) {
            val played = runCatching {
                android.media.MediaPlayer().apply {
                    setAudioAttributes(
                        android.media.AudioAttributes.Builder()
                            .setUsage(android.media.AudioAttributes.USAGE_ALARM)
                            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    setDataSource(context, uri)
                    isLooping = true
                    prepare()
                    start()
                }
            }.getOrNull()
            if (played != null) {
                return {
                    runCatching { played.stop() }
                    runCatching { played.release() }
                }
            }
        }

        // Nothing to play on this phone: make a tone instead of failing silently.
        return runCatching {
            val tone = android.media.ToneGenerator(AudioManager.STREAM_ALARM, 100)
            tone.startTone(android.media.ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 60_000)
            val stopper: () -> Unit = {
                runCatching { tone.stopTone() }
                runCatching { tone.release() }
            }
            stopper
        }.getOrNull()
    }

    private fun restore(
        audio: AudioManager,
        previousAlarm: Int?,
        notificationManager: android.app.NotificationManager?,
        hadDndAccess: Boolean,
        previousFilter: Int?,
    ) {
        if (previousAlarm != null) {
            runCatching { audio.setStreamVolume(AudioManager.STREAM_ALARM, previousAlarm, 0) }
        }
        if (hadDndAccess && previousFilter != null) {
            runCatching { notificationManager?.setInterruptionFilter(previousFilter) }
        }
    }

    private fun log(context: Context, title: String, detail: String, actor: String) {
        AlertDispatcher.dispatch(context, title, detail, actor)
    }
}
