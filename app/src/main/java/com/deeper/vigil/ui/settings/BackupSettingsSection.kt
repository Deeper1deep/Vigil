package com.deeper.vigil.ui.settings

import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.deeper.vigil.AppSession
import com.deeper.vigil.data.SettingsTransfer
import com.deeper.vigil.data.SettingsTransferException
import com.deeper.vigil.notify.UpdateChecker
import com.deeper.vigil.ui.PrimaryButton
import com.deeper.vigil.ui.SectionTitle
import com.deeper.vigil.ui.VigilCard
import com.deeper.vigil.ui.theme.VigilColors

/** النسخ الاحتياطي والتحديثات: encrypted export/import and the manual update check. */
@Composable
fun BackupSettingsSection(
    form: SettingsForm,
    onImported: () -> Unit,
) {
    val context = LocalContext.current
    var exportPass by remember { mutableStateOf("") }
    var exportPassConfirm by remember { mutableStateOf("") }
    var importPass by remember { mutableStateOf("") }
    var transferStatus by remember { mutableStateOf("") }
    var transferBusy by remember { mutableStateOf(false) }
    var updateStatus by remember { mutableStateOf("") }
    var updateBusy by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) {
            transferStatus = "اتلغى التصدير، مفيش ملف اتعمل."
        } else if (!transferBusy) {
            val pass = exportPass
            transferBusy = true
            transferStatus = "جاري تشفير الإعدادات وكتابة الملف…"
            Thread({
                val result = runCatching {
                    val envelope = SettingsTransfer.exportEnvelope(context, pass)
                    val output = context.contentResolver.openOutputStream(uri, "wt")
                        ?: throw SettingsTransferException("مش قادر أكتب في المكان اللي اخترته.")
                    output.use { it.write(envelope.toByteArray(Charsets.UTF_8)) }
                    "اتصدّرت الإعدادات مشفرة. احفظ كلمة السر، من غيرها الملف ملوش لازمة."
                }
                Handler(Looper.getMainLooper()).post {
                    transferBusy = false
                    result.onSuccess { message ->
                        transferStatus = message
                        exportPass = ""
                        exportPassConfirm = ""
                    }.onFailure { error ->
                        transferStatus = (error as? SettingsTransferException)?.message
                            ?: "تعذر التصدير: ${error.message ?: "خطأ غير معروف"}"
                    }
                }
            }, "vigil-settings-export").start()
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null && !transferBusy) {
            val pass = importPass
            transferBusy = true
            transferStatus = "جاري فك تشفير الملف والتحقق منه…"
            Thread({
                val result = runCatching {
                    val input = context.contentResolver.openInputStream(uri)
                        ?: throw SettingsTransferException("مش قادر أفتح الملف اللي اخترته.")
                    val text = input.use { stream ->
                        val collected = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) {
                            val read = stream.read(buffer)
                            if (read < 0) break
                            collected.write(buffer, 0, read)
                            if (collected.size() > 1_000_000) {
                                throw SettingsTransferException(
                                    "الملف كبير زيادة عن اللزوم، مش ملف إعدادات Vigil."
                                )
                            }
                        }
                        String(collected.toByteArray(), Charsets.UTF_8)
                    }
                    SettingsTransfer.importEnvelope(context, text, pass)
                }
                Handler(Looper.getMainLooper()).post {
                    transferBusy = false
                    result.onSuccess { report ->
                        transferStatus = report.summaryArabic()
                        importPass = ""
                        form.dirty = false
                        onImported()
                    }.onFailure { error ->
                        transferStatus = (error as? SettingsTransferException)?.message
                            ?: "تعذر الاستيراد: ${error.message ?: "خطأ غير معروف"}"
                    }
                }
            }, "vigil-settings-import").start()
        }
    }

    VigilCard(Modifier.fillMaxWidth()) {
        Column {
            SectionTitle("نسخة الإعدادات", "مشفّرة")
            Spacer(Modifier.height(6.dp))
            Text(
                "تصدير الإعدادات وجهات الاتصال الموثوقة في ملف مشفر بكلمة سر من اختيارك " +
                    "(تشفير AES-256). الملف بيضم توكن تيليجرام وكلمة سر الإيميل وأكواد القفل " +
                    "والمسح في صورة مشفرة بس، ومفيش أي نسخة مكشوفة بتتكتب. " +
                    "مش بيتصدّر: " + SettingsTransfer.EXCLUDED_ARABIC.joinToString("؛ ") + ".",
                color = VigilColors.TextTertiary,
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = exportPass,
                onValueChange = { exportPass = it },
                label = { Text("كلمة سر التصدير (8 حروف على الأقل)") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = exportPassConfirm,
                onValueChange = { exportPassConfirm = it },
                label = { Text("تأكيد كلمة سر التصدير") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            PrimaryButton(text = "تصدير الإعدادات", onClick = {
                when {
                    transferBusy -> Unit
                    exportPass.length < SettingsTransfer.MIN_PASSPHRASE_LENGTH ->
                        transferStatus = "كلمة سر التصدير لازم تكون 8 حروف على الأقل."
                    exportPass != exportPassConfirm ->
                        transferStatus = "كلمة السر وتأكيدها مش زي بعض."
                    else -> {
                        AppSession.beginExternalFlow()
                        exportLauncher.launch("vigil-settings-encrypted.json")
                    }
                }
            })
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = importPass,
                onValueChange = { importPass = it },
                label = { Text("كلمة سر ملف الاستيراد") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            PrimaryButton(text = "استيراد الإعدادات", onClick = {
                when {
                    transferBusy -> Unit
                    importPass.isEmpty() ->
                        transferStatus = "اكتب كلمة سر الاستيراد الأول."
                    else -> {
                        AppSession.beginExternalFlow()
                        importLauncher.launch(arrayOf("*/*"))
                    }
                }
            })
            if (transferStatus.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    transferStatus,
                    color = VigilColors.TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }

    Spacer(Modifier.height(12.dp))
    VigilCard(Modifier.fillMaxWidth()) {
        Column {
            SectionTitle("التحديثات", "فحص يدوي")
            Spacer(Modifier.height(6.dp))
            Text(
                "فحص يدوي بس: بيقارن إصدارك بآخر إصدار منشور على GitHub، " +
                    "ومفيش تنزيل تلقائي.",
                color = VigilColors.TextTertiary,
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(8.dp))
            PrimaryButton(
                text = if (updateBusy) "جاري الفحص…" else "فحص التحديثات",
                enabled = !updateBusy,
                onClick = {
                    if (!updateBusy) {
                        updateBusy = true
                        updateStatus = ""
                        Thread({
                            val result = UpdateChecker.checkNow(context)
                            Handler(Looper.getMainLooper()).post {
                                updateStatus = result
                                updateBusy = false
                            }
                        }, "vigil-update-check").start()
                    }
                },
            )
            if (updateStatus.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    updateStatus,
                    color = VigilColors.TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
