package com.deeper.vigil.ui.settings

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.deeper.vigil.data.ServiceMode

/**
 * Editable settings fields shared by the settings sections. Only text fields that are
 * applied by the save button live here; switches that take effect immediately are
 * persisted straight to [com.deeper.vigil.data.VigilSettings].
 */
@Stable
class SettingsForm {
    var lockCode by mutableStateOf("")
    var wipeCode by mutableStateOf("")
    var hasCode by mutableStateOf(false)
    var hasWipe by mutableStateOf(false)
    var phone by mutableStateOf("")
    var reward by mutableStateOf("")
    var token by mutableStateOf("")
    var ownerTelegramId by mutableStateOf("")
    var alertEmail by mutableStateOf("")
    var smtpUser by mutableStateOf("")
    var smtpPassword by mutableStateOf("")
    var hasSmtpPassword by mutableStateOf(false)
    var smsAlerts by mutableStateOf(true)
    var chargerAlerts by mutableStateOf(false)
    var mode by mutableStateOf(ServiceMode.VISIBLE)
    var dualEvidenceEnabled by mutableStateOf(false)
    var hidden by mutableStateOf(false)

    var dirty by mutableStateOf(false)
    var error by mutableStateOf("")
    var saved by mutableStateOf(false)

    fun markDirty() {
        dirty = true
        saved = false
    }
}
