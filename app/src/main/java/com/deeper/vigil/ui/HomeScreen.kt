package com.deeper.vigil.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.IconButton
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deeper.vigil.capture.CaptureService
import com.deeper.vigil.data.EventLog
import com.deeper.vigil.data.LogEntry
import com.deeper.vigil.data.VigilSettings
import com.deeper.vigil.net.BotState
import com.deeper.vigil.net.BotStatus
import com.deeper.vigil.security.PermissionSnapshot
import com.deeper.vigil.service.VigilService
import com.deeper.vigil.ui.theme.VigilColors
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Protection score 0..100 from real state only:
 * device admin 25, capture enabled+armed 25 (enabled only 12), bot ready 20
 * (configured only 8), service running 15, permissions 10 (pro-rated), battery >=20% 5.
 */
internal fun protectionScore(
    deviceAdmin: Boolean,
    captureEnabled: Boolean,
    captureArmed: Boolean,
    botReady: Boolean,
    botConfigured: Boolean,
    serviceRunning: Boolean,
    grantedPermissions: Int,
    totalPermissions: Int,
    batteryPercent: Int,
): Int {
    var score = 0
    if (deviceAdmin) score += 25
    score += when {
        captureEnabled && captureArmed -> 25
        captureEnabled -> 12
        else -> 0
    }
    score += when {
        botReady -> 20
        botConfigured -> 8
        else -> 0
    }
    if (serviceRunning) score += 15
    if (totalPermissions > 0) score += grantedPermissions * 10 / totalPermissions
    if (batteryPercent >= 20) score += 5
    return score.coerceIn(0, 100)
}

private fun batteryPercent(context: Context): Int {
    val intent = runCatching {
        context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    }.getOrNull()
    val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
    return if (level >= 0 && scale > 0) level * 100 / scale else -1
}

@Composable
fun HomeScreen(
    snapshot: PermissionSnapshot,
    onOpenSetup: () -> Unit,
    onQuickAction: (Int) -> Unit,
) {
    val context = LocalContext.current
    val settings = remember { VigilSettings(context) }
    val captureEnabled = settings.dualCameraEvidenceEnabled
    val captureArmed = CaptureService.isArmed()
    val botState = remember { BotStatus.state(context) }
    val botReady = botState == BotState.READY
    val botConfigured = settings.telegramBotToken.isNotBlank()
    val battery = remember { batteryPercent(context) }
    val serviceRunning = VigilService.isRunning()
    val score = protectionScore(
        deviceAdmin = snapshot.deviceAdmin,
        captureEnabled = captureEnabled,
        captureArmed = captureArmed,
        botReady = botReady,
        botConfigured = botConfigured,
        serviceRunning = serviceRunning,
        grantedPermissions = snapshot.grantedCount,
        totalPermissions = PermissionSnapshot.TOTAL,
        batteryPercent = battery,
    )
    // Each meter segment asks protectionScore for one factor alone, so the weights live in one place.
    fun part(admin: Boolean = false, capture: Boolean = false, bot: Boolean = false,
             service: Boolean = false, granted: Int = 0, level: Int = -1) =
        protectionScore(
            admin, capture && captureEnabled, capture && captureArmed, bot && botReady,
            bot && botConfigured, service && serviceRunning, granted, PermissionSnapshot.TOTAL, level,
        )
    val factors = listOf(
        Factor("مدير الجهاز", part(admin = snapshot.deviceAdmin), 25),
        Factor("تصوير الأدلة", part(capture = true), 25),
        Factor("بوت تيليجرام", part(bot = true), 20),
        Factor("خدمة الحماية", part(service = true), 15),
        Factor("الصلاحيات ${snapshot.grantedCount}/${PermissionSnapshot.TOTAL}", part(granted = snapshot.grantedCount), 10),
        Factor(if (battery >= 0) "البطارية $battery%" else "البطارية", part(level = battery), 5),
    )
    val today = remember {
        runCatching { EventLog(context).list().take(3) }.getOrDefault(emptyList())
    }
    val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    val greeting = when (hour) {
        in 5..11 -> "صباح الخير"
        in 12..17 -> "نهارك سعيد"
        else -> "مساء الخير"
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
    ) {
        ScreenHeader("Vigil", greeting) {
            IconButton(onClick = onOpenSetup) {
                Icon(Icons.Filled.Settings, contentDescription = "الإعدادات", tint = VigilColors.TextSecondary)
            }
        }
        Spacer(Modifier.height(16.dp))

        val state = if (score >= 80) VigilColors.Ok else VigilColors.Warn
        VigilCard(Modifier.fillMaxWidth(), rail = state) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    VigilMark(Modifier.size(56.dp))
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (score >= 80) "تليفونك محمي" else "الحماية ناقصة",
                            color = state,
                            style = MaterialTheme.typography.titleLarge,
                        )
                        Text(
                            when {
                                !snapshot.deviceAdmin -> "فعّل مدير الجهاز عشان الحماية تشتغل"
                                !captureEnabled -> "تصوير الأدلة مقفول من الإعدادات"
                                !captureArmed -> "افتح التطبيق بعد إعادة التشغيل عشان التصوير يتجهز"
                                !botConfigured -> "اربط بوت تيليجرام عشان توصلك التنبيهات"
                                !botReady -> "البوت مستني ربط حسابك"
                                else -> "كل حاجة شغالة زي ما المفروض"
                            },
                            color = VigilColors.TextSecondary,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                Text(
                    "نقاط الحماية: $score من 100",
                    color = VigilColors.Text,
                    style = MaterialTheme.typography.titleMedium,
                )
                Spacer(Modifier.height(8.dp))
                // Segment width is the factor's weight; its fill is what is earned.
                Row(Modifier.fillMaxWidth().height(8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    factors.forEach { f ->
                        Box(Modifier.weight(f.max.toFloat()).fillMaxHeight().clip(ChipShape).background(VigilColors.Surface3)) {
                            Box(Modifier.fillMaxWidth(f.earned.toFloat() / f.max).fillMaxHeight().background(f.tone))
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                factors.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        pair.forEach { f ->
                            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    if (f.earned == f.max) Icons.Filled.Check else Icons.Filled.Warning,
                                    contentDescription = if (f.earned == f.max) "تمام" else "ناقص",
                                    tint = if (f.earned == f.max) VigilColors.Ok else VigilColors.Warn,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(f.name, color = VigilColors.Text, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(24.dp))
        SectionTitle("إجراءات سريعة")
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuickAction("رنة", Icons.Filled.Phone, VigilColors.Accent, Modifier.weight(1f)) { onQuickAction(0) }
            QuickAction("قفل", Icons.Filled.Lock, VigilColors.Primary, Modifier.weight(1f)) { onQuickAction(1) }
            QuickAction("الموقع", Icons.Filled.LocationOn, VigilColors.Ok, Modifier.weight(1f)) { onQuickAction(2) }
            QuickAction("سودة", Icons.Filled.Warning, VigilColors.Bad, Modifier.weight(1f)) { onQuickAction(3) }
        }

        Spacer(Modifier.height(24.dp))
        SectionTitle("نشاط النهاردة")
        Spacer(Modifier.height(8.dp))
        VigilCard(Modifier.fillMaxWidth()) {
            Column {
                if (today.isEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconTile(Icons.Filled.Notifications, VigilColors.TextSecondary, VigilColors.Surface2, 40)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("مفيش نشاط لسه", color = VigilColors.Text, style = MaterialTheme.typography.titleMedium)
                            Text(
                                "أي محاولة فتح أو تغيير شريحة هتظهر هنا",
                                color = VigilColors.TextSecondary,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                } else {
                    today.forEachIndexed { index, entry ->
                        if (index > 0) {
                            Spacer(Modifier.height(8.dp))
                            Divider()
                            Spacer(Modifier.height(8.dp))
                        }
                        ActivityRow(entry)
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun ActivityRow(entry: LogEntry) {
    val iconTone = when {
        entry.title.contains("غلط") || entry.title.contains("اقتحام") ->
            Pair(Icons.Filled.Warning, VigilColors.Bad)
        entry.title.contains("موقع") -> Pair(Icons.Filled.LocationOn, VigilColors.Accent)
        entry.title.contains("تصوير") || entry.title.contains("أدلة") ->
            Pair(Icons.Filled.Lock, VigilColors.Primary)
        entry.title.contains("تيليجرام") || entry.title.contains("بوت") ->
            Pair(Icons.Filled.Send, VigilColors.Primary)
        else -> Pair(Icons.Filled.Notifications, VigilColors.TextSecondary)
    }
    val icon = iconTone.first
    val tone = iconTone.second
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconTile(icon, tone, tone.copy(alpha = 0.12f), 40)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                entry.title,
                color = VigilColors.Text,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                entry.detail,
                color = VigilColors.TextSecondary,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            SimpleDateFormat("HH:mm", Locale.US).format(Date(entry.at)),
            color = VigilColors.TextSecondary,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun QuickAction(
    label: String,
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier
            .heightIn(min = 72.dp)
            .clip(TileShape)
            .background(VigilColors.Surface2)
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint)
        Spacer(Modifier.height(8.dp))
        Text(label, color = VigilColors.Text, style = MaterialTheme.typography.labelSmall)
    }
}

private data class Factor(val name: String, val earned: Int, val max: Int) {
    val tone: Color get() = if (earned == max) VigilColors.Ok else VigilColors.Warn
}
