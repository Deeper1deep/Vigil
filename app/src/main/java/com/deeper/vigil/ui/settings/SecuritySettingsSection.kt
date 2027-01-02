package com.deeper.vigil.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.deeper.vigil.security.LauncherControl
import com.deeper.vigil.security.PermissionSnapshot
import com.deeper.vigil.security.requestDeviceAdminIntent
import com.deeper.vigil.startFlowActivity
import com.deeper.vigil.ui.Divider
import com.deeper.vigil.ui.GhostButton
import com.deeper.vigil.ui.SectionTitle
import com.deeper.vigil.ui.StatusChip
import com.deeper.vigil.ui.VigilCard
import com.deeper.vigil.ui.theme.VigilColors

/** الحماية والقفل: lock code, wipe code, owner details, device admin and launcher icon. */
@Composable
fun SecuritySettingsSection(
    form: SettingsForm,
    snapshot: PermissionSnapshot,
    onOpenSetup: () -> Unit,
) {
    val context = LocalContext.current
    var iconNote by remember { mutableStateOf("") }

    VigilCard(Modifier.fillMaxWidth()) {
        Column {
            SectionTitle("الحماية والقفل", "الكود وبيانات المالك")
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = form.lockCode,
                onValueChange = { value ->
                    form.lockCode = value.filter { it.isDigit() }.take(8)
                    form.markDirty()
                },
                label = {
                    Text(
                        if (form.hasCode) "كود جديد (سيبه فاضي لو مش عايز تغيّره)"
                        else "كود القفل"
                    )
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                visualTransformation = PasswordVisualTransformation(),
                supportingText = {
                    Text(
                        "من 4 لـ 8 أرقام — بلاش متسلسل أو مكرر زي 1234 أو 1111",
                        color = VigilColors.TextTertiary,
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = form.wipeCode,
                onValueChange = { value ->
                    form.wipeCode = value.filter { it.isDigit() }.take(8)
                    form.markDirty()
                },
                label = {
                    Text(
                        if (form.hasWipe) "كود المسح (متخزن — سيبه فاضي لو مش عايز تغيّره)"
                        else "كود المسح — كود تاني غير كود القفل"
                    )
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                visualTransformation = PasswordVisualTransformation(),
                supportingText = {
                    Text(
                        "المسح عن بعد بيطلب الكود دا، مش كود القفل — ولازم يكون مختلف عنه",
                        color = VigilColors.TextTertiary,
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(14.dp))
            Divider()
            Spacer(Modifier.height(14.dp))
            SectionTitle("بيانات صاحب التليفون")
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = form.phone,
                onValueChange = { form.phone = it; form.markDirty() },
                label = { Text("رقمك اللي هيظهر للسارق") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = form.reward,
                onValueChange = { form.reward = it; form.markDirty() },
                label = { Text("جملة المكافأة") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    Spacer(Modifier.height(12.dp))
    VigilCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("مدير الجهاز", color = VigilColors.Text, style = MaterialTheme.typography.titleMedium)
                Text(
                    if (snapshot.deviceAdmin) "مفعّل"
                    else "مش مفعّل — القفل والمسح عن بُعد مش هيشتغلوا. مدير الجهاز لا يمنع إلغاء التثبيت نهائيًا.",
                    color = if (snapshot.deviceAdmin) VigilColors.Ok else VigilColors.Warn,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Spacer(Modifier.width(8.dp))
            GhostButton(if (snapshot.deviceAdmin) "الإعداد" else "فعّل") {
                if (snapshot.deviceAdmin) {
                    onOpenSetup()
                } else {
                    startFlowActivity(context, requestDeviceAdminIntent(context))
                }
            }
        }
    }

    Spacer(Modifier.height(12.dp))
    VigilCard(Modifier.fillMaxWidth()) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionTitle(
                    "أيقونة التطبيق",
                    if (form.hidden) "مخفية" else "ظاهرة",
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                if (form.hidden) {
                    "الأيقونة مخفية. طريقة الرجوع: افتح لوحة الاتصال واكتب *#*#84445#*#*"
                } else {
                    "لو خفيت الأيقونة، مش هتكون موجودة في الشاشة. الرجوع: *#*#84445#*#*"
                },
                color = VigilColors.TextTertiary,
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                GhostButton(if (form.hidden) "إظهار الأيقونة" else "إخفاء الأيقونة") {
                    val wanted = !form.hidden
                    val done = LauncherControl.setHidden(context, wanted)
                    if (done) {
                        form.hidden = wanted
                        iconNote = if (wanted) "اتخفت. الرجوع بالكود *#*#84445#*#*" else "رجعت ظاهرة"
                    } else {
                        iconNote = "لازم تحدد كود القفل الأول قبل ما تخفي الأيقونة."
                    }
                }
                Spacer(Modifier.width(8.dp))
                StatusChip(
                    if (form.hidden) "مخفية" else "ظاهرة",
                    if (form.hidden) VigilColors.Warn else VigilColors.Ok,
                )
            }
            if (iconNote.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text(iconNote, color = VigilColors.TextSecondary, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
