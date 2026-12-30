package com.deeper.vigil.ui

import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.deeper.vigil.data.EventLog
import com.deeper.vigil.evidence.EvidenceDelivery
import com.deeper.vigil.evidence.EvidenceStore
import com.deeper.vigil.ui.theme.VigilColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Everything that happened on the phone, newest first, with who caused it. */
@Composable
fun LogScreen() {
    val context = LocalContext.current
    var refreshToken by remember { mutableIntStateOf(0) }
    val logRead = remember(context, refreshToken) { runCatching { EventLog(context).list() } }
    val entries = logRead.getOrDefault(emptyList())
    val logError = logRead.exceptionOrNull()?.message
    var evidenceBusy by remember { mutableStateOf(false) }
    var evidenceStatus by remember { mutableStateOf("") }
    // Evidence that permanently failed on some destination and is still
    // waiting on-device; recomputed whenever the log refreshes or a retry
    // finishes (evidenceStatus changes) so the retry button tracks reality.
    val permanentlyFailedCount = remember(context, refreshToken, evidenceStatus) {
        runCatching {
            EvidenceStore(context).list().count { record ->
                !record.quarantined &&
                    record.state != com.deeper.vigil.evidence.EvidenceDeliveryState.DELIVERED &&
                    record.permanentlyFailedTargets.isNotEmpty()
            }
        }.getOrDefault(0)
    }
    // H7 quarantine: damaged records that will never be retried.
    val quarantinedCount = remember(context, refreshToken, evidenceStatus) {
        runCatching { EvidenceStore.quarantinedCount(context) }.getOrDefault(0)
    }

    val evidencePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null && !evidenceBusy) {
            evidenceBusy = true
            Thread({
                val message = runCatching {
                    val record = EvidenceStore(context).importFromUri(
                        uri = uri,
                        eventId = "manual-${System.currentTimeMillis()}",
                        source = "owner_picker",
                    )
                    val result = EvidenceDelivery.deliverPending(context)
                    com.deeper.vigil.evidence.EvidenceDeliveryScheduler.enqueueNow(context)
                    val currentRecord = EvidenceStore(context).list().firstOrNull { it.id == record.id }
                    if (currentRecord?.state == com.deeper.vigil.evidence.EvidenceDeliveryState.DELIVERED) {
                        "اتحفظ الملف واترسل على قنوات الإرسال المفعّلة."
                    } else {
                        val reason = currentRecord?.lastError?.takeIf { it.isNotBlank() }
                            ?: result.message
                            ?: "الإرسال لسه ما اكتملش، والملف هيفضل في قائمة الانتظار."
                        "اتحفظ الملف بأمان على الجهاز. $reason"
                    }
                }.getOrElse { "تعذر حفظ الملف: ${it.message ?: "خطأ غير معروف"}" }
                Handler(Looper.getMainLooper()).post {
                    evidenceStatus = message
                    evidenceBusy = false
                }
            }, "vigil-evidence-import").start()
        }
    }

    val dayFormat = SimpleDateFormat("d MMM", Locale.getDefault())
    val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(
                "السجل",
                color = VigilColors.Text,
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.weight(1f),
            )
            Button(onClick = { refreshToken++ }) { Text("تحديث") }
            Spacer(Modifier.width(8.dp))
            StatusChip("${entries.size} حدث", VigilColors.TextSecondary, filled = false)
        }
        Spacer(Modifier.height(14.dp))
        if (logError != null) {
            VigilCard(Modifier.fillMaxWidth()) {
                Column {
                    Text("السجل غير متاح", color = VigilColors.Warn, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "تم اكتشاف مشكلة في بيانات السجل. حفاظًا على الأدلة، لم يتم اعتبار السجل فارغًا أو استبداله تلقائيًا. ${logError}",
                        color = VigilColors.TextTertiary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
        }

        VigilCard(Modifier.fillMaxWidth()) {
            Column {
                Text("الأدلة", color = VigilColors.Text, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    "اختار صورة أو فيديو أو ملف صوتي من منتقي Android. Vigil هيحفظ نسخة خاصة داخل التطبيق ويحاول إرسالها إلى شات المالك على Telegram. دي إضافة يدوية، مش تصوير تلقائي من شاشة القفل.",
                    color = VigilColors.TextTertiary,
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = {
                        evidencePicker.launch(
                            arrayOf("image/jpeg", "image/png", "image/webp", "video/mp4", "audio/mp4", "audio/3gpp")
                        )
                    },
                    enabled = !evidenceBusy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (evidenceBusy) "جاري حفظ وإرسال الدليل…" else "اختيار دليل وإرساله")
                }
                if (evidenceStatus.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(evidenceStatus, color = VigilColors.TextSecondary, style = MaterialTheme.typography.bodySmall)
                }
                if (permanentlyFailedCount > 0) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "عدد الأدلة اللي فشل إرسالها بشكل نهائي ومحفوظة على الجهاز: $permanentlyFailedCount. " +
                            "بعد ما تراجع إعدادات Telegram والإيميل، تقدر تعيد إرسالها من هنا.",
                        color = VigilColors.Warn,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = {
                            if (!evidenceBusy) {
                                evidenceBusy = true
                                Thread({
                                    val message = runCatching {
                                        val store = EvidenceStore(context)
                                        store.clearPermanentlyFailed()
                                        val result = EvidenceDelivery.deliverPending(context)
                                        com.deeper.vigil.evidence.EvidenceDeliveryScheduler
                                            .enqueueNow(context)
                                        val remaining = store.list().count { record ->
                                            !record.quarantined &&
                                                record.state !=
                                                com.deeper.vigil.evidence.EvidenceDeliveryState.DELIVERED &&
                                                record.permanentlyFailedTargets.isNotEmpty()
                                        }
                                        when {
                                            remaining > 0 ->
                                                "لسه فيه $remaining دليل فشل إرساله بشكل نهائي. " +
                                                    "راجع إعدادات Telegram والإيميل وحاول تاني."
                                            result.failed > 0 ->
                                                "الأدلة رجعت لقائمة الانتظار، وهيتعاد إرسالها تلقائيًا " +
                                                    "لما الشبكة ترجع."
                                            else -> "تمت إعادة إرسال الأدلة الفاشلة."
                                        }
                                    }.getOrElse {
                                        "تعذرت إعادة إرسال الأدلة: ${it.message ?: "خطأ غير معروف"}"
                                    }
                                    Handler(Looper.getMainLooper()).post {
                                        evidenceStatus = message
                                        evidenceBusy = false
                                        refreshToken++
                                    }
                                }, "vigil-evidence-retry").start()
                            }
                        },
                        enabled = !evidenceBusy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("إعادة إرسال الأدلة الفاشلة")
                    }
                }
                if (quarantinedCount > 0) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "أدلة محجورة: $quarantinedCount. دي ملفات تالفة فشل فك تشفيرها، " +
                            "فمش هيتعاد إرسالها ومش بتعطّل باقي الأدلة. " +
                            "لو مش محتاجها، امسحها من هنا.",
                        color = VigilColors.Warn,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = {
                            if (!evidenceBusy) {
                                evidenceBusy = true
                                Thread({
                                    val message = runCatching {
                                        val deleted = EvidenceStore.deleteQuarantined(context)
                                        "اتمسح $deleted دليل محجور."
                                    }.getOrElse {
                                        "تعذر مسح الأدلة المحجورة: ${it.message ?: "خطأ غير معروف"}"
                                    }
                                    Handler(Looper.getMainLooper()).post {
                                        evidenceStatus = message
                                        evidenceBusy = false
                                        refreshToken++
                                    }
                                }, "vigil-evidence-quarantine-delete").start()
                            }
                        },
                        enabled = !evidenceBusy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("مسح الأدلة المحجورة")
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        if (entries.isEmpty()) {
            VigilCard(Modifier.fillMaxWidth()) {
                Column {
                    Text("لسه مفيش حاجة", color = VigilColors.Text, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "أي محاولة فتح، تغيير شريحة، أو أمر من التليجرام هيظهر هنا بوقته ومين عمله.",
                        color = VigilColors.TextTertiary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        } else {
            VigilCard(Modifier.fillMaxWidth()) {
                Column {
                    entries.forEachIndexed { index, entry ->
                        if (index > 0) Divider()
                        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(entry.title, color = VigilColors.Text, style = MaterialTheme.typography.titleMedium)
                                if (entry.detail.isNotEmpty()) {
                                    Text(entry.detail, color = VigilColors.TextTertiary, style = MaterialTheme.typography.bodySmall)
                                }
                                Text(
                                    entry.actor,
                                    color = VigilColors.TextTertiary,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Normal,
                                )
                            }
                            Column {
                                Text(
                                    timeFormat.format(Date(entry.at)),
                                    color = VigilColors.TextSecondary,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                Text(
                                    dayFormat.format(Date(entry.at)),
                                    color = VigilColors.TextTertiary,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(90.dp))
    }
}
