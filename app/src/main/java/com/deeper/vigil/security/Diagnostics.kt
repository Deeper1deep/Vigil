package com.deeper.vigil.security

import android.app.ActivityManager
import android.app.NotificationManager
import android.content.Context
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import com.deeper.vigil.capture.CaptureService
import com.deeper.vigil.data.EventLog
import com.deeper.vigil.data.TrustedContacts
import com.deeper.vigil.data.VigilSettings
import com.deeper.vigil.evidence.EvidenceDeliveryState
import com.deeper.vigil.evidence.EvidenceStore
import com.deeper.vigil.notify.AlertDispatcher
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * One honest snapshot of everything the app depends on, so "it does not work" becomes a list of
 * which dependency is missing instead of a guess. Shown on the diagnostics screen and returned by
 * /diag.
 */
object Diagnostics {

    fun report(context: Context): String {
        val settings = VigilSettings(context)
        val contacts = TrustedContacts(context)
        val notifications = NotificationManagerCompat.from(context).areNotificationsEnabled()
        val dnd = context.getSystemService(NotificationManager::class.java)
            ?.isNotificationPolicyAccessGranted == true
        val locationOn = runCatching {
            val manager = context.getSystemService(LocationManager::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                manager?.isLocationEnabled == true
            } else {
                manager?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true ||
                    manager?.isProviderEnabled(LocationManager.NETWORK_PROVIDER) == true
            }
        }.getOrDefault(false)
        val serviceRunning = runCatching {
            val manager = context.getSystemService(ActivityManager::class.java)
            manager?.getRunningServices(Int.MAX_VALUE)?.any {
                it.service.className == "com.deeper.vigil.service.VigilService"
            } == true
        }.getOrDefault(false)
        val battery = context.getSystemService(BatteryManager::class.java)
            ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        val last = runCatching { EventLog(context).list().firstOrNull() }.getOrNull()
        val lastError = last?.let {
            "${it.title} — ${format(it.at)}"
        } ?: "مفيش"

        fun mark(ok: Boolean) = if (ok) "✅" else "❌"

        return buildString {
            appendLine("تشخيص Vigil")
            appendLine("الإنترنت: ${mark(AlertDispatcher.isOnline(context))}")
            appendLine("التوكن: " + when {
                settings.telegramBotToken.isEmpty() -> "❌ مفيش"
                settings.botState == "REJECTED" -> "❌ تليجرام رفضه"
                else -> "✅ محفوظ" + if (settings.botUsername.isNotEmpty()) " (@${settings.botUsername})" else ""
            })
            appendLine("صاحب التليفون: " + if (contacts.ownerTelegramId.isEmpty()) {
                "❌ لسه مجاش رسالة منك للبوت"
            } else {
                "✅ ${contacts.ownerTelegramId}"
            })
            appendLine("صلاحية عدم الإزعاج: ${mark(dnd)}")
            appendLine("صلاحية الرسائل: ${mark(hasSms(context))}")
            appendLine("بيانات الشريحة: ${mark(hasPhoneState(context))}")
            appendLine("مدير الجهاز: ${mark(isDeviceAdmin(context))}")
            appendLine("صلاحية الإشعارات: ${mark(notifications)}")
            appendLine("استثناء البطارية: ${mark(context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true)}")
            appendLine("الموقع مفتوح: ${mark(locationOn)}")
            appendLine("صلاحية الموقع: ${mark(hasBackgroundLocation(context))}")
            appendLine("الخدمة شغالة: ${mark(serviceRunning)}")
            appendLine("طريقة الشغل: " + when (settings.serviceMode) {
                com.deeper.vigil.data.ServiceMode.SILENT -> "مخفي"
                com.deeper.vigil.data.ServiceMode.VISIBLE -> "ظاهر"
                com.deeper.vigil.data.ServiceMode.SCHEDULED -> "كل ربع ساعة"
            })
            appendLine("مرات إعادة التشغيل: ${settings.serviceRestarts}")
            appendLine("آخر تشغيل للخدمة: " + if (settings.serviceStartedAt == 0L) "لسه ماشتغلتش" else format(settings.serviceStartedAt))
            appendLine("تصوير الأدلة: ${captureStatusText(context)}")
            appendLine(
                "أدلة معلقة: " + (pendingEvidenceCount(context)?.toString() ?: "مش معروف")
            )
            appendLine(
                "أدلة محجورة (تالفة، مش بتتعاد): " +
                    (quarantinedEvidenceCount(context)?.toString() ?: "مش معروف")
            )
            appendLine("كود القفل: ${mark(settings.hasLockCode)}")
            appendLine("كود المسح: ${mark(settings.hasWipeCode)}")
            appendLine("الإيميل: ${mark(settings.emailConfigured)}")
            appendLine("البطارية: $battery%")
            appendLine("آخر حدث: $lastError")
        }.trim()
    }

    /** Honest capture state: feature off, armed and ready, or on but not armed. */
    fun captureStatusText(context: Context): String {
        val settings = VigilSettings(context)
        return when {
            !settings.dualCameraEvidenceEnabled -> "❌ مقفول من الإعدادات"
            CaptureService.isArmed() -> "✅ مفعّل وجاهز"
            else -> "⚠️ مفعّل بس مش جاهز — افتح التطبيق مرة عشان يتجهز"
        }
    }

    /**
     * Evidence not yet delivered to every destination, excluding quarantined
     * (damaged) records; null when the store cannot be read.
     */
    fun pendingEvidenceCount(context: Context): Int? = runCatching {
        EvidenceStore(context).list().count {
            !it.quarantined && it.state != EvidenceDeliveryState.DELIVERED
        }
    }.getOrNull()

    /** Quarantined (damaged, never retried) evidence; null when unreadable. */
    fun quarantinedEvidenceCount(context: Context): Int? = runCatching {
        EvidenceStore.quarantinedCount(context)
    }.getOrNull()

    private fun format(at: Long) =
        SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(at))
}
