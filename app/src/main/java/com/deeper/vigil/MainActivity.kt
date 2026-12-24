package com.deeper.vigil

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.deeper.vigil.security.PermissionSnapshot
import com.deeper.vigil.ui.BottomNav
import com.deeper.vigil.ui.ComingSoon
import com.deeper.vigil.ui.ControlScreen
import com.deeper.vigil.ui.HomeScreen
import com.deeper.vigil.ui.OnboardingScreen
import com.deeper.vigil.ui.theme.VigilColors
import com.deeper.vigil.ui.theme.VigilTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            VigilTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    VigilApp()
                }
            }
        }
    }
}

@Composable
private fun VigilApp() {
    val context = LocalContext.current
    var snapshot by remember { mutableStateOf(PermissionSnapshot.read(context)) }
    var showOnboarding by rememberSaveable { mutableStateOf(!snapshot.complete) }
    var tab by rememberSaveable { mutableStateOf(0) }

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
                        )
                        3 -> ControlScreen()
                        1 -> ComingSoon("الموقع", "خريطة آخر موقع معروف، بتتبني في المرحلة الجاية.")
                        2 -> ComingSoon("السجل", "كل حركة على التليفون بوقتها ومين عملها.")
                        else -> ComingSoon("الإعدادات", "التوكن، الإيميل، وكود التطبيق.")
                    }
                }
            }
            BottomNav(selected = tab, onSelect = { tab = it })
        }
    }
}
