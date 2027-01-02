package com.deeper.vigil.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.deeper.vigil.data.ServiceMode
import com.deeper.vigil.data.VigilSettings
import com.deeper.vigil.service.VigilService
import com.deeper.vigil.ui.SectionTitle
import com.deeper.vigil.ui.StatusChip
import com.deeper.vigil.ui.VigilCard
import com.deeper.vigil.ui.clickableNoRipple
import com.deeper.vigil.ui.theme.VigilColors

/** طريقة الشغل: pick how the protection stays alive, with the trade-offs stated plainly. */
@Composable
fun ServiceModeSection(form: SettingsForm) {
    val context = LocalContext.current
    val settings = rememberSettings(context)

    VigilCard(Modifier.fillMaxWidth()) {
        Column {
            SectionTitle(
                "طريقة الشغل",
                when (form.mode) {
                    ServiceMode.SILENT -> "خلفية بدون إشعار"
                    ServiceMode.VISIBLE -> "ظاهر"
                    ServiceMode.SCHEDULED -> "كل ربع ساعة"
                },
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "اختار إزاي الحماية تفضل شغالة. الوضع الظاهر هو الأضمن، والوضع المجدول بيوفّر البطارية بس الأوامر بتتأخر.",
                color = VigilColors.TextTertiary,
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(10.dp))
            ServiceMode.entries.forEachIndexed { index, option ->
                if (index > 0) Spacer(Modifier.height(8.dp))
                ModeRow(
                    title = modeLabel(option),
                    description = modeDescription(option),
                    selected = form.mode == option,
                    onClick = {
                        if (form.mode != option) {
                            form.mode = option
                            settings.serviceMode = option
                            VigilService.start(context)
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun rememberSettings(context: android.content.Context): VigilSettings =
    androidx.compose.runtime.remember(context) { VigilSettings(context) }

private fun modeLabel(mode: ServiceMode): String = when (mode) {
    ServiceMode.SILENT -> "خلفية بدون إشعار"
    ServiceMode.VISIBLE -> "ظاهر بإشعار ثابت"
    ServiceMode.SCHEDULED -> "كل ربع ساعة"
}

private fun modeDescription(mode: ServiceMode): String = when (mode) {
    ServiceMode.SILENT ->
        "خدمة عادية من غير إشعار. أندرويد أو واجهة الشركة ممكن يوقفوها، والنبضة الدورية لا تضمن إعادة تشغيلها."
    ServiceMode.VISIBLE ->
        "خدمة ظاهرة بإشعار ثابت. دي الأضمن إن الأوامر توصل على طول، بس هتظهر في شريط الإشعارات وفي قائمة النشاط في الخلفية."
    ServiceMode.SCHEDULED ->
        "من غير خدمة خالص. الشغل بيحصل كل ربع ساعة، فالأوامر ممكن تتأخر لحد 15 دقيقة. الرسائل والرسائل النصية والوضع الميت شغالين على طول."
}

@Composable
private fun ModeRow(
    title: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) VigilColors.Primary.copy(alpha = 0.10f) else VigilColors.Surface2)
            .border(1.dp, if (selected) VigilColors.Primary.copy(alpha = 0.45f) else VigilColors.Line, shape)
            .clickableNoRipple(onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = if (selected) VigilColors.Text else VigilColors.TextSecondary,
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                description,
                color = VigilColors.TextTertiary,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Spacer(Modifier.width(8.dp))
        StatusChip(if (selected) "مختار" else "بديل", if (selected) VigilColors.Primary else VigilColors.TextSecondary)
    }
}
