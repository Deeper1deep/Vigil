package com.deeper.vigil.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.rememberCoroutineScope
import com.deeper.vigil.evidence.EvidenceDeliveryScheduler
import com.deeper.vigil.evidence.EvidenceStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import com.deeper.vigil.net.BotStatus
import com.deeper.vigil.net.BotState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.deeper.vigil.data.BackupTarget
import com.deeper.vigil.data.ContactChannel
import com.deeper.vigil.data.EventLog
import com.deeper.vigil.data.TrustedContact
import com.deeper.vigil.data.TrustedContacts
import com.deeper.vigil.data.VigilSettings
import com.deeper.vigil.location.LocationHistory
import com.deeper.vigil.location.LocationHistoryPolicy
import com.deeper.vigil.ui.theme.VigilColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class Command(val name: String, val description: String, val destructive: Boolean = false)

private val COMMANDS = listOf(
    Command("/lock", "قفل التليفون دلوقتي"),
    Command("/ring", "رن بأعلى صوت حتى لو صامت"),
    Command("/ring stop", "اقفل الرنة لو شغالة"),
    Command("/stop", "اقفل الرنة واكتم التنبيهات 30 دقيقة"),
    Command("/resume", "رجّع التنبيهات"),
    Command("/loc", "موقع مباشر 15 دقيقة"),
    Command("/loc now", "آخر موقع معروف، مع عمره"),
    Command("/loc stop", "اقفل الموقع المباشر"),
    Command("/net", "اختصارات وضع الطيران والبيانات"),
    Command("/status", "حالة الحماية والبطارية"),
    Command("/diag", "تشخيص كل الصلاحيات والخدمات"),
    Command("/dead", "الوضع الميت — شاشة سودة"),
    Command("/normal", "رجّع التليفون طبيعي"),
    Command("/wipe", "مسح كل حاجة على التليفون", destructive = true),
)

@Composable
fun ControlScreen() {
    val context = LocalContext.current
    val store = remember { TrustedContacts(context) }
    val log = remember { EventLog(context) }
    val settings = remember { VigilSettings(context) }

    val initialContacts = remember { runCatching { store.list() } }
    val initialRecent = remember { runCatching { log.list().take(3) } }
    var contacts by remember { mutableStateOf(initialContacts.getOrDefault(emptyList())) }
    var contactsError by remember {
        mutableStateOf(
            if (initialContacts.isFailure) "تعذر قراءة قائمة الأشخاص الموثوقين. حفاظًا على البيانات، لم يتم استبدالها تلقائيًا."
            else ""
        )
    }
    var recent by remember { mutableStateOf(initialRecent.getOrDefault(emptyList())) }
    var recentError by remember {
        mutableStateOf(
            if (initialRecent.isFailure) "تعذر قراءة سجل الأوامر. لم يتم اعتباره فارغًا أو استبداله."
            else ""
        )
    }
    var showAdd by remember { mutableStateOf(false) }
    var backup by remember { mutableStateOf(settings.backupTarget) }
    val evidenceStore = remember { EvidenceStore(context) }
    val evidenceScope = rememberCoroutineScope()
    val initialEvidence = remember { runCatching { evidenceStore.list() } }
    var evidenceItems by remember { mutableStateOf(initialEvidence.getOrDefault(emptyList())) }
    var evidenceMessage by remember { mutableStateOf("") }
    var evidenceError by remember {
        mutableStateOf(
            if (initialEvidence.isFailure) "تعذر قراءة سجل الأدلة. حفاظًا على الملفات، لم يتم اعتباره فارغًا أو استبداله." else ""
        )
    }
    val evidencePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            evidenceScope.launch {
                val imported = withContext(Dispatchers.IO) {
                    runCatching { evidenceStore.importFromUri(uri, "owner-${UUID.randomUUID()}", "owner_selected") }
                }
                imported.onSuccess {
                    evidenceItems = withContext(Dispatchers.IO) { evidenceStore.list() }
                    evidenceError = ""
                    evidenceMessage = "تم حفظ الملف مشفرًا داخل التطبيق، واتضاف لطابور الإرسال."
                    runCatching { EvidenceDeliveryScheduler.enqueueNow(context) }
                        .onFailure { evidenceError = "الملف محفوظ، لكن تعذر جدولة الإرسال التلقائي." }
                }.onFailure { error ->
                    evidenceMessage = ""
                    evidenceError = error.message?.take(180) ?: "تعذر استيراد الملف."
                }
            }
        }
    }
    val initialLocationHistory = remember { runCatching { LocationHistory.entries(context) } }
    var locationHistory by remember { mutableStateOf(initialLocationHistory.getOrDefault(emptyList())) }
    var locationHistoryError by remember {
        mutableStateOf(
            if (initialLocationHistory.isFailure) "تعذر قراءة سجل الموقع." else ""
        )
    }
    var showClearLocationHistory by remember { mutableStateOf(false) }
    var botState by remember { mutableStateOf(BotStatus.state(context)) }
    var botUsername by remember { mutableStateOf(settings.botUsername) }
    LaunchedEffect(Unit) {
        withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { BotStatus.check(context) } }
        botState = BotStatus.state(context)
        botUsername = settings.botUsername
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
    ) {
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "التحكم عن بعد",
                color = VigilColors.Text,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
            StatusChip(
                when (botState) {
                    BotState.READY -> "متصل"
                    BotState.NO_TOKEN -> "مفيش توكن"
                    BotState.NO_NETWORK -> "مفيش إنترنت"
                    BotState.REJECTED -> "التوكن مرفوض"
                    BotState.WAITING_FOR_OWNER -> "مستني ربط المالك"
                    BotState.UNKNOWN -> "بيتأكد…"
                },
                if (botState == BotState.READY) VigilColors.Ok else VigilColors.Warn,
            )
        }

        Spacer(Modifier.height(14.dp))
        VigilCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(Icons.Filled.Send, VigilColors.Accent, VigilColors.Accent.copy(alpha = 0.12f), 46)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("بوت التليجرام", color = VigilColors.Text, style = MaterialTheme.typography.titleMedium)
                    Text(
                        when (botState) {
                            BotState.NO_TOKEN -> "مفيش توكن محفوظ. حطه في الإعدادات."
                            BotState.NO_NETWORK -> "التوكن محفوظ، بس مفيش إنترنت دلوقتي."
                            BotState.REJECTED -> "تليجرام رفض التوكن. اتأكد إنك ناسخه كامل من BotFather."
                            BotState.WAITING_FOR_OWNER -> "التوكن شغال (@$botUsername). اكتب Telegram ID بتاعك في الإعدادات، وبعدها ابعت /start للبوت من شاتك الخاص."
                            BotState.READY -> "شغال (@$botUsername). الأوامر بتتقبل من شاتك الخاص بس."
                            BotState.UNKNOWN -> "لسه بيتأكد من التوكن…"
                        },
                        color = when (botState) {
                            BotState.READY -> VigilColors.Ok
                            BotState.REJECTED, BotState.NO_TOKEN -> VigilColors.Bad
                            else -> VigilColors.TextTertiary
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        VigilCard(Modifier.fillMaxWidth()) {
            Column {
                SectionTitle("الأوامر")
                Spacer(Modifier.height(6.dp))
                COMMANDS.forEachIndexed { index, command ->
                    if (index > 0) Divider()
                    CommandRow(command)
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        VigilCard(Modifier.fillMaxWidth()) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle("الأشخاص الموثوقين", "${contacts.size}")
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "الأشخاص الموثوقين بيستقبلوا التنبيهات بس: تليجرام أو إيميل، ورقم التليفون بيستقبل تنبيهات SMS الحرجة لو النت مقطوع. الأوامر منك انت بس.",
                    color = VigilColors.TextTertiary,
                    style = MaterialTheme.typography.bodySmall,
                )
                if (contactsError.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(contactsError, color = VigilColors.Warn, style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(10.dp))
                if (contacts.isEmpty() && contactsError.isEmpty()) {
                    Text(
                        "مفيش حد مضاف. انت لوحدك اللي بيوصلك كل حاجة.",
                        color = VigilColors.TextSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    contacts.forEach { contact ->
                        ContactRow(contact) {
                            runCatching {
                                store.remove(contact.value)
                                store.list()
                            }.onSuccess {
                                contacts = it
                                contactsError = ""
                            }.onFailure {
                                contactsError = "تعذر تحديث قائمة الأشخاص الموثوقين. لم يتم استبدال البيانات المخزنة."
                            }
                        }
                        Divider()
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(VigilColors.Surface2)
                        .clickableNoRipple { showAdd = true }
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, tint = VigilColors.Primary, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("إضافة شخص", color = VigilColors.Primary, style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        VigilCard(Modifier.fillMaxWidth()) {
            Column {
                SectionTitle("سجل الموقع", "${locationHistory.size}")
                Spacer(Modifier.height(4.dp))
                Text(
                    "آخر مواقع التليفون سجلها وهو بيجيب موقع لسبب تاني، محفوظة مشفرة على التليفون بس وبتتمسح لوحدها بعد 30 يوم.",
                    color = VigilColors.TextTertiary,
                    style = MaterialTheme.typography.bodySmall,
                )
                if (locationHistoryError.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(locationHistoryError, color = VigilColors.Warn, style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(10.dp))
                if (locationHistory.isEmpty() && locationHistoryError.isEmpty()) {
                    Text(
                        "مفيش مواقع متسجلة لسه. أول ما التليفون يجيب موقع، هيظهر هنا.",
                        color = VigilColors.TextSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    locationHistory.take(10).forEach { entry ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "https://maps.google.com/?q=${entry.latitude},${entry.longitude}",
                                    color = VigilColors.Text,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                Text(
                                    buildString {
                                        append(LocationHistoryPolicy.sourceLabel(entry.source))
                                        entry.accuracyMeters?.let { append(" — الدقة: ${it.toInt()} متر") }
                                    },
                                    color = VigilColors.TextTertiary,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            Text(
                                SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(entry.at)),
                                color = VigilColors.TextTertiary,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Divider()
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(VigilColors.Surface2)
                            .clickableNoRipple { showClearLocationHistory = true }
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Clear, contentDescription = null, tint = VigilColors.Bad, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("مسح سجل الموقع", color = VigilColors.Bad, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        VigilCard(Modifier.fillMaxWidth()) {
            Column {
                SectionTitle("الأدلة المحفوظة", "${evidenceItems.size}/100")
                Spacer(Modifier.height(6.dp))
                Text(
                    "اختار صورة أو فيديو أو ملف صوتي من جهازك. الملف بيتشفّر محليًا قبل إضافته لطابور الإرسال إلى وجهاتك المضبوطة.",
                    color = VigilColors.TextTertiary,
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(10.dp))
                PrimaryButton(
                    text = "اختيار صورة أو فيديو أو صوت",
                    onClick = { evidencePicker.launch(arrayOf("image/*", "video/*", "audio/*")) },
                )
                if (evidenceMessage.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(evidenceMessage, color = VigilColors.Ok, style = MaterialTheme.typography.bodySmall)
                }
                if (evidenceError.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(evidenceError, color = VigilColors.Warn, style = MaterialTheme.typography.bodySmall)
                }
                if (evidenceItems.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    evidenceItems.take(5).forEach { item ->
                        Divider()
                        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    when (item.mediaType) {
                                        com.deeper.vigil.evidence.EvidenceMediaType.IMAGE_JPEG,
                                        com.deeper.vigil.evidence.EvidenceMediaType.IMAGE_PNG,
                                        com.deeper.vigil.evidence.EvidenceMediaType.IMAGE_WEBP -> "صورة"
                                        com.deeper.vigil.evidence.EvidenceMediaType.VIDEO_MP4 -> "فيديو"
                                        else -> "ملف صوتي"
                                    },
                                    color = VigilColors.Text,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Text(
                                    when (item.state) {
                                        com.deeper.vigil.evidence.EvidenceDeliveryState.DELIVERED -> "تم الإرسال"
                                        com.deeper.vigil.evidence.EvidenceDeliveryState.FAILED_PERMANENT -> "تعذر الإرسال نهائيًا لإحدى الوجهات"
                                        com.deeper.vigil.evidence.EvidenceDeliveryState.FAILED -> "فشل مؤقت — ستتم إعادة المحاولة"
                                        com.deeper.vigil.evidence.EvidenceDeliveryState.PENDING -> "في انتظار الإرسال أو اكتمال الوجهات"
                                    },
                                    color = VigilColors.TextTertiary,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            TextButton(onClick = {
                                evidenceScope.launch {
                                    val deleted = withContext(Dispatchers.IO) { runCatching { evidenceStore.delete(item.id) } }
                                    deleted.onSuccess {
                                        evidenceItems = withContext(Dispatchers.IO) { evidenceStore.list() }
                                        evidenceError = ""
                                    }.onFailure { evidenceError = "تعذر حذف ملف الدليل بأمان." }
                                }
                            }) { Text("حذف", color = VigilColors.Bad) }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        VigilCard(Modifier.fillMaxWidth()) {
            Column {
                SectionTitle(
                    "نسخة الصور",
                    when (backup) {
                        BackupTarget.OFF -> "مقفولة"
                        BackupTarget.TELEGRAM -> "تليجرام"
                        BackupTarget.DRIVE -> "درايف"
                        BackupTarget.BOTH -> "الاتنين"
                    },
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "نسخة الصور لسه مش في النسخة دي، ومش هنعرض زرار من غير وظيفة وراه.",
                    color = VigilColors.TextTertiary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        VigilCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(Icons.Filled.Warning, VigilColors.Bad, VigilColors.Bad.copy(alpha = 0.12f), 38)
                Spacer(Modifier.width(12.dp))
                Text(
                    "أي حد مش في القائمة، البوت بيتجاهله تماماً ومش بيرد عليه.",
                    color = VigilColors.TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        VigilCard(Modifier.fillMaxWidth()) {
            Column {
                SectionTitle("آخر أوامر", "السجل كامل")
                Spacer(Modifier.height(8.dp))
                if (recentError.isNotEmpty()) {
                    Text(recentError, color = VigilColors.Warn, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(6.dp))
                }
                if (recent.isEmpty() && recentError.isEmpty()) {
                    Text(
                        "لسه مفيش أوامر. أول أمر هيظهر هنا بوقته ومين بعته.",
                        color = VigilColors.TextTertiary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    recent.forEach { entry ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(entry.title, color = VigilColors.Text, style = MaterialTheme.typography.bodyMedium)
                                Text(entry.actor, color = VigilColors.TextTertiary, style = MaterialTheme.typography.bodySmall)
                            }
                            Text(
                                SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(entry.at)),
                                color = VigilColors.TextTertiary,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(90.dp))
    }

    if (showClearLocationHistory) {
        AlertDialog(
            onDismissRequest = { showClearLocationHistory = false },
            containerColor = VigilColors.Surface1,
            titleContentColor = VigilColors.Text,
            textContentColor = VigilColors.TextSecondary,
            title = { Text("مسح سجل الموقع؟") },
            text = { Text("كل المواقع المتسجلة هتتمسح من التليفون، ومش هينفع ترجع.") },
            confirmButton = {
                TextButton(onClick = {
                    runCatching {
                        LocationHistory.clear(context)
                        LocationHistory.entries(context)
                    }.onSuccess {
                        locationHistory = it
                        locationHistoryError = ""
                    }.onFailure {
                        locationHistoryError = "تعذر مسح سجل الموقع."
                    }
                    showClearLocationHistory = false
                }) { Text("مسح", color = VigilColors.Bad) }
            },
            dismissButton = {
                TextButton(onClick = { showClearLocationHistory = false }) { Text("إلغاء") }
            },
        )
    }

    if (showAdd) {
        AddContactDialog(
            onDismiss = { showAdd = false },
            onAdd = { value, label ->
                runCatching {
                    val added = store.add(value, label) ?: error("بيانات جهة الاتصال غير صالحة")
                    val updatedContacts = store.list()
                    log.tryAdd(
                        com.deeper.vigil.data.LogEntry(
                            at = System.currentTimeMillis(),
                            title = "شخص موثوق اتضاف",
                            detail = added.value,
                            actor = "انت",
                        )
                    )
                    contacts = updatedContacts
                    runCatching { log.list().take(3) }
                        .onSuccess {
                            recent = it
                            recentError = ""
                        }
                        .onFailure {
                            recentError = "تعذر تحديث سجل الأوامر. بيانات السجل لم يتم استبدالها."
                        }
                    contactsError = ""
                    showAdd = false
                }.onFailure {
                    contactsError = "تعذر إضافة جهة الاتصال. تحقق من Telegram ID أو البريد الإلكتروني؛ وإذا كانت البيانات المخزنة تالفة فلن يتم استبدالها."
                }
            },
        )
    }
}

@Composable
private fun CommandRow(command: Command) {
    val tone = if (command.destructive) VigilColors.Bad else VigilColors.Primary
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .clip(RoundedCornerShape(9.dp))
                .background(VigilColors.Surface2)
                .padding(horizontal = 9.dp, vertical = 5.dp)
        ) {
            Text(
                command.name,
                color = tone,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.width(52.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(command.description, color = VigilColors.TextSecondary, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ContactRow(contact: TrustedContact, onRemove: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        IconTile(
            icon = if (contact.channel == ContactChannel.EMAIL) Icons.Filled.Email else Icons.Filled.Send,
            tint = if (contact.channel == ContactChannel.EMAIL) VigilColors.TextSecondary else VigilColors.Accent,
            background = VigilColors.Surface2,
            size = 36,
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(contact.label, color = VigilColors.Text, style = MaterialTheme.typography.titleMedium)
            Text(contact.value, color = VigilColors.TextTertiary, style = MaterialTheme.typography.bodySmall)
        }
        StatusChip(
            when (contact.channel) { ContactChannel.EMAIL -> "إيميل"; ContactChannel.PHONE -> "SMS"; ContactChannel.TELEGRAM -> "تيليجرام" },
            if (contact.channel == ContactChannel.EMAIL) VigilColors.TextSecondary else VigilColors.Ok,
        )
        Spacer(Modifier.width(8.dp))
        Box(Modifier.size(28.dp).clickableNoRipple(onRemove), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Clear, contentDescription = "حذف", tint = VigilColors.TextTertiary, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun AddContactDialog(onDismiss: () -> Unit, onAdd: (String, String) -> Unit) {
    var value by remember { mutableStateOf("") }
    var label by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = VigilColors.Surface1,
        titleContentColor = VigilColors.Text,
        textContentColor = VigilColors.TextSecondary,
        title = { Text("إضافة شخص موثوق") },
        text = {
            Column {
                Text(
                    "الشخص الموثوق بيستقبل التنبيهات بس: تليجرام أو إيميل أو رقم تليفون بكود الدولة (+20...) لتنبيهات SMS الحرجة. الأوامر بتتقبل منك انت بس.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    label = { Text("Telegram ID أو إيميل أو رقم +كود الدولة") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("الاسم") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onAdd(value, label) }, enabled = value.isNotBlank()) { Text("إضافة") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("إلغاء") }
        },
    )
}

@Composable
private fun OptionChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val tone = if (selected) VigilColors.Primary else VigilColors.TextSecondary
    Box(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) VigilColors.Primary.copy(alpha = 0.14f) else VigilColors.Surface2)
            .clickableNoRipple(onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp)
    ) {
        Text(label, color = tone, style = MaterialTheme.typography.labelSmall)
    }
}
