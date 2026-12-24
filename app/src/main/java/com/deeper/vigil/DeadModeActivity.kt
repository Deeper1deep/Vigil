package com.deeper.vigil

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deeper.vigil.data.VigilSettings
import com.deeper.vigil.security.SecretHash
import com.deeper.vigil.ui.clickableNoRipple
import com.deeper.vigil.ui.theme.VigilColors

/**
 * Dead mode: a black screen that does nothing. Five taps in the top corner reveal the code box,
 * and only the owner's code gets out. It is a decoy, not a kiosk: Home and Recents still work on a
 * phone that is not device-owned. It does close itself the moment /normal arrives.
 */
class DeadModeActivity : ComponentActivity() {

    private var offReceiver: BroadcastReceiver? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // lockNow() usually runs first, so the screen has to be allowed over the keyguard.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                finish()
            }
        }
        runCatching {
            registerReceiver(receiver, IntentFilter(ACTION_DEAD_MODE_OFF), Context.RECEIVER_NOT_EXPORTED)
        }
        offReceiver = receiver

        if (!VigilSettings(this).deadMode) {
            finish()
            return
        }

        setContent {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                BackHandler(enabled = true) { /* Back does nothing here; Home and Recents still work */ }
                DeadScreen(onExit = {
                    VigilSettings(this@DeadModeActivity).deadMode = false
                    finish()
                })
            }
        }
    }

    override fun onDestroy() {
        offReceiver?.let { runCatching { unregisterReceiver(it) } }
        offReceiver = null
        super.onDestroy()
    }

    companion object {
        const val ACTION_DEAD_MODE_OFF = "com.deeper.vigil.DEAD_MODE_OFF"
    }
}

@Composable
private fun DeadScreen(onExit: () -> Unit) {

    val context = LocalContext.current
    val settings = remember { VigilSettings(context) }
    var taps by remember { mutableIntStateOf(0) }
    var showCode by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .padding(24.dp)
                .width(90.dp)
                .height(90.dp)
                .clickableNoRipple {
                    taps += 1
                    if (taps >= 5) showCode = true
                }
        )

        if (showCode) {
            Column(
                Modifier.fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("كود صاحب التليفون", color = Color(0xFF63718A), style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(12.dp))
                BasicTextField(
                    value = code,
                    onValueChange = { value ->
                        code = value.filter { it.isDigit() }.take(8)
                        if (SecretHash.verify(code, settings.lockCodeHash)) onExit()
                    },
                    textStyle = TextStyle(color = Color(0xFFE9F0FA), fontSize = 22.sp),
                    cursorBrush = SolidColor(VigilColors.Primary),
                    modifier = Modifier.width(160.dp),
                )
            }
        }
    }
}
