package com.deeper.vigil.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import com.deeper.vigil.capture.CaptureService
import com.deeper.vigil.data.VigilSettings
import com.deeper.vigil.ui.GhostButton
import com.deeper.vigil.ui.PrimaryButton
import com.deeper.vigil.ui.SectionTitle
import com.deeper.vigil.ui.VigilCard
import com.deeper.vigil.ui.theme.VigilColors

/** تصوير الأدلة: the opt-in failed-unlock capture sequence and its media toggles. */
@Composable
fun EvidenceSettingsSection(form: SettingsForm, refreshKey: Int) {
    val context = LocalContext.current
    val settings = remember { VigilSettings(context) }
    var capPhotos by remember(refreshKey) { mutableStateOf(settings.capturePhotos) }
    var capVideos by remember(refreshKey) { mutableStateOf(settings.captureVideos) }
    var capAudio by remember(refreshKey) { mutableStateOf(settings.captureAudio) }
    val capturePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        // Granting permissions while visible is the moment Android allows the
        // camera/microphone service to be created: arm it immediately.
        if (settings.dualCameraEvidenceEnabled &&
            result[android.Manifest.permission.CAMERA] == true
        ) {
            CaptureService.arm(context)
        }
    }

    VigilCard(Modifier.fillMaxWidth()) {
        Column {
            SectionTitle("تصوير الأدلة", if (form.dualEvidenceEnabled) "مفعّل" else "متوقف")
            Spacer(Modifier.height(6.dp))
            Text(
                "بعد محاولتين فتح فاشلين: صورة أمامية وخلفية، فيديو أمامي وخلفي 10 ثواني، وصوت 10 ثواني. " +
                    "الملفات بتتشفر وتتبعت تيليجرام وإيميل. أندرويد بيمنع بدء الكاميرا من الخلفية، " +
                    "فالخدمة بتتجهز وانت فاتح التطبيق وبيفضل إشعارها ظاهر وهي جاهزة. " +
                    "بعد إعادة تشغيل التليفون افتح Vigil مرة واحدة عشان تتجهز تاني.",
                color = VigilColors.TextTertiary,
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(10.dp))
            GhostButton(if (form.dualEvidenceEnabled) "إيقاف Dual Camera Evidence" else "تفعيل Dual Camera Evidence") {
                val wanted = !form.dualEvidenceEnabled
                form.dualEvidenceEnabled = wanted
                settings.dualCameraEvidenceEnabled = wanted
                if (wanted) {
                    if (CaptureService.hasCameraPermission(context)) {
                        CaptureService.arm(context)
                    } else {
                        capturePermissionLauncher.launch(
                            arrayOf(
                                android.Manifest.permission.CAMERA,
                                android.Manifest.permission.RECORD_AUDIO,
                            )
                        )
                    }
                } else {
                    CaptureService.disarm(context)
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                when {
                    !form.dualEvidenceEnabled -> "الحالة: متوقف"
                    !CaptureService.hasCameraPermission(context) ->
                        "الحالة: محتاج صلاحية الكاميرا"
                    !CaptureService.hasMicrophonePermission(context) ->
                        "الحالة: جاهز للصور والفيديو، والصوت محتاج صلاحية المايك"
                    CaptureService.isArmed() ->
                        "الحالة: جاهز ومستني محاولتين فتح غلط"
                    else -> "الحالة: مفعّل، وهيتجهز وانت فاتح التطبيق"
                },
                color = VigilColors.TextTertiary,
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(10.dp))
            GhostButton(if (capPhotos) "الصور: شغالة" else "الصور: مقفولة") {
                capPhotos = !capPhotos
                settings.capturePhotos = capPhotos
                if (form.dualEvidenceEnabled) CaptureService.arm(context)
            }
            Spacer(Modifier.height(8.dp))
            GhostButton(if (capVideos) "الفيديو: شغال" else "الفيديو: مقفول") {
                capVideos = !capVideos
                settings.captureVideos = capVideos
                if (form.dualEvidenceEnabled) CaptureService.arm(context)
            }
            Spacer(Modifier.height(8.dp))
            GhostButton(if (capAudio) "الصوت: شغال" else "الصوت: مقفول") {
                capAudio = !capAudio
                settings.captureAudio = capAudio
                if (form.dualEvidenceEnabled) CaptureService.arm(context)
            }
            Spacer(Modifier.height(10.dp))
            GhostButton("ادّي صلاحية الكاميرا والمايك") {
                capturePermissionLauncher.launch(
                    arrayOf(
                        android.Manifest.permission.CAMERA,
                        android.Manifest.permission.RECORD_AUDIO,
                    )
                )
            }
            Spacer(Modifier.height(10.dp))
            if (form.dualEvidenceEnabled) {
                PrimaryButton(text = "جرّب التصوير دلوقتي", onClick = {
                    CaptureService.start(context, force = true, fullPlan = true)
                })
            } else {
                Text(
                    "فعّل Dual Camera Evidence الأول لتشغيل اختبار التصوير.",
                    color = VigilColors.TextTertiary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
