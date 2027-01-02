package com.deeper.vigil.ui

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.deeper.vigil.data.EventLog
import com.deeper.vigil.security.PermissionSnapshot
import com.deeper.vigil.ui.theme.VigilColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HomeScreen(
    snapshot: PermissionSnapshot,
    onOpenSetup: () -> Unit,
    onQuickAction: (Int) -> Unit,
) {
    val context = LocalContext.current
    val latestEvent = remember(context) {
        runCatching { EventLog(context).list().firstOrNull() }.getOrNull()
    }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
    ) {
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            VigilMark(Modifier.size(34.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Vigil", color = VigilColors.Text, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
                Text(android.os.Build.MODEL ?: "جهازك", color = VigilColors.TextTertiary, style = MaterialTheme.typography.bodySmall)
            }
            Box(
                Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(VigilColors.Surface2)
                    .clickableNoRipple(onOpenSetup),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.Settings, contentDescription = null, tint = VigilColors.TextSecondary, modifier = Modifier.size(19.dp)) }
        }

        Spacer(Modifier.height(16.dp))
        VigilCard(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                val ok = snapshot.complete
                val tone = if (ok) VigilColors.Ok else VigilColors.Warn
                Box(
                    Modifier
                        .size(96.dp)
                        .clip(CircleShape)
                        .background(tone.copy(alpha = 0.10f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (ok) Icons.Filled.CheckCircle else Icons.Filled.Warning,
                        contentDescription = null,
                        tint = tone,
                        modifier = Modifier.size(40.dp),
                    )
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    if (ok) "التليفون محمي" else "الحماية ناقصة",
                    color = VigilColors.Text,
                    style = MaterialTheme.typography.titleLarge,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    if (ok) "كل الصلاحيات مفعّلة" else "فاضل ${PermissionSnapshot.TOTAL - snapshot.grantedCount} صلاحيات — اضغط الإعدادات",
                    color = VigilColors.TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            QuickAction("رن", Icons.Filled.Phone, VigilColors.Accent, Modifier.weight(1f)) { onQuickAction(0) }
            QuickAction("قفل", Icons.Filled.Lock, VigilColors.Primary, Modifier.weight(1f)) { onQuickAction(1) }
            QuickAction("الموقع", Icons.Filled.LocationOn, VigilColors.Ok, Modifier.weight(1f)) { onQuickAction(2) }
            QuickAction("وضع ميت", Icons.Filled.MoreVert, VigilColors.Bad, Modifier.weight(1f)) { onQuickAction(3) }
        }

        Spacer(Modifier.height(14.dp))
        VigilCard(Modifier.fillMaxWidth()) {
            Column {
                SectionTitle("الحماية", "${snapshot.grantedCount} من ${PermissionSnapshot.TOTAL} شغال")
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChipFor("مدير الجهاز", snapshot.deviceAdmin)
                    ChipFor("الموقع", snapshot.backgroundLocation)
                    ChipFor("الرسائل", snapshot.sms)
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChipFor("البطارية", snapshot.batteryExempt)
                    ChipFor("عدم الإزعاج", snapshot.notificationPolicy)
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        VigilCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(Icons.Filled.Notifications, VigilColors.TextSecondary, VigilColors.Surface2, 38)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    if (latestEvent == null) {
                        Text("مفيش أحداث لسه", color = VigilColors.Text, style = MaterialTheme.typography.titleMedium)
                        Text("أي محاولة فتح أو تغيير شريحة هتظهر هنا", color = VigilColors.TextTertiary, style = MaterialTheme.typography.bodySmall)
                    } else {
                        val time = remember(latestEvent.at) {
                            SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(latestEvent.at))
                        }
                        Text(latestEvent.title, color = VigilColors.Text, style = MaterialTheme.typography.titleMedium)
                        Text(
                            listOf(latestEvent.actor, time).filter { it.isNotBlank() }.joinToString(" · "),
                            color = VigilColors.TextTertiary,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(90.dp))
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
    Box(
        modifier
            .clip(CardShape)
            .background(Brush.verticalGradient(listOf(VigilColors.Surface1, Color(0xFF111925))))
            .clickableNoRipple(onClick)
            .padding(vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
            Spacer(Modifier.height(6.dp))
            Text(label, color = VigilColors.Text, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun ChipFor(label: String, on: Boolean) {
    StatusChip(label, if (on) VigilColors.Ok else VigilColors.Warn)
}

@Composable
fun BottomNav(selected: Int, onSelect: (Int) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(VigilColors.Bg)
            .padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        NavItem("الرئيسية", Icons.Filled.Home, selected == 0) { onSelect(0) }
        NavItem("الموقع", Icons.Filled.LocationOn, selected == 1) { onSelect(1) }
        NavItem("السجل", Icons.Filled.List, selected == 2) { onSelect(2) }
        NavItem("التحكم", Icons.Filled.Send, selected == 3) { onSelect(3) }
        NavItem("الإعدادات", Icons.Filled.Settings, selected == 4) { onSelect(4) }
    }
}

@Composable
private fun NavItem(label: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit) {
    val tone = if (selected) VigilColors.Primary else VigilColors.TextTertiary
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clickableNoRipple(onClick).padding(horizontal = 6.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tone, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(4.dp))
        Text(label, color = tone, style = MaterialTheme.typography.labelSmall)
    }
}

/** A tab that is designed but not built yet. Says so instead of pretending. */
@Composable
fun ComingSoon(title: String, note: String) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(120.dp))
        Text(title, color = VigilColors.Text, style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(note, color = VigilColors.TextTertiary, style = MaterialTheme.typography.bodySmall)
    }
}
