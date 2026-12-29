package com.deeper.vigil.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deeper.vigil.data.VigilSettings
import com.deeper.vigil.security.BreakInDetector
import com.deeper.vigil.security.SecretHash
import com.deeper.vigil.ui.theme.VigilColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val KEYS = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "", "0", "⌫")

/**
 * The screen a stranger sees. Big warning, the owner's number, a code box, and an attempt
 * counter that turns into a hard lock after five wrong tries.
 */
@Composable
fun LockScreen(
    onUnlocked: (breakIn: Boolean) -> Unit,
    onHardLock: (attempts: Int) -> Unit,
) {
    val context = LocalContext.current
    val settings = remember { VigilSettings(context) }
    val detector = remember { BreakInDetector() }
    val codeHash = remember { settings.lockCodeHash }

    val codeLength = remember { settings.lockCodeLength }
    var entered by remember { mutableStateOf("") }
    var attempts by remember { mutableIntStateOf(settings.lockAttempts) }
    var message by remember { mutableStateOf("") }
    var lockedUntil by remember { mutableLongStateOf(settings.lockoutUntil) }

    Column(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF241016), VigilColors.Bg)))
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(28.dp))
        Box(
            Modifier
                .size(78.dp)
                .clip(CircleShape)
                .background(VigilColors.Bad.copy(alpha = 0.10f))
                .border(1.dp, VigilColors.Bad.copy(alpha = 0.30f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Lock, contentDescription = null, tint = VigilColors.Bad, modifier = Modifier.size(34.dp))
        }
        Spacer(Modifier.height(16.dp))
        Text(
            "التليفون دا مسروق",
            color = VigilColors.Text,
            fontSize = 25.sp,
            fontWeight = FontWeight.ExtraBold,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "لو لقيته، اتصل بالرقم دا وسيبه في مكانه.",
            color = VigilColors.TextSecondary,
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            settings.rewardText.ifEmpty { "فيه مكافأة لمن يرجّعه" },
            color = VigilColors.Ok,
            style = MaterialTheme.typography.bodySmall,
        )

        if (settings.ownerPhone.isNotEmpty()) {
            Spacer(Modifier.height(18.dp))
            VigilCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconTile(Icons.Filled.Phone, VigilColors.Ok, VigilColors.Ok.copy(alpha = 0.12f), 44)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            settings.ownerPhone,
                            color = VigilColors.Text,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text("صاحب التليفون", color = VigilColors.TextTertiary, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        Spacer(Modifier.height(22.dp))
        Text("اكتب كود القفل", color = VigilColors.TextSecondary, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            repeat(codeLength) { index ->
                Box(
                    Modifier
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(if (index < entered.length) VigilColors.Text else Color(0x33FFFFFF))
                )
            }
        }

        Spacer(Modifier.height(18.dp))
        KEYS.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                row.forEach { key ->
                    if (key.isEmpty()) {
                        Spacer(Modifier.weight(1f))
                    } else {
                        Box(
                            Modifier
                                .weight(1f)
                                .height(58.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color(0x0DFFFFFF))
                                .border(1.dp, VigilColors.Line, RoundedCornerShape(16.dp))
                                .clickableNoRipple {
                                    val now = System.currentTimeMillis()
                                    when {
                                        now < lockedUntil -> {
                                            message = "التليفون مقفول لحد ${formatTime(lockedUntil)}"
                                        }
                                        key == "⌫" -> {
                                            if (entered.isNotEmpty()) entered = entered.dropLast(1)
                                        }
                                        else -> {
                                            if (entered.length < codeLength) entered += key
                                            if (entered.length == codeLength) {
                                                if (codeHash.isNotEmpty() && SecretHash.verify(entered, codeHash)) {
                                                    // Survives a restart: a fresh screen cannot reset the count.
                                                    settings.lockAttempts = 0
                                                    settings.lockoutUntil = 0L
                                                    lockedUntil = 0L
                                                    val event = detector.onUnlocked()
                                                    onUnlocked(event != null)
                                                } else {
                                                    val next = settings.lockAttempts + 1
                                                    settings.lockAttempts = next
                                                    attempts = next
                                                    entered = ""
                                                    if (next >= MAX_ATTEMPTS) {
                                                        // Each round of five wrong tries waits longer than the last.
                                                        val waitMinutes = minOf(60L, 1L shl (next - MAX_ATTEMPTS).coerceIn(0, 6))
                                                        val until = System.currentTimeMillis() + waitMinutes * 60_000L
                                                        settings.lockoutUntil = until
                                                        lockedUntil = until
                                                        message = ""
                                                        onHardLock(next)
                                                    } else {
                                                        message = "محاولة $next من $MAX_ATTEMPTS"
                                                    }
                                                }
                                            }
                                        }
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(key, color = VigilColors.Text, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
            Spacer(Modifier.height(11.dp))
        }

        Spacer(Modifier.height(4.dp))
        Text(
            when {
                codeHash.isEmpty() -> "الكود مش متظبط — ظبطه من الإعدادات"
                System.currentTimeMillis() < lockedUntil -> message
                else -> message.ifEmpty { "بعد $MAX_ATTEMPTS محاولات هيتوقف إدخال الكود مؤقتًا" }
            },
            color = VigilColors.Bad,
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            "صاحب التليفون يقدر يطلب موقعه في أي وقت",
            color = VigilColors.TextTertiary,
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

private const val MAX_ATTEMPTS = 5

fun formatTime(at: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(at))
