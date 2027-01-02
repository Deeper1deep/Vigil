package com.deeper.vigil.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.deeper.vigil.BuildConfig
import com.deeper.vigil.data.VigilSettings
import com.deeper.vigil.notify.AlertDispatcher
import com.deeper.vigil.security.Diagnostics
import com.deeper.vigil.ui.GhostButton
import com.deeper.vigil.ui.PrimaryButton
import com.deeper.vigil.ui.SectionTitle
import com.deeper.vigil.ui.VigilCard
import com.deeper.vigil.ui.theme.VigilColors

/** التشخيص وعن التطبيق: the quick status report, a test alert, and storage/version info. */
@Composable
fun DiagnosticsSettingsSection(refreshKey: Int) {
    val context = LocalContext.current
    val settings = remember { VigilSettings(context) }
    var diag by remember(refreshKey) {
        mutableStateOf(runCatching { Diagnostics.report(context) }.getOrDefault(""))
    }

    VigilCard(Modifier.fillMaxWidth()) {
        Column {
            SectionTitle("التشخيص", "حالة كل حاجة")
            Spacer(Modifier.height(6.dp))
            Text(
                "لو حاجة مش شغالة، التشخيص بيقول أي جزء ناقص بالظبط.",
                color = VigilColors.TextTertiary,
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(8.dp))
            Text(diag, color = VigilColors.TextSecondary, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(10.dp))
            GhostButton("حدّث التشخيص") {
                diag = runCatching { Diagnostics.report(context) }.getOrDefault("")
            }
            Spacer(Modifier.height(10.dp))
            PrimaryButton(text = "ابعت تنبيه تجريبي", onClick = {
                AlertDispatcher.dispatch(
                    context,
                    "تنبيه تجريبي من Vigil",
                    "لو وصلك ده على تيليجرام والإيميل، التنبيهات شغالة.",
                    "انت",
                )
            })
            Spacer(Modifier.height(10.dp))
            Text(
                "إنشاء بوت: افتح @BotFather في تيليجرام، ابعت /newbot، وخد التوكن وحطه فوق. " +
                    "كلمة سر تطبيق جوجل: فعّل التحقق بخطوتين، بعدين من إعدادات حساب جوجل ← كلمات سر التطبيقات اعمل واحدة لـVigil وحطها في خانة الإيميل. " +
                    "المسافات اللي جوجل بتعرضها بيها مش مشكلة، التطبيق بيشيلها.",
                color = VigilColors.TextTertiary,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }

    Spacer(Modifier.height(12.dp))
    VigilCard(Modifier.fillMaxWidth()) {
        Column {
            SectionTitle("عن التطبيق", "الإصدار ${BuildConfig.VERSION_NAME}")
            Spacer(Modifier.height(8.dp))
            Text(
                "التصوير والتسجيل بيشتغلوا بس لو فعّلتهم واديت الصلاحيات. اللي التطبيق بيعمله مكتوب في README على GitHub.",
                color = VigilColors.TextTertiary,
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
    }
}
