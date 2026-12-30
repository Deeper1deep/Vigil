package com.deeper.vigil.ui

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import com.deeper.vigil.data.ServiceMode
import com.deeper.vigil.data.SettingsTransfer
import com.deeper.vigil.data.SettingsTransferException
import com.deeper.vigil.notify.UpdateChecker
import com.deeper.vigil.data.VigilSettings
import com.deeper.vigil.data.TrustedContacts
import com.deeper.vigil.security.CodePolicy
import com.deeper.vigil.security.PermissionSnapshot
import com.deeper.vigil.security.Diagnostics
import com.deeper.vigil.security.LauncherControl
import com.deeper.vigil.security.hasSms
import com.deeper.vigil.security.SecretHash
import com.deeper.vigil.security.requestDeviceAdminIntent
import com.deeper.vigil.service.VigilService
import com.deeper.vigil.ui.theme.VigilColors

@Composable
private fun modeLabel(mode: ServiceMode): String = when (mode) {
    ServiceMode.SILENT -> "خلفية بدون إشعار (غير مضمونة)"
    ServiceMode.VISIBLE -> "ظاهر"
    ServiceMode.SCHEDULED -> "كل ربع ساعة"
}

@Composable
fun SettingsScreen(snapshot: PermissionSnapshot, onOpenSetup: () -> Unit) {
    val context = LocalContext.current
    val settings = remember { VigilSettings(context) }

    var lockCode by remember { mutableStateOf("") }
    var hasCode by remember { mutableStateOf(settings.hasLockCode) }
    var phone by remember { mutableStateOf(settings.ownerPhone) }
    var reward by remember { mutableStateOf(settings.rewardText) }
    var token by remember { mutableStateOf(settings.telegramBotToken) }
    var ownerTelegramId by remember { mutableStateOf(TrustedContacts(context).ownerTelegramId) }
    var alertEmail by remember { mutableStateOf(settings.alertEmail) }
    var smtpUser by remember { mutableStateOf(settings.smtpUser) }
    var smtpPassword by remember { mutableStateOf("") }
    var hasSmtpPassword by remember { mutableStateOf(settings.smtpPassword.isNotEmpty()) }
    var saved by remember { mutableStateOf(false) }
    var wipeCode by remember { mutableStateOf("") }
    var hasWipe by remember { mutableStateOf(settings.hasWipeCode) }
    var error by remember { mutableStateOf("") }
    var hidden by remember { mutableStateOf(LauncherControl.isHidden(context)) }
    var iconNote by remember { mutableStateOf("") }
    var smsReady by remember { mutableStateOf(hasSms(context)) }
    var hasSmsSecret by remember { mutableStateOf(settings.hasSmsSecret) }
    val smsSecureReady = settings.secureStorageAvailable
    var smsAlerts by remember { mutableStateOf(settings.smsAlertsEnabled) }
    var showRotateConfirm by remember { mutableStateOf(false) }
    var shownSecret by remember { mutableStateOf("") }
    var secretNote by remember { mutableStateOf("") }
    val smsPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { smsReady = hasSms(context) }
    var diag by remember { mutableStateOf(runCatching { Diagnostics.report(context) }.getOrDefault("")) }
    var mode by remember { mutableStateOf(settings.serviceMode) }
    var dualEvidenceEnabled by remember { mutableStateOf(settings.dualCameraEvidenceEnabled) }
    // Charger alerts live in the same prefs file VigilSettings uses; the
    // feature reading "charger_alerts" is wired separately.
    val settingsPrefs = remember {
        context.getSharedPreferences("vigil_settings", android.content.Context.MODE_PRIVATE)
    }
    var chargerAlerts by remember {
        mutableStateOf(settingsPrefs.getBoolean(SettingsTransfer.CHARGER_ALERTS_KEY, false))
    }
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
                        // Reflect imported values in the fields above and
                        // re-apply the parts that act immediately.
                        phone = settings.ownerPhone
                        reward = settings.rewardText
                        token = settings.telegramBotToken
                        ownerTelegramId = TrustedContacts(context).ownerTelegramId
                        alertEmail = settings.alertEmail
                        smtpUser = settings.smtpUser
                        hasSmtpPassword = settings.smtpPassword.isNotEmpty()
                        hasCode = settings.hasLockCode
                        hasWipe = settings.hasWipeCode
                        mode = settings.serviceMode
                        dualEvidenceEnabled = settings.dualCameraEvidenceEnabled
                        chargerAlerts = settingsPrefs.getBoolean(
                            SettingsTransfer.CHARGER_ALERTS_KEY, false
                        )
                        LauncherControl.apply(context)
                        hidden = LauncherControl.isHidden(context)
                        if (settings.telegramBotToken.isNotEmpty()) {
                            VigilService.start(context)
                        }
                        diag = runCatching { Diagnostics.report(context) }.getOrDefault(diag)
                    }.onFailure { error ->
                        transferStatus = (error as? SettingsTransferException)?.message
                            ?: "تعذر الاستيراد: ${error.message ?: "خطأ غير معروف"}"
                    }
                }
            }, "vigil-settings-import").start()
        }
    }

    var openGroup by rememberSaveable { mutableIntStateOf(0) }
    val capturePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        // Granting permissions while visible is the moment Android allows the
        // camera/microphone service to be created: arm it immediately.
        if (settings.dualCameraEvidenceEnabled &&
            result[android.Manifest.permission.CAMERA] == true
        ) {
            com.deeper.vigil.capture.CaptureService.arm(context)
        }
    }

    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            ScreenHeader("الإعدادات")
            Spacer(Modifier.height(16.dp))
            SettingsGroup("الحماية والقفل", if (snapshot.deviceAdmin) "مدير الجهاز مفعّل" else "مدير الجهاز مش مفعّل", openGroup == 0, { openGroup = if (openGroup == 0) -1 else 0 }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("مدير الجهاز", color = VigilColors.Text, style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (snapshot.deviceAdmin) "مفعّل" else "مش مفعّل — القفل والمسح عن بُعد مش هيشتغلوا. مدير الجهاز لا يمنع إلغاء التثبيت نهائيًا.",
                            color = if (snapshot.deviceAdmin) VigilColors.Ok else VigilColors.Warn,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    GhostButton(if (snapshot.deviceAdmin) "الإعداد" else "فعّل") {
                        if (snapshot.deviceAdmin) {
                            onOpenSetup()
                        } else {
                            context.startActivity(requestDeviceAdminIntent(context))
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                Divider()
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    value = lockCode,
                    onValueChange = { value -> lockCode = value.filter { it.isDigit() }.take(8) },
                    label = { Text(if (hasCode) "كود جديد (سيب مكانه فاضي لو مش عايز تغيّره)" else "كود القفل") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    visualTransformation = PasswordVisualTransformation(),
                    supportingText = { Text("من 4 لـ 8 أرقام — بلاش متسلسل أو مكرر زي 1234 أو 1111", color = VigilColors.TextSecondary) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = wipeCode,
                    onValueChange = { value -> wipeCode = value.filter { it.isDigit() }.take(8) },
                    label = {
                        Text(
                            if (hasWipe) "كود المسح (متخزن — سيبه فاضي لو مش عايز تغيّره)"
                            else "كود المسح — كود تاني غير كود القفل"
                        )
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    visualTransformation = PasswordVisualTransformation(),
                    supportingText = { Text("المسح عن بعد بيطلب الكود دا، مش كود القفل — ولازم يكون مختلف عنه", color = VigilColors.TextSecondary) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it },
                    label = { Text("رقمك اللي هيظهر للسارق") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = reward,
                    onValueChange = { reward = it },
                    label = { Text("جملة المكافأة") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            SettingsGroup("تصوير الأدلة", if (dualEvidenceEnabled) "مفعّل" else "متوقف", openGroup == 1, { openGroup = if (openGroup == 1) -1 else 1 }) {
                Text(
                    "بعد محاولتين فتح فاشلين: صورة أمامية وخلفية، فيديو أمامي وخلفي 10 ثواني، وصوت 10 ثواني. " +
                        "الملفات بتتشفر وتتبعت تيليجرام وإيميل. أندرويد بيمنع بدء الكاميرا من الخلفية، " +
                        "فالخدمة بتتجهز وانت فاتح التطبيق وبيفضل إشعارها ظاهر وهي جاهزة. " +
                        "بعد إعادة تشغيل التليفون افتح Vigil مرة واحدة عشان تتجهز تاني.",
                    color = VigilColors.TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(8.dp))
                ToggleRow("Dual Camera Evidence", dualEvidenceEnabled, {
                    dualEvidenceEnabled = !dualEvidenceEnabled
                    settings.dualCameraEvidenceEnabled = dualEvidenceEnabled
                    if (dualEvidenceEnabled) {
                        if (com.deeper.vigil.capture.CaptureService.hasCameraPermission(context)) {
                            com.deeper.vigil.capture.CaptureService.arm(context)
                        } else {
                            capturePermissionLauncher.launch(
                                arrayOf(
                                    android.Manifest.permission.CAMERA,
                                    android.Manifest.permission.RECORD_AUDIO,
                                )
                            )
                        }
                    } else {
                        com.deeper.vigil.capture.CaptureService.disarm(context)
                    }
                })
                Spacer(Modifier.height(8.dp))
                Text(
                    when {
                        !dualEvidenceEnabled -> "الحالة: متوقف"
                        !com.deeper.vigil.capture.CaptureService.hasCameraPermission(context) ->
                            "الحالة: محتاج صلاحية الكاميرا"
                        !com.deeper.vigil.capture.CaptureService.hasMicrophonePermission(context) ->
                            "الحالة: جاهز للصور والفيديو، والصوت محتاج صلاحية المايك"
                        com.deeper.vigil.capture.CaptureService.isArmed() ->
                            "الحالة: جاهز ومستني محاولتين فتح غلط"
                        else -> "الحالة: مفعّل، وهيتجهز وانت فاتح التطبيق"
                    },
                    color = VigilColors.TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(8.dp))
                var capPhotos by remember { mutableStateOf(settings.capturePhotos) }
                var capVideos by remember { mutableStateOf(settings.captureVideos) }
                var capAudio by remember { mutableStateOf(settings.captureAudio) }
                ToggleRow("الصور", capPhotos, {
                    capPhotos = !capPhotos; settings.capturePhotos = capPhotos
                    if (dualEvidenceEnabled) com.deeper.vigil.capture.CaptureService.arm(context)
                })
                Spacer(Modifier.height(8.dp))
                ToggleRow("الفيديو", capVideos, {
                    capVideos = !capVideos; settings.captureVideos = capVideos
                    if (dualEvidenceEnabled) com.deeper.vigil.capture.CaptureService.arm(context)
                })
                Spacer(Modifier.height(8.dp))
                ToggleRow("الصوت", capAudio, {
                    capAudio = !capAudio; settings.captureAudio = capAudio
                    if (dualEvidenceEnabled) com.deeper.vigil.capture.CaptureService.arm(context)
                })
                Spacer(Modifier.height(8.dp))
                SecondaryButton(text = "ادّي صلاحية الكاميرا والمايك", onClick = {
                    capturePermissionLauncher.launch(
                        arrayOf(
                            android.Manifest.permission.CAMERA,
                            android.Manifest.permission.RECORD_AUDIO,
                        )
                    )
                })
                Spacer(Modifier.height(8.dp))
                if (dualEvidenceEnabled) {
                    SecondaryButton(text = "جرّب التصوير دلوقتي", onClick = {
                        com.deeper.vigil.capture.CaptureService.start(context, force = true, fullPlan = true)
                    })
                } else {
                    Text("فعّل تصوير الأدلة أولاً لتشغيل اختبار التصوير.", color = VigilColors.TextSecondary, style = MaterialTheme.typography.bodySmall)
                }
            }
            SettingsGroup("التنبيهات", "تيليجرام، الإيميل، والرسائل", openGroup == 2, { openGroup = if (openGroup == 2) -1 else 2 }) {
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it },
                    label = { Text("توكن بوت التليجرام") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = ownerTelegramId,
                    onValueChange = { ownerTelegramId = it.filter { ch -> ch in '0'..'9' }.take(20) },
                    label = { Text("Telegram ID الخاص بي (أرقام فقط)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    supportingText = { Text("أدخل Chat ID الرقمي (حتى 20 رقمًا)، وليس @username. لا يتم ربط أول شخص يرسل للبوت تلقائيًا.", color = VigilColors.TextSecondary) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(14.dp))
                Divider()
                ToggleRow("تنبيه الشاحن", chargerAlerts, {
                    chargerAlerts = !chargerAlerts
                    settingsPrefs.edit()
                        .putBoolean(SettingsTransfer.CHARGER_ALERTS_KEY, chargerAlerts)
                        .apply()
                })
                Text("يبعت تنبيه لما حالة الشاحن تتغير (يتوصل أو يتفصل).", color = VigilColors.TextSecondary, style = MaterialTheme.typography.bodySmall)

                Spacer(Modifier.height(16.dp))
                Divider()
                Spacer(Modifier.height(16.dp))
                SectionTitle("الإيميل")
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = alertEmail,
                    onValueChange = { alertEmail = it },
                    label = { Text("إيميل التنبيهات (المستقبل)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = smtpUser,
                    onValueChange = { smtpUser = it },
                    label = { Text("إيميل الإرسال (Gmail)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = smtpPassword,
                    onValueChange = { smtpPassword = it },
                    label = { Text(if (hasSmtpPassword) "كلمة سر التطبيق (متخزنة — سيبها فاضية لو مش عايز تغيّرها)" else "كلمة سر التطبيق من جوجل") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(Modifier.height(16.dp))
                Divider()
                Spacer(Modifier.height(16.dp))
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
                    SecondaryButton(text = "اسمح بصلاحية الرسائل", onClick = {
                        smsPermissionLauncher.launch(
                            arrayOf(
                                android.Manifest.permission.RECEIVE_SMS,
                                android.Manifest.permission.SEND_SMS,
                            )
                        )
                    })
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
                SectionTitle(
                    "تنبيهات SMS عند انقطاع النت",
                    if (smsAlerts && smsReady) "شغالة" else "متوقفة",
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "لو تنبيه حرج (اقتحام، تغيير شريحة، إيقاف الحماية، مسح، وضع ميت) ماوصلش تليجرام ولا إيميل عشان النت مقطوع، " +
                        "هيتبعت SMS لرقمك ولأرقام الأشخاص الموثوقين، بحد أقصى 5 رسائل في اليوم. " +
                        if (smsReady) "" else "محتاجة صلاحية إرسال الرسائل الأول.",
                    color = VigilColors.TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(8.dp))
                ToggleRow("تنبيهات SMS", smsAlerts, {
                    smsAlerts = !smsAlerts
                    settings.smsAlertsEnabled = smsAlerts
                    if (smsAlerts && !smsReady) {
                        smsPermissionLauncher.launch(
                            arrayOf(
                                android.Manifest.permission.RECEIVE_SMS,
                                android.Manifest.permission.SEND_SMS,
                            )
                        )
                    }
                })
            }
            SettingsGroup("طريقة الشغل", modeLabel(mode), openGroup == 3, { openGroup = if (openGroup == 3) -1 else 3 }) {
                Text(
                    when (mode) {
                        ServiceMode.SILENT ->
                            "خدمة عادية من غير إشعار. أندرويد أو واجهة الشركة ممكن يوقفوها، والنبضة الدورية لا تضمن إعادة تشغيلها. استخدم الوضع الظاهر لو محتاج اعتمادية أعلى."
                        ServiceMode.VISIBLE ->
                            "خدمة ظاهرة بإشعار ثابت. دي الأضمن إن الأوامر توصل على طول، بس هتظهر في شريط الإشعارات وفي قائمة النشاط في الخلفية."
                        ServiceMode.SCHEDULED ->
                            "من غير خدمة خالص. الشغل بيحصل كل ربع ساعة، فالأوامر ممكن تتأخر لحد 15 دقيقة. الرسائل والرسائل النصية والوضع الميت شغالين على طول."
                    },
                    color = VigilColors.TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(8.dp))
                SecondaryButton(text = "غيّر الطريقة", onClick = {
                    mode = when (mode) {
                        ServiceMode.SILENT -> ServiceMode.VISIBLE
                        ServiceMode.VISIBLE -> ServiceMode.SCHEDULED
                        ServiceMode.SCHEDULED -> ServiceMode.SILENT
                    }
                    settings.serviceMode = mode
                    VigilService.start(context)
                })

                Spacer(Modifier.height(16.dp))
                Divider()
                Spacer(Modifier.height(16.dp))
                SectionTitle("أيقونة التطبيق", if (hidden) "مخفية" else "ظاهرة")
                Spacer(Modifier.height(6.dp))
                Text(
                    if (hidden) {
                        "الأيقونة مخفية. طريقة الرجوع: افتح لوحة الاتصال واكتب *#*#84445#*#*"
                    } else {
                        "لو خفيت الأيقونة، مش هتلاقي التطبيق في الشاشة. الرجوع: *#*#84445#*#*"
                    },
                    color = VigilColors.TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(8.dp))
                SecondaryButton(
                    text = if (hidden) "إظهار الأيقونة" else "إخفاء الأيقونة",
                    onClick = {
                        val wanted = !hidden
                        val done = LauncherControl.setHidden(context, wanted)
                        if (done) {
                            hidden = wanted
                            iconNote = if (wanted) "اتخفت. الرجوع بالكود *#*#84445#*#*" else "رجعت ظاهرة"
                        } else {
                            iconNote = "لازم تحدد كود القفل الأول قبل ما تخفي الأيقونة."
                        }
                    },
                )
                if (iconNote.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(iconNote, color = VigilColors.TextSecondary, style = MaterialTheme.typography.bodySmall)
                }
            }
            SettingsGroup("النسخ والتحديثات", "تصدير، استيراد، وفحص الإصدار", openGroup == 4, { openGroup = if (openGroup == 4) -1 else 4 }) {
                Text(
                    "تصدير الإعدادات وجهات الاتصال الموثوقة في ملف مشفر بكلمة سر من اختيارك " +
                        "(تشفير AES-256). الملف بيضم توكن تيليجرام وكلمة سر الإيميل وأكواد القفل " +
                        "والمسح في صورة مشفرة بس، ومفيش أي نسخة مكشوفة بتتكتب. " +
                        "مش بيتصدّر: " + SettingsTransfer.EXCLUDED_ARABIC.joinToString("؛ ") + ".",
                    color = VigilColors.TextSecondary,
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
                SecondaryButton(text = "تصدير الإعدادات", onClick = {
                    when {
                        transferBusy -> Unit
                        exportPass.length < SettingsTransfer.MIN_PASSPHRASE_LENGTH ->
                            transferStatus = "كلمة سر التصدير لازم تكون 8 حروف على الأقل."
                        exportPass != exportPassConfirm ->
                            transferStatus = "كلمة السر وتأكيدها مش زي بعض."
                        else -> exportLauncher.launch("vigil-settings-encrypted.json")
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
                SecondaryButton(text = "استيراد الإعدادات", onClick = {
                    when {
                        transferBusy -> Unit
                        importPass.isEmpty() ->
                            transferStatus = "اكتب كلمة سر الاستيراد الأول."
                        else -> importLauncher.launch(arrayOf("*/*"))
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
                Spacer(Modifier.height(16.dp))
                SectionTitle("التحديثات")
                Spacer(Modifier.height(6.dp))
                Text(
                    "فحص يدوي بس: بيقارن إصدارك بآخر إصدار منشور على GitHub، " +
                        "ومفيش تنزيل تلقائي.",
                    color = VigilColors.TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(8.dp))
                SecondaryButton(
                    text = if (updateBusy) "جاري الفحص…" else "فحص التحديثات",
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
            SettingsGroup("التشخيص وعن التطبيق", "حالة كل حاجة", openGroup == 5, { openGroup = if (openGroup == 5) -1 else 5 }) {
                SectionTitle("التشخيص", "حالة كل حاجة")
                Spacer(Modifier.height(6.dp))
                Text(
                    "لو حاجة مش شغالة، الشاشة دي بتقول أي جزء ناقص بالظبط.",
                    color = VigilColors.TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(8.dp))
                Text(diag, color = VigilColors.TextSecondary, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                SecondaryButton(text = "حدّث التشخيص", onClick = { diag = runCatching { Diagnostics.report(context) }.getOrDefault(diag) })
                Spacer(Modifier.height(8.dp))
                SecondaryButton(text = "ابعت تنبيه تجريبي", onClick = {
                    com.deeper.vigil.notify.AlertDispatcher.dispatch(
                        context,
                        "تنبيه تجريبي من Vigil",
                        "لو وصلك ده على تيليجرام والإيميل، التنبيهات شغالة.",
                        "انت",
                    )
                })
                Spacer(Modifier.height(8.dp))
                Text(
                    "إنشاء بوت: افتح @BotFather في تيليجرام، ابعت /newbot، وخد التوكن وحطه فوق. " +
                        "كلمة سر تطبيق جوجل: فعّل التحقق بخطوتين، بعدين من إعدادات حساب جوجل ← كلمات سر التطبيقات اعمل واحدة لـVigil وحطها في خانة الإيميل. " +
                        "المسافات اللي جوجل بتعرضها بيها مش مشكلة، التطبيق بيشيلها.",
                    color = VigilColors.TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )

                Spacer(Modifier.height(16.dp))
                Divider()
                Spacer(Modifier.height(16.dp))
                SectionTitle("عن التطبيق")
                Spacer(Modifier.height(8.dp))
                Text(
                    "التصوير والتسجيل بيشتغلوا بس لو فعّلتهم واديت الصلاحيات. اللي التطبيق بيعمله مكتوب في README على GitHub.",
                    color = VigilColors.TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    if (settings.secureStorageAvailable) "التوكن وكود القفل متخزنين مشفّرين بمفتاح الجهاز."
                    else "تحذير: التشفير غير متاح؛ التطبيق يرفض حفظ الأسرار بدل تخزينها كنص مكشوف.",
                    color = if (settings.secureStorageAvailable) VigilColors.Ok else VigilColors.Warn,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Spacer(Modifier.height(16.dp))
        }
        // Saves the protection and alert fields, so it stays visible whichever group is open.
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            if (error.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(error, color = VigilColors.Bad, style = MaterialTheme.typography.bodySmall)
            }
            if (saved) {
                Spacer(Modifier.height(8.dp))
                Text("اتحفظ", color = VigilColors.Ok, style = MaterialTheme.typography.bodySmall)
            }
            PrimaryButton(text = "حفظ", onClick = {
                    error = ""
                    if (!settings.secureStorageAvailable) {
                        error = "التخزين المشفر غير متاح. تم إيقاف حفظ الأكواد والتوكن وكلمات المرور بدل تخزينها مكشوفة."
                    } else if (lockCode.isNotBlank() && lockCode.length !in 4..8) {
                        error = "كود القفل لازم يكون من 4 لـ 8 أرقام."
                    } else if (wipeCode.isNotBlank() && wipeCode.length !in 4..8) {
                        error = "كود المسح لازم يكون من 4 لـ 8 أرقام."
                    } else if (lockCode.isNotBlank() && CodePolicy.isTrivial(lockCode)) {
                        // Set/change only: a code chosen before this rule keeps working.
                        error = "كود القفل سهل التخمين (زي 1234 أو 1111). اختار كود أصعب شوية."
                    } else if (wipeCode.isNotBlank() && CodePolicy.isTrivial(wipeCode)) {
                        error = "كود المسح سهل التخمين (زي 1234 أو 1111). اختار كود أصعب شوية."
                    } else if (lockCode.isNotBlank() && wipeCode.isNotBlank() &&
                        CodePolicy.rejection(wipeCode, otherCode = lockCode) ==
                        CodePolicy.Rejection.SAME_AS_OTHER_CODE
                    ) {
                        // Whoever learns the lock code must not thereby know the wipe code.
                        error = "كود المسح لازم يكون مختلف عن كود القفل. اختار كود تاني للمسح."
                    } else if (wipeCode.isNotBlank() && lockCode.isBlank() && settings.hasLockCode &&
                        SecretHash.verify(wipeCode, settings.lockCodeHash)
                    ) {
                        error = "كود المسح لازم يكون مختلف عن كود القفل. اختار كود تاني للمسح."
                    } else if (lockCode.isNotBlank() && wipeCode.isBlank() && settings.hasWipeCode &&
                        SecretHash.verify(lockCode, settings.wipeCodeHash)
                    ) {
                        error = "كود القفل لازم يكون مختلف عن كود المسح. اختار كود تاني للقفل."
                    } else {
                    if (lockCode.isNotBlank()) {
                        settings.lockCodeHash = SecretHash.hash(lockCode)
                        settings.lockCodeLength = lockCode.length
                        settings.lockAttempts = 0
                        settings.lockoutUntil = 0L
                        hasCode = true
                        lockCode = ""
                    }
                    if (wipeCode.isNotBlank()) {
                        settings.wipeCodeHash = SecretHash.hash(wipeCode)
                        settings.wipeFailures = 0
                        settings.wipeLockedUntil = 0L
                        hasWipe = true
                        wipeCode = ""
                    }
                    settings.ownerPhone = phone
                    settings.rewardText = reward
                    val trustedContacts = TrustedContacts(context)
                    if (settings.telegramBotToken != token.trim() ||
                        trustedContacts.ownerTelegramId != ownerTelegramId.trim()
                    ) {
                        // Never keep sending evidence to a chat bound to a previous bot/owner.
                        settings.ownerChatId = ""
                    }
                    settings.telegramBotToken = token
                    trustedContacts.ownerTelegramId = ownerTelegramId.trim()
                    settings.alertEmail = alertEmail
                    settings.smtpUser = smtpUser
                    if (smtpPassword.isNotBlank()) {
                        settings.smtpPassword = smtpPassword
                        runCatching {
                            com.deeper.vigil.notify.PendingAlerts(context)
                                .clearEmailPermanentFailures()
                        }
                        runCatching {
                            com.deeper.vigil.evidence.EvidenceStore(context)
                                .clearPermanentEmailFailures()
                        }
                        hasSmtpPassword = true
                        smtpPassword = ""
                    }
                    if (token.isNotEmpty()) {
                        VigilService.start(context)
                        // Ask Telegram straight away whether this token is real, so the control
                        // screen can say what is missing instead of guessing.
                        Thread {
                            runCatching { com.deeper.vigil.net.BotStatus.check(context) }
                        }.apply { isDaemon = true }.start()
                    }
                    saved = true
                    }
                })
        }
    }
    if (showRotateConfirm) {
        AlertDialog(
            onDismissRequest = { showRotateConfirm = false },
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
            title = { Text("سر أوامر SMS الجديد") },
            text = {
                Column {
                    Text("دا هيظهر مرة واحدة بس ومش هيتعرض تاني:")
                    Spacer(Modifier.height(10.dp))
                    Text(shownSecret, style = MaterialTheme.typography.titleMedium)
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
