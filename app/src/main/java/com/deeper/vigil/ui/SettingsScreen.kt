package com.deeper.vigil.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.deeper.vigil.data.TrustedContacts
import com.deeper.vigil.data.VigilSettings
import com.deeper.vigil.security.CodePolicy
import com.deeper.vigil.security.LauncherControl
import com.deeper.vigil.security.PermissionSnapshot
import com.deeper.vigil.security.SecretHash
import com.deeper.vigil.service.VigilService
import com.deeper.vigil.ui.settings.BackupSettingsSection
import com.deeper.vigil.ui.settings.DiagnosticsSettingsSection
import com.deeper.vigil.ui.settings.EvidenceSettingsSection
import com.deeper.vigil.ui.settings.NotificationSettingsSection
import com.deeper.vigil.ui.settings.SecuritySettingsSection
import com.deeper.vigil.ui.settings.ServiceModeSection
import com.deeper.vigil.ui.settings.SettingsForm
import com.deeper.vigil.ui.theme.VigilColors

/**
 * Settings, split into sections under [com.deeper.vigil.ui.settings]. Immediate toggles
 * (capture media, service mode, SMS alerts, charger alerts, icon) save straight away;
 * text fields are applied together from the sticky save bar at the bottom.
 */
@Composable
fun SettingsScreen(snapshot: PermissionSnapshot, onOpenSetup: () -> Unit) {
    val context = LocalContext.current
    val settings = remember { VigilSettings(context) }
    val form = remember {
        SettingsForm().apply {
            hasCode = settings.hasLockCode
            hasWipe = settings.hasWipeCode
            phone = settings.ownerPhone
            reward = settings.rewardText
            token = settings.telegramBotToken
            ownerTelegramId = TrustedContacts(context).ownerTelegramId
            alertEmail = settings.alertEmail
            smtpUser = settings.smtpUser
            hasSmtpPassword = settings.smtpPassword.isNotEmpty()
            smsAlerts = settings.smsAlertsEnabled
            chargerAlerts = settings.chargerAlerts
            mode = settings.serviceMode
            dualEvidenceEnabled = settings.dualCameraEvidenceEnabled
            hidden = LauncherControl.isHidden(context)
        }
    }
    var refreshKey by remember { mutableIntStateOf(0) }

    fun reloadFromSettings() {
        form.hasCode = settings.hasLockCode
        form.hasWipe = settings.hasWipeCode
        form.phone = settings.ownerPhone
        form.reward = settings.rewardText
        form.token = settings.telegramBotToken
        form.ownerTelegramId = TrustedContacts(context).ownerTelegramId
        form.alertEmail = settings.alertEmail
        form.smtpUser = settings.smtpUser
        form.hasSmtpPassword = settings.smtpPassword.isNotEmpty()
        form.smsAlerts = settings.smsAlertsEnabled
        form.chargerAlerts = settings.chargerAlerts
        form.mode = settings.serviceMode
        form.dualEvidenceEnabled = settings.dualCameraEvidenceEnabled
        // Apply the parts that act immediately after an import.
        LauncherControl.apply(context)
        if (settings.telegramBotToken.isNotEmpty()) VigilService.start(context)
        form.hidden = LauncherControl.isHidden(context)
        form.lockCode = ""
        form.wipeCode = ""
        form.smtpPassword = ""
        form.dirty = false
        form.error = ""
        form.saved = false
        refreshKey++
    }

    fun save() {
        form.error = ""
        form.saved = false
        val lockCode = form.lockCode
        val wipeCode = form.wipeCode
        when {
            !settings.secureStorageAvailable ->
                form.error =
                    "التخزين المشفر غير متاح. تم إيقاف حفظ الأكواد والتوكن وكلمات المرور بدل تخزينها مكشوفة."
            lockCode.isNotBlank() && lockCode.length !in 4..8 ->
                form.error = "كود القفل لازم يكون من 4 لـ 8 أرقام."
            wipeCode.isNotBlank() && wipeCode.length !in 4..8 ->
                form.error = "كود المسح لازم يكون من 4 لـ 8 أرقام."
            lockCode.isNotBlank() && CodePolicy.isTrivial(lockCode) ->
                // Set/change only: a code chosen before this rule keeps working.
                form.error = "كود القفل سهل التخمين (زي 1234 أو 1111). اختار كود أصعب شوية."
            wipeCode.isNotBlank() && CodePolicy.isTrivial(wipeCode) ->
                form.error = "كود المسح سهل التخمين (زي 1234 أو 1111). اختار كود أصعب شوية."
            lockCode.isNotBlank() && wipeCode.isNotBlank() &&
                CodePolicy.rejection(wipeCode, otherCode = lockCode) ==
                CodePolicy.Rejection.SAME_AS_OTHER_CODE ->
                // Whoever learns the lock code must not thereby know the wipe code.
                form.error = "كود المسح لازم يكون مختلف عن كود القفل. اختار كود تاني للمسح."
            wipeCode.isNotBlank() && lockCode.isBlank() && settings.hasLockCode &&
                SecretHash.verify(wipeCode, settings.lockCodeHash) ->
                form.error = "كود المسح لازم يكون مختلف عن كود القفل. اختار كود تاني للمسح."
            lockCode.isNotBlank() && wipeCode.isBlank() && settings.hasWipeCode &&
                SecretHash.verify(lockCode, settings.wipeCodeHash) ->
                form.error = "كود القفل لازم يكون مختلف عن كود المسح. اختار كود تاني للقفل."
            else -> {
                if (lockCode.isNotBlank()) {
                    settings.lockCodeHash = SecretHash.hash(lockCode)
                    settings.lockCodeLength = lockCode.length
                    settings.lockAttempts = 0
                    settings.lockoutUntil = 0L
                    form.hasCode = true
                    form.lockCode = ""
                }
                if (wipeCode.isNotBlank()) {
                    settings.wipeCodeHash = SecretHash.hash(wipeCode)
                    settings.wipeFailures = 0
                    settings.wipeLockedUntil = 0L
                    form.hasWipe = true
                    form.wipeCode = ""
                }
                settings.ownerPhone = form.phone
                settings.rewardText = form.reward
                val trustedContacts = TrustedContacts(context)
                if (settings.telegramBotToken != form.token.trim() ||
                    trustedContacts.ownerTelegramId != form.ownerTelegramId.trim()
                ) {
                    // Never keep sending evidence to a chat bound to a previous bot/owner.
                    settings.ownerChatId = ""
                }
                settings.telegramBotToken = form.token
                trustedContacts.ownerTelegramId = form.ownerTelegramId.trim()
                settings.alertEmail = form.alertEmail
                settings.smtpUser = form.smtpUser
                if (form.smtpPassword.isNotBlank()) {
                    settings.smtpPassword = form.smtpPassword
                    runCatching {
                        com.deeper.vigil.notify.PendingAlerts(context)
                            .clearEmailPermanentFailures()
                    }
                    runCatching {
                        com.deeper.vigil.evidence.EvidenceStore(context)
                            .clearPermanentEmailFailures()
                    }
                    form.hasSmtpPassword = true
                    form.smtpPassword = ""
                }
                if (form.token.isNotEmpty()) {
                    VigilService.start(context)
                    // Ask Telegram straight away whether this token is real, so the control
                    // screen can say what is missing instead of guessing.
                    Thread {
                        runCatching { com.deeper.vigil.net.BotStatus.check(context) }
                    }.apply { isDaemon = true }.start()
                }
                form.dirty = false
                form.saved = true
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            Spacer(Modifier.height(10.dp))
            Text("الإعدادات", color = VigilColors.Text, style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(14.dp))

            SecuritySettingsSection(form = form, snapshot = snapshot, onOpenSetup = onOpenSetup)
            Spacer(Modifier.height(12.dp))
            EvidenceSettingsSection(form = form, refreshKey = refreshKey)
            Spacer(Modifier.height(12.dp))
            NotificationSettingsSection(form = form)
            Spacer(Modifier.height(12.dp))
            ServiceModeSection(form = form)
            Spacer(Modifier.height(12.dp))
            BackupSettingsSection(form = form, onImported = { reloadFromSettings() })
            Spacer(Modifier.height(12.dp))
            DiagnosticsSettingsSection(refreshKey = refreshKey)

            // Leave room for the sticky save bar when it is showing.
            Spacer(Modifier.height(if (form.dirty || form.error.isNotEmpty() || form.saved) 110.dp else 90.dp))
        }

        if (form.dirty || form.error.isNotEmpty() || form.saved) {
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(VigilColors.Surface1)
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            ) {
                if (form.error.isNotEmpty()) {
                    Text(
                        form.error,
                        color = VigilColors.Bad,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(6.dp))
                }
                if (form.saved) {
                    Text(
                        "اتحفظ",
                        color = VigilColors.Ok,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(6.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (form.dirty) "فيه تغييرات لسه متحفظتش" else "كل التغييرات اتحفظت",
                        color = VigilColors.TextSecondary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(10.dp))
                    PrimaryButton(
                        text = "حفظ",
                        enabled = form.dirty,
                        onClick = { save() },
                    )
                }
            }
        }
    }
}
