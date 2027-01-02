package com.deeper.vigil.ui

import android.Manifest
import android.app.Activity
import androidx.core.app.ActivityCompat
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.deeper.vigil.data.VigilSettings
import com.deeper.vigil.security.PermissionSnapshot
import com.deeper.vigil.security.requestDeviceAdminIntent
import com.deeper.vigil.startFlowActivity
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
    val settings = remember { VigilSettings(context) }
    var smsRestricted by remember { mutableStateOf(settings.smsRestricted) }
    var phoneRestricted by remember { mutableStateOf(settings.phoneStateRestricted) }

    fun permanentDenial(permission: String): Boolean {
        val activity = context as? Activity ?: return false
        return !ActivityCompat.shouldShowRequestPermissionRationale(activity, permission)
    }

    val smsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val denied = result.any { (_, granted) -> !granted }
        if (denied && permanentDenial(Manifest.permission.RECEIVE_SMS)) {
            // Android 13+ blocks SMS for apps installed outside a store until the owner allows
            // restricted settings. There is no dialog left to show, so say what to do instead.
            settings.smsRestricted = true
            smsRestricted = true
        }
        onRefresh()
    }
    val phoneLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val denied = result.any { (_, granted) -> !granted }
        if (denied && permanentDenial(Manifest.permission.READ_PHONE_STATE)) {
            settings.phoneStateRestricted = true
            phoneRestricted = true
        }
        onRefresh()
    }
    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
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
                    subtitle = "يقفل التليفون ويمسحه عن بُعد، وينبّهك لو اتوقف",
                    granted = snapshot.deviceAdmin,
                    icon = Icons.Filled.Lock,
                ) { startFlowActivity(context, requestDeviceAdminIntent(context)) }
                Divider()
                PermissionRow(
                    title = "الموقع دايماً",
                    subtitle = "يشتغل والتليفون مقفول وفي جيبك",
                    granted = snapshot.backgroundLocation,
                    icon = Icons.Filled.LocationOn,
                ) {
                    if (hasFineLocation(context) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        // Android 11+ only grants background location from the app settings page.
                        startFlowActivity(context, appDetailsIntent(context))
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
                    title = "الإشعارات",
                    subtitle = "من غيرها الخدمة بتتقفل والأوامر مش بتوصل",
                    granted = snapshot.notifications,
                    icon = Icons.Filled.Notifications,
                ) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        startFlowActivity(context, appDetailsIntent(context))
                    }
                }
                Divider()
                PermissionRow(
                    title = "الرسائل",
                    subtitle = if (smsRestricted) {
                        "أندرويد قافلها لتطبيق مش من المتجر. اضغط هنا واختار «السماح بالإعدادات المقيدة» من قائمة التطبيق، وبعدها ارجع فعّلها."
                    } else {
                        "أوامر بالرسائل لما مفيش إنترنت"
                    },
                    granted = snapshot.sms,
                    icon = Icons.Filled.Send,
                ) {
                    if (smsRestricted) {
                        startFlowActivity(context, appDetailsIntent(context))
                    } else {
                        smsLauncher.launch(
                            arrayOf(
                                Manifest.permission.RECEIVE_SMS,
                                Manifest.permission.SEND_SMS,
                            )
                        )
                    }
                }
                Divider()
                PermissionRow(
                    title = "بيانات الشريحة",
                    subtitle = if (phoneRestricted) {
                        "اترفضت من النظام. اضغط هنا وافتح صلاحيات التطبيق من صفحته."
                    } else {
                        "يعرف لو الشريحة اتغيرت ويبعت تنبيه"
                    },
                    granted = snapshot.phoneState,
                    icon = Icons.Filled.Phone,
                ) {
                    if (phoneRestricted) {
                        startFlowActivity(context, appDetailsIntent(context))
                    } else {
                        phoneLauncher.launch(arrayOf(Manifest.permission.READ_PHONE_STATE))
                    }
                }
                Divider()
                PermissionRow(
                    title = "استثناء البطارية",
                    subtitle = "يفتح إعدادات تحسين البطارية؛ السماح بالعمل في الخلفية يظل خاضعًا لسياسة أندرويد والشركة المصنعة",
                    granted = snapshot.batteryExempt,
                    icon = Icons.Filled.CheckCircle,
                ) { startFlowActivity(context, batterySettingsIntent()) }
                Divider()
                PermissionRow(
                    title = "صلاحية عدم الإزعاج",
                    subtitle = "يرن بأعلى صوت والتليفون صامت",
                    granted = snapshot.notificationPolicy,
                    icon = Icons.Filled.Notifications,
                ) { startFlowActivity(context, notificationPolicyIntent(context)) }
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
