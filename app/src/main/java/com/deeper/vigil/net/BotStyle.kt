package com.deeper.vigil.net

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * One visual style for every message the bot sends: header, divider, body, time footer.
 * Plain text + emoji only, so it renders the same in every Telegram client and in SMS-safe
 * fallbacks. The command list has its own grouped layout and is not wrapped.
 */
object BotStyle {

    fun wrap(emoji: String, title: String, body: String, at: Long = System.currentTimeMillis()): String {
        val time = SimpleDateFormat("d MMMM yyyy، h:mm a", Locale("ar")).format(Date(at))
        return buildString {
            append("🛡️ ━━━ Vigil ━━━ 🛡️\n")
            append("$emoji $title\n")
            append("━━━━━━━━━━━━━━━\n")
            append(body.trim())
            append("\n━━━━━━━━━━━━━━━\n")
            append("🕐 $time")
        }
    }

    /** Emoji + Arabic title for a command reply. Unknown commands get the shield. */
    fun forCommand(command: String): Pair<String, String> = when (command.removePrefix("/")) {
        "status" -> "📊" to "حالة التليفون"
        "loc" -> "📍" to "الموقع"
        "history" -> "🗺️" to "سجل الموقع"
        "photo" -> "📸" to "تصوير صورة"
        "video" -> "🎥" to "تصوير فيديو"
        "audio" -> "🎙️" to "تسجيل صوت"
        "lost" -> "🚨" to "وضع الضياع"
        "msg" -> "💬" to "رسالة شاشة القفل"
        "ring" -> "🔔" to "الرنة"
        "lock" -> "🔒" to "قفل التليفون"
        "dead" -> "⬛" to "الشاشة السودة"
        "normal" -> "⬜" to "الرجوع للوضع الطبيعي"
        "stop" -> "🔇" to "كتم التنبيهات"
        "resume", "unmute" -> "🔊" to "رجوع التنبيهات"
        "net" -> "📶" to "الشبكة"
        "diag" -> "🩺" to "التشخيص"
        "version" -> "ℹ️" to "إصدار التطبيق"
        "update" -> "🔄" to "فحص التحديثات"
        else -> "🛡️" to "Vigil"
    }
}
