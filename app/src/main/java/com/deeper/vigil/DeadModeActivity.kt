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
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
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
    private var relaunches = 0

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
            val filter = IntentFilter(ACTION_DEAD_MODE_OFF)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(
                    receiver,
                    filter,
                    INTERNAL_BROADCAST_PERMISSION,
                    null,
                    Context.RECEIVER_NOT_EXPORTED,
                )
            } else {
                @Suppress("DEPRECATION")
                registerReceiver(receiver, filter, INTERNAL_BROADCAST_PERMISSION, null)
            }
        }
        offReceiver = receiver

        if (!VigilSettings(this).deadMode) {
            finish()
            return
        }
        // Screen pinning where the phone allows it. Without device owner this is a request, not a
        // guarantee, so the activity also comes straight back when it loses the foreground.
        runCatching { startLockTask() }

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

    override fun onPause() {
        super.onPause()
        val settings = VigilSettings(this)
        if (!settings.deadMode || isFinishing) return
        // Home, Recents and gestures all take the screen away; bring it back on top. Capped so a
        // phone that refuses background starts cannot end up in an endless relaunch loop.
        if (relaunches >= MAX_RELAUNCHES) return
        relaunches += 1
        val intent = Intent(this, DeadModeActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        android.os.Handler(mainLooper).postDelayed({
            if (VigilSettings(this).deadMode) runCatching { startActivity(intent) }
        }, 300)
    }

    override fun onDestroy() {
        offReceiver?.let { runCatching { unregisterReceiver(it) } }
        offReceiver = null
        super.onDestroy()
    }

    companion object {
        const val ACTION_DEAD_MODE_OFF = "com.deeper.vigil.DEAD_MODE_OFF"
        const val INTERNAL_BROADCAST_PERMISSION = "com.deeper.vigil.permission.INTERNAL_BROADCAST"
        private const val MAX_RELAUNCHES = 40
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
        // A plain lock icon that looks inert. Three taps open the code field; nothing on screen
        // says so, because this screen is for the person holding a phone that is not theirs.
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .padding(18.dp)
                .size(64.dp)
                .clickableNoRipple {
                    taps += 1
                    if (taps >= 3) showCode = true
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.Lock,
                contentDescription = null,
                tint = Color(0xFF141A22),
                modifier = Modifier.size(26.dp),
            )
        }

        if (showCode) {
            Column(
                Modifier.fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("", color = Color(0xFF0A0A0A), style = MaterialTheme.typography.bodySmall)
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
