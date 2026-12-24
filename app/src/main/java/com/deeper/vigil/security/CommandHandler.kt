package com.deeper.vigil.security

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.RingtoneManager
import android.os.BatteryManager
import com.deeper.vigil.DeadModeActivity
import com.deeper.vigil.LockActivity
import com.deeper.vigil.data.VigilSettings
import com.deeper.vigil.location.LocationHelper
import com.deeper.vigil.notify.AlertDispatcher
import com.deeper.vigil.security.SecretHash

/** Runs one command and returns what to send back. Every command is logged with who sent it. */
object CommandHandler {

    fun handle(context: Context, rawCommand: String, actor: String): String {
        val settings = VigilSettings(context)
        val parts = rawCommand.trim().trimStart('/').split(" ").filter { it.isNotEmpty() }
        val command = parts.firstOrNull()?.lowercase() ?: return "أمر فاضي."
        val argument = parts.getOrNull(1)?.lowercase()

        return when (command) {
            "lock" -> {
                settings.lockScreenArmed = true
                AdminActions.lockNow(context)
                runCatching {
                    context.startActivity(
                        Intent(context, LockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
                log(context, "قفل عن بعد", "التليفون اتقفل من أمر", actor)
                "اتقفل ✅"
            }

            "ring" -> {
                val audio = context.getSystemService(AudioManager::class.java)
                audio?.setStreamVolume(AudioManager.STREAM_ALARM, audio.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
                runCatching {
                    RingtoneManager.getRingtone(context, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM))?.play()
                }
                log(context, "رنة عن بعد", "التليفون بيرن بأعلى صوت", actor)
                "بيرن دلوقتي 🔔"
            }

            "loc" -> {
                val text = LocationHelper.describe(LocationHelper.lastKnown(context))
                log(context, "طلب موقع", text.replace("\n", " · "), actor)
                text
            }

            "dead" -> {
                settings.deadMode = true
                AdminActions.lockNow(context)
                runCatching {
                    context.startActivity(
                        Intent(context, DeadModeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
                log(context, "وضع ميت", "الشاشة بقت سودة", actor)
                "الوضع الميت شغال. للخروج: /normal"
            }

            "normal" -> {
                settings.deadMode = false
                settings.lockScreenArmed = false
                log(context, "رجوع للوضع الطبيعي", "الوضع الميت اتقفل", actor)
                "رجعت طبيعي ✅"
            }

            "wipe" -> {
                val code = parts.getOrNull(2).orEmpty()
                if (argument != "confirm" || code.isEmpty()) {
                    "الأمر دا بيمسح كل حاجة على التليفون ومش بيتفك.\nلو متأكد ابعت: /wipe confirm <كود القفل>"
                } else if (!SecretHash.verify(code, settings.lockCodeHash)) {
                    log(context, "محاولة مسح بكود غلط", "الأمر اترفض", actor)
                    "الكود غلط. المسح مابدأش."
                } else {
                    val started = AdminActions.wipe(context, confirm = true)
                    log(context, "مسح عن بعد", if (started) "بدأ المسح" else "المسح مابدأش — مدير الجهاز مش مفعّل", actor)
                    if (started) "المسح بدأ." else "المسح مابدأش: مدير الجهاز مش مفعّل."
                }
            }

            "status" -> {
                val battery = context.getSystemService(BatteryManager::class.java)
                    ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
                "الحالة:\nمدير الجهاز: ${if (isDeviceAdmin(context)) "مفعّل" else "مقفول"}\n" +
                    "الوضع الميت: ${if (settings.deadMode) "شغال" else "مقفول"}\n" +
                    "البطارية: $battery%"
            }

            else -> "أمر مش معروف: /$command"
        }
    }

    private fun log(context: Context, title: String, detail: String, actor: String) {
        AlertDispatcher.dispatch(context, title, detail, actor)
    }
}
