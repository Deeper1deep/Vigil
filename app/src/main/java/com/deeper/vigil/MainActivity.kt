package com.deeper.vigil

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.deeper.vigil.security.PermissionSnapshot
import com.deeper.vigil.ui.BottomNav
import com.deeper.vigil.ui.ComingSoon
import com.deeper.vigil.ui.ControlScreen
import com.deeper.vigil.ui.HomeScreen
import com.deeper.vigil.ui.LogScreen
import com.deeper.vigil.ui.OnboardingScreen
import com.deeper.vigil.ui.SettingsScreen
import com.deeper.vigil.data.VigilSettings
import com.deeper.vigil.notify.AlertDispatcher
import com.deeper.vigil.ui.LockScreen
import com.deeper.vigil.security.AdminActions
import com.deeper.vigil.service.VigilService
import androidx.compose.runtime.LaunchedEffect
import android.content.Intent
import com.deeper.vigil.ui.theme.VigilColors
import com.deeper.vigil.ui.theme.VigilTheme

class MainActivity : ComponentActivity() {
    override fun onStop() {
        super.onStop()
        // Leaving the app ends the session: whoever picks the phone up next must enter the code.
        if (!isChangingConfigurations) AppSession.unlocked = false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The whole window, every screen: settings show the bot token, the SMS secret and
        // contacts, and the lock screen shows the owner's number. None of it belongs in a
        // screenshot, a screen recording, or the Recents thumbnail.
        val isPreview = BuildConfig.APPLICATION_ID.endsWith(".preview")
        if (!isPreview) {
            window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        }
        // Every start reconciles the icon with the saved choice, so an update or a crash can never
        // leave the phone with no icon and no way back in.
        com.deeper.vigil.security.LauncherControl.apply(this)
        setContent {
            VigilTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    val settings = remember { VigilSettings(this) }
                    // Read the protected hash before checking availability: a decryption failure
                    // during this read must flip the store to unavailable before UI routing.
                    var hasLockCode by remember { mutableStateOf(settings.hasLockCode) }
                    val unlocked = AppSession.unlocked
                    // The dial code only finds the app. Getting in still needs the owner's code,
                    // otherwise anyone holding the phone could change the PIN, the bot token and
                    // the trusted contacts.
                    if (isPreview) {
                        VigilApp()
                    } else if (!settings.secureStorageAvailable) {
                        SecureStorageUnavailableScreen()
                    } else if (!hasLockCode) {
                        // No code means anyone holding the phone owns the settings. Force one
                        // before the app can be used at all.
                        SetLockCodeScreen(settings) {
                            hasLockCode = true
                            AppSession.unlocked = true
                        }
                    } else if (!unlocked) {
                        LockScreen(
                            onUnlocked = { breakIn ->
                                AppSession.unlocked = true
                                if (breakIn) {
                                    AlertDispatcher.dispatch(
                                        this,
                                        "حد فتح التطبيق بعد محاولات غلط",
                                        "الكود الصح اتكتب بعد محاولات فاشلة.",
                                        "التطبيق",
                                    )
                                }
                            },
                            onHardLock = { attempts ->
                                AlertDispatcher.dispatch(
                                    this,
                                    "محاولات فتح كتير",
                                    "$attempts محاولات غلط على شاشة القفل.",
                                    "التطبيق",
                                )
                            },
                        )
                    } else {
                        VigilApp()
                    }
                }
            }
        }
    }
}


@Composable
private fun SetLockCodeScreen(settings: VigilSettings, onDone: () -> Unit) {
    var code by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    Surface(Modifier.fillMaxSize(), color = VigilColors.Bg) {
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
        ) {
            Text("اعمل كود قفل الأول", color = VigilColors.Text,
                style = androidx.compose.material3.MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(8.dp))
            Text("من غير كود أي حد يمسك التليفون يقدر يغيّر إعدادات الحماية. اختار كود من 4 لـ8 أرقام، وبلاش أرقام متسلسلة أو مكررة زي 1234 أو 1111.",
                color = VigilColors.TextSecondary)
            Spacer(Modifier.height(16.dp))
            androidx.compose.material3.OutlinedTextField(
                value = code,
                onValueChange = { code = it.filter { ch -> ch.isDigit() }.take(8) },
                label = { Text("كود القفل") },
                singleLine = true,
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword,
                ),
            )
            Spacer(Modifier.height(12.dp))
            androidx.compose.material3.OutlinedTextField(
                value = confirm,
                onValueChange = { confirm = it.filter { ch -> ch.isDigit() }.take(8) },
                label = { Text("اكتبه تاني") },
                singleLine = true,
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword,
                ),
            )
            if (error.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(error, color = VigilColors.Bad)
            }
            Spacer(Modifier.height(16.dp))
            androidx.compose.material3.Button(onClick = {
                when {
                    code.length < 4 -> error = "الكود لازم يكون 4 أرقام على الأقل."
                    code != confirm -> error = "الكودين مش زي بعض. جرّب تاني."
                    com.deeper.vigil.security.CodePolicy.isTrivial(code) ->
                        error = "الكود سهل التخمين (زي 1234 أو 1111). اختار كود أصعب شوية."
                    // Normally no wipe code exists yet; if one does, the two must differ.
                    settings.hasWipeCode &&
                        com.deeper.vigil.security.SecretHash.verify(code, settings.wipeCodeHash) ->
                        error = "كود القفل لازم يكون مختلف عن كود المسح. اختار كود تاني للقفل."
                    else -> {
                        settings.lockCodeHash = com.deeper.vigil.security.SecretHash.hash(code)
                        settings.lockCodeLength = code.length
                        onDone()
                    }
                }
            }) { Text("احفظ الكود") }
        }
    }
}

@Composable
private fun SecureStorageUnavailableScreen() {
    Surface(Modifier.fillMaxSize(), color = VigilColors.Bg) {
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
        ) {
            Text(
                "التخزين الآمن غير متاح",
                color = VigilColors.Bad,
                style = androidx.compose.material3.MaterialTheme.typography.headlineSmall,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                "Vigil قفل الوصول احترازيًا لأن Android Keystore لم يفتح بيانات الحماية. لن يتم تجاوز كود القفل أو حفظ كلمات المرور من غير تشفير.",
                color = VigilColors.Text,
                style = androidx.compose.material3.MaterialTheme.typography.bodyLarge,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                "أعد تشغيل الهاتف وحاول مرة أخرى. لو استمرت المشكلة، قد تحتاج إعادة تهيئة التطبيق من الجهاز نفسه؛ إعادة التهيئة قد تمسح الإعدادات والأدلة المحلية.",
                color = VigilColors.TextSecondary,
                style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/** Unlock state for this foreground session only; relocked whenever the app leaves foreground. */
object AppSession {
    var unlocked: Boolean by mutableStateOf(false)
}

@Composable
private fun VigilApp() {
    val context = LocalContext.current
    var snapshot by remember { mutableStateOf(PermissionSnapshot.read(context)) }
    var showOnboarding by rememberSaveable { mutableStateOf(!snapshot.complete && !BuildConfig.APPLICATION_ID.endsWith(".preview")) }
    var tab by rememberSaveable { mutableIntStateOf(0) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                snapshot = PermissionSnapshot.read(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        com.deeper.vigil.evidence.EvidenceDeliveryScheduler.ensureScheduled(context)
        if (VigilSettings(context).telegramBotToken.isNotEmpty()) VigilService.start(context)
        // A camera/microphone foreground service can only be created while the owner is
        // visibly in the app. Opening Vigil (after the lock code) is that moment: arm the
        // capture service so the next failed-unlock trigger only has to reach it, and run
        // any steps left pending while it was unarmed (for example after a reboot).
        val captureSettings = VigilSettings(context)
        if (captureSettings.dualCameraEvidenceEnabled) {
            if (captureSettings.pendingCapture) {
                com.deeper.vigil.capture.CaptureService.start(context, force = true)
            } else {
                com.deeper.vigil.capture.CaptureService.arm(context)
            }
        }
    }

    Surface(Modifier.fillMaxSize(), color = VigilColors.Bg) {
        Column(Modifier.fillMaxSize().background(VigilColors.Bg)) {
            Column(Modifier.weight(1f)) {
                if (showOnboarding) {
                    OnboardingScreen(
                        snapshot = snapshot,
                        onRefresh = { snapshot = PermissionSnapshot.read(context) },
                        onDone = { showOnboarding = false },
                    )
                } else {
                    when (tab) {
                        0 -> HomeScreen(
                            snapshot = snapshot,
                            onOpenSetup = { showOnboarding = true },
                            onQuickAction = { index ->
                                val settings = VigilSettings(context)
                                when (index) {
                                    0 -> com.deeper.vigil.security.CommandHandler.startRing(context)
                                    1 -> {
                                        settings.lockScreenArmed = true
                                        AdminActions.lockNow(context)
                                        context.startActivity(
                                            Intent(context, LockActivity::class.java)
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        )
                                    }
                                    2 -> AlertDispatcher.dispatch(
                                        context,
                                        "طلب الموقع",
                                        com.deeper.vigil.location.LocationHelper.describe(
                                            com.deeper.vigil.location.LocationHelper.lastKnown(context)
                                        ),
                                        "انت",
                                    )
                                    else -> {
                                        settings.deadMode = true
                                        AdminActions.lockNow(context)
                                        context.startActivity(
                                            Intent(context, DeadModeActivity::class.java)
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        )
                                    }
                                }
                            },
                        )
                        1 -> {
                            // Dispatch once per visit to this tab, never during composition:
                            // recomposition would otherwise spam a new alert every redraw.
                            androidx.compose.runtime.LaunchedEffect(Unit) {
                                AlertDispatcher.dispatch(
                                    context,
                                    "طلب الموقع",
                                    com.deeper.vigil.location.LocationHelper.describe(
                                        com.deeper.vigil.location.LocationHelper.lastKnown(context)
                                    ),
                                    "انت",
                                )
                            }
                            val locationHistory = remember {
                                runCatching {
                                    com.deeper.vigil.data.EventLog(context).list()
                                        .filter { it.title.contains("موقع") }
                                        .take(20)
                                }.getOrDefault(emptyList())
                            }
                            Column(Modifier.padding(16.dp)) {
                                Text(
                                    "اتبعت طلب الموقع. النتيجة هتوصلك على تيليجرام والإيميل.",
                                    color = VigilColors.Text,
                                )
                                Spacer(Modifier.height(12.dp))
                                Text("آخر المواقع المسجلة", color = VigilColors.TextSecondary)
                                if (locationHistory.isEmpty()) {
                                    Spacer(Modifier.height(8.dp))
                                    Text("مفيش مواقع متسجلة لسه.", color = VigilColors.TextTertiary)
                                }
                                locationHistory.forEach { entry ->
                                    Spacer(Modifier.height(8.dp))
                                    Text(entry.title, color = VigilColors.Text)
                                    Text(entry.detail, color = VigilColors.TextTertiary)
                                }
                            }
                        }
                        2 -> LogScreen()
                        3 -> ControlScreen()
                        else -> SettingsScreen(snapshot, onOpenSetup = { showOnboarding = true })
                    }
                }
            }
            BottomNav(selected = tab, onSelect = { tab = it })
        }
    }
}
