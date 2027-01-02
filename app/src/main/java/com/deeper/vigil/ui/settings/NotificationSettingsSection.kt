package com.deeper.vigil.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.deeper.vigil.data.VigilSettings
import com.deeper.vigil.security.hasSms
import com.deeper.vigil.ui.Divider
import com.deeper.vigil.ui.GhostButton
import com.deeper.vigil.ui.PrimaryButton
import com.deeper.vigil.ui.SectionTitle
import com.deeper.vigil.ui.VigilCard
import com.deeper.vigil.ui.theme.VigilColors

/** التنبيهات: Telegram, e-mail, charger alerts, SMS commands and SMS fallback alerts. */
@Composable
fun NotificationSettingsSection(form: SettingsForm) {
    val context = LocalContext.current
    val settings = remember { VigilSettings(context) }
    var smsReady by remember { mutableStateOf(hasSms(context)) }
    var hasSmsSecret by remember { mutableStateOf(settings.hasSmsSecret) }
    val smsSecureReady = settings.secureStorageAvailable
    var showRotateConfirm by remember { mutableStateOf(false) }
    var shownSecret by remember { mutableStateOf("") }
    var secretNote by remember { mutableStateOf("") }
    val smsPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { smsReady = hasSms(context) }

    VigilCard(Modifier.fillMaxWidth()) {
        Column {
            SectionTitle("التنبيهات", "تيليجرام + الشاحن")
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = form.token,
                onValueChange = { form.token = it; form.markDirty() },
                label = { Text("توكن بوت التليجرام") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = form.ownerTelegramId,
                onValueChange = { value ->
                    form.ownerTelegramId = value.filter { ch -> ch in '0'..'9' }.take(20)
                    form.markDirty()
                },
                label = { Text("Telegram ID الخاص بي (أرقام فقط)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                supportingText = {
                    Text(
                        "أدخل Chat ID الرقمي (حتى 20 رقمًا)، وليس @username. لا يتم ربط أول شخص يرسل للبوت تلقائيًا.",
                        color = VigilColors.TextTertiary,
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(14.dp))
            Divider()
            Spacer(Modifier.height(14.dp))
            SectionTitle("تنبيه الشاحن", if (form.chargerAlerts) "شغال" else "مقفول")
            Spacer(Modifier.height(6.dp))
            Text(
                "يبعت تنبيه لما حالة الشاحن تتغير (يتوصل أو يتفصل).",
                color = VigilColors.TextTertiary,
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(8.dp))
            GhostButton(if (form.chargerAlerts) "إيقاف تنبيه الشاحن" else "تفعيل تنبيه الشاحن") {
                val wanted = !form.chargerAlerts
                form.chargerAlerts = wanted
                settings.chargerAlerts = wanted
            }
        }
    }

    Spacer(Modifier.height(12.dp))
    VigilCard(Modifier.fillMaxWidth()) {
        Column {
            SectionTitle("الإيميل")
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = form.alertEmail,
                onValueChange = { form.alertEmail = it; form.markDirty() },
                label = { Text("إيميل التنبيهات (المستقبل)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = form.smtpUser,
                onValueChange = { form.smtpUser = it; form.markDirty() },
                label = { Text("إيميل الإرسال (Gmail)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = form.smtpPassword,
                onValueChange = { form.smtpPassword = it; form.markDirty() },
                label = {
                    Text(
                        if (form.hasSmtpPassword) "كلمة سر التطبيق (متخزنة — سيبها فاضية لو مش عايز تغيّرها)"
                        else "كلمة سر التطبيق من جوجل"
                    )
                },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    Spacer(Modifier.height(12.dp))
    VigilCard(Modifier.fillMaxWidth()) {
        Column {
            SectionTitle("أوامر الرسائل", if (smsReady && smsSecureReady) "شغالة" else "متوقفة")
            Spacer(Modifier.height(6.dp))
            Text(
                when {
                    !smsSecureReady ->
                        "أوامر الرسائل متوقفة لأن التخزين المشفر غير متاح. لن يتم استخدام سر غير محمي."
                    !hasSmsSecret ->
                        "لسه مفيش سر لأوامر الرسائل. اضغط الزر تحت عشان يتعمل سر ويظهرلك مرة واحدة بس."
                    smsReady ->
                        "لو مفيش إنترنت خالص، ابعت رسالة من رقمك بالشكل دا:\n vigil <السر> lock\nالسر مش بيظهر هنا تاني حفاظًا عليه؛ لو نسيته غيّره من الزر تحت."
                    else ->
                        "صلاحية الرسائل مش ممنوحة، فالرسائل مش هتوصل. اسمح بيها من الزر تحت."
                },
                color = VigilColors.TextSecondary,
                style = MaterialTheme.typography.bodySmall,
            )
            if (!smsReady && smsSecureReady) {
                Spacer(Modifier.height(8.dp))
                GhostButton("اسمح بصلاحية الرسائل") {
                    smsPermissionLauncher.launch(
                        arrayOf(
                            android.Manifest.permission.RECEIVE_SMS,
                            android.Manifest.permission.SEND_SMS,
                        )
                    )
                }
            }
            if (smsSecureReady) {
                Spacer(Modifier.height(8.dp))
                GhostButton(if (hasSmsSecret) "تغيير سر أوامر SMS" else "تعيين سر أوامر SMS") {
                    showRotateConfirm = true
                }
            }
            if (secretNote.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text(secretNote, color = VigilColors.TextSecondary, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(14.dp))
            Divider()
            Spacer(Modifier.height(14.dp))
            SectionTitle(
                "تنبيهات SMS عند انقطاع النت",
                if (form.smsAlerts && smsReady) "شغالة" else "متوقفة",
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "لو تنبيه حرج (اقتحام، تغيير شريحة، إيقاف الحماية، مسح، وضع ميت) ماوصلش تليجرام ولا إيميل عشان النت مقطوع، " +
                    "هيتبعت SMS لرقمك ولأرقام الأشخاص الموثوقين، بحد أقصى 5 رسائل في اليوم. " +
                    if (smsReady) "" else "محتاجة صلاحية إرسال الرسائل الأول.",
                color = VigilColors.TextTertiary,
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(8.dp))
            GhostButton(if (form.smsAlerts) "إيقاف تنبيهات SMS" else "تفعيل تنبيهات SMS") {
                val wanted = !form.smsAlerts
                form.smsAlerts = wanted
                settings.smsAlertsEnabled = wanted
                if (wanted && !smsReady) {
                    smsPermissionLauncher.launch(
                        arrayOf(
                            android.Manifest.permission.RECEIVE_SMS,
                            android.Manifest.permission.SEND_SMS,
                        )
                    )
                }
            }
        }
    }

    if (showRotateConfirm) {
        AlertDialog(
            onDismissRequest = { showRotateConfirm = false },
            containerColor = VigilColors.Surface1,
            titleContentColor = VigilColors.Text,
            textContentColor = VigilColors.TextSecondary,
            title = { Text(if (hasSmsSecret) "تغيير سر أوامر SMS؟" else "تعيين سر أوامر SMS؟") },
            text = {
                Text(
                    if (hasSmsSecret) {
                        "السر القديم هيوقف فورًا، وأي رسالة بيه هتترفض. السر الجديد هيظهر مرة واحدة بس، احفظه في مكان آمن."
                    } else {
                        "هيتعمل سر جديد لأوامر الرسائل ويظهر مرة واحدة بس. احفظه في مكان آمن."
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showRotateConfirm = false
                    val fresh = settings.rotateSmsSecret()
                    if (fresh == null) {
                        secretNote = "تعذر تغيير السر لأن التخزين المشفر غير متاح. السر القديم لسه شغال."
                    } else {
                        hasSmsSecret = true
                        shownSecret = fresh
                        secretNote = ""
                    }
                }) { Text("تمام، غيّر") }
            },
            dismissButton = {
                TextButton(onClick = { showRotateConfirm = false }) { Text("إلغاء") }
            },
        )
    }
    if (shownSecret.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { shownSecret = "" },
            containerColor = VigilColors.Surface1,
            titleContentColor = VigilColors.Text,
            textContentColor = VigilColors.TextSecondary,
            title = { Text("سر أوامر SMS الجديد") },
            text = {
                Column {
                    Text("دا هيظهر مرة واحدة بس ومش هيتعرض تاني:")
                    Spacer(Modifier.height(10.dp))
                    Text(shownSecret, style = MaterialTheme.typography.titleMedium, color = VigilColors.Text)
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "ابعت من رقمك: vigil $shownSecret lock",
                        style = MaterialTheme.typography.bodySmall,
                        color = VigilColors.TextSecondary,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                    clipboard?.setPrimaryClip(
                        android.content.ClipData.newPlainText("Vigil SMS secret", shownSecret)
                    )
                    secretNote = "اتنسخ السر. احفظه في مكان آمن وامسحه من الحافظة بعدها."
                    shownSecret = ""
                }) { Text("نسخ") }
            },
            dismissButton = {
                TextButton(onClick = { shownSecret = "" }) { Text("حفظته") }
            },
        )
    }
}
