package com.deeper.vigil.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.deeper.vigil.security.appDetailsIntent
import com.deeper.vigil.security.batterySettingsIntent
import com.deeper.vigil.security.hasFineLocation
import com.deeper.vigil.security.notificationPolicyIntent
import com.deeper.vigil.security.PermissionSnapshot
import com.deeper.vigil.security.requestDeviceAdminIntent
import com.deeper.vigil.ui.theme.VigilColors

/**
 * First run. Every permission the protection needs, with what it buys, one tap each.
 */
@Composable
fun OnboardingScreen(
    snapshot: PermissionSnapshot,
    onRefresh: () -> Unit,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    val locationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { onRefresh() }
    val smsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { onRefresh() }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
    ) {
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconTile(Icons.Filled.Lock, VigilColors.Accent, VigilColors.Accent.copy(alpha = 0.12f), 40)
            Spacer(Modifier.width(10.dp))
            Column {
                Text("Vigil", color = VigilColors.Text, fontWeight = FontWeight.Bold)
                Text("حماية التليفون", color = VigilColors.TextTertiary, style = MaterialTheme.typography.bodySmall)
            }
        }

        Spacer(Modifier.height(26.dp))
        Text(
            "خلّي تليفونك\nمحمي في 5 دقايق",
            color = VigilColors.Text,
            style = MaterialTheme.typography.headlineMedium,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            "كل صلاحية هنا بتتطلب مرة واحدة بس، ومكتوب جنبها فايدتها بالظبط.",
            color = VigilColors.TextSecondary,
            style = MaterialTheme.typography.bodyMedium,
        )

        Spacer(Modifier.height(20.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("الإعداد", color = VigilColors.TextTertiary, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.weight(1f))
            Text(
                "${snapshot.grantedCount} من ${PermissionSnapshot.TOTAL}",
                color = VigilColors.TextTertiary,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Spacer(Modifier.height(8.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(VigilColors.Surface2)
        ) {
            Box(
                Modifier
                    .fillMaxWidth(snapshot.grantedCount / PermissionSnapshot.TOTAL.toFloat())
                    .height(6.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(Brush.horizontalGradient(listOf(VigilColors.Primary, VigilColors.Accent)))
            )
        }

        Spacer(Modifier.height(18.dp))
        VigilCard(Modifier.fillMaxWidth()) {
            Column {
                PermissionRow(
                    title = "مدير الجهاز",
                    subtitle = "يمنع إلغاء التثبيت ويقفل التليفون",
                    granted = snapshot.deviceAdmin,
                    icon = Icons.Filled.Lock,
                ) { context.startActivity(requestDeviceAdminIntent(context)) }
                Divider()
                PermissionRow(
                    title = "الموقع دايماً",
                    subtitle = "يشتغل والتليفون مقفول وفي جيبك",
                    granted = snapshot.backgroundLocation,
                    icon = Icons.Filled.LocationOn,
                ) {
                    if (hasFineLocation(context) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        // Android 11+ only grants background location from the app settings page.
                        context.startActivity(appDetailsIntent(context))
                    } else {
                        locationLauncher.launch(
                            arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION,
                            )
                        )
                    }
                }
                Divider()
                PermissionRow(
                    title = "الرسائل",
                    subtitle = "أوامر بالرسائل لما مفيش إنترنت",
                    granted = snapshot.sms,
                    icon = Icons.Filled.Send,
                ) {
                    smsLauncher.launch(
                        arrayOf(
                            Manifest.permission.RECEIVE_SMS,
                            Manifest.permission.SEND_SMS,
                        )
                    )
                }
                Divider()
                PermissionRow(
                    title = "بيانات الشريحة",
                    subtitle = "يعرف لو الشريحة اتغيرت ويبعت تنبيه",
                    granted = snapshot.phoneState,
                    icon = Icons.Filled.Phone,
                ) {
                    smsLauncher.launch(arrayOf(Manifest.permission.READ_PHONE_STATE))
                }
                Divider()
                PermissionRow(
                    title = "استثناء البطارية",
                    subtitle = "يمنع النظام إنه يوقفه في الخلفية",
                    granted = snapshot.batteryExempt,
                    icon = Icons.Filled.CheckCircle,
                ) { context.startActivity(batterySettingsIntent(context)) }
                Divider()
                PermissionRow(
                    title = "صلاحية عدم الإزعاج",
                    subtitle = "يرن بأعلى صوت والتليفون صامت",
                    granted = snapshot.notificationPolicy,
                    icon = Icons.Filled.Notifications,
                ) { context.startActivity(notificationPolicyIntent(context)) }
            }
        }

        Spacer(Modifier.height(20.dp))
        PrimaryButton(
            text = if (snapshot.complete) "ابدأ الحماية" else "لسه ${PermissionSnapshot.TOTAL - snapshot.grantedCount} صلاحيات",
            enabled = snapshot.complete,
            onClick = onDone,
        )
        Spacer(Modifier.height(14.dp))
        Text(
            "بعد الإعداد التطبيق بيختفي من الشاشة، وبتفتحه بكود سري من لوحة الاتصال.",
            color = VigilColors.TextTertiary,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(28.dp))
    }
}

@Composable
private fun PermissionRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    val tone = if (granted) VigilColors.Ok else VigilColors.Warn
    Row(
        Modifier
            .fillMaxWidth()
            .clickableNoRipple(onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTile(icon, tone, tone.copy(alpha = 0.12f), 40)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = VigilColors.Text, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, color = VigilColors.TextTertiary, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.width(8.dp))
        StatusChip(if (granted) "تم" else "مطلوب", tone)
    }
}
