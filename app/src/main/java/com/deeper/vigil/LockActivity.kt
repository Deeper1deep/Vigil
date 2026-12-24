package com.deeper.vigil

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.deeper.vigil.data.VigilSettings
import com.deeper.vigil.notify.AlertDispatcher
import com.deeper.vigil.security.AdminActions
import com.deeper.vigil.ui.LockScreen
import com.deeper.vigil.ui.theme.VigilTheme

/** Vigil's own lock screen, shown over the phone. */
class LockActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        val settings = VigilSettings(this)

        setContent {
            VigilTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    BackHandler(enabled = true) { /* back does not dismiss the lock screen */ }
                    LockScreen(
                        onUnlocked = { breakIn ->
                            if (breakIn) {
                                AlertDispatcher.dispatch(
                                    this,
                                    "دخول بعد محاولات غلط",
                                    "حد كتب الكود الصح بعد محاولات فاشلة على شاشة قفل Vigil.",
                                    actor = "شاشة القفل",
                                )
                            }
                            settings.lockScreenArmed = false
                            finish()
                        },
                        onHardLock = { attempts ->
                            settings.deadMode = true
                            settings.lockScreenArmed = false
                            AdminActions.lockNow(this)
                            AdminActions.vibrate(this, 600)
                            AlertDispatcher.dispatch(
                                this,
                                "$attempts محاولات فتح غلط",
                                "التليفون اتقفل ودخل الوضع الميت بعد $attempts محاولات.",
                                actor = "شاشة القفل",
                            )
                            startActivity(android.content.Intent(this, DeadModeActivity::class.java))
                            finish()
                        },
                    )
                }
            }
        }
    }
}
