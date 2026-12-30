package com.deeper.vigil.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.deeper.vigil.location.LocationHelper
import com.deeper.vigil.location.LocationHistory
import com.deeper.vigil.location.LocationHistoryPolicy
import com.deeper.vigil.notify.AlertDispatcher
import com.deeper.vigil.ui.theme.VigilColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * الموقع: last known position, an explicit request button, and the encrypted history.
 * Opening this tab sends nothing — a location alert goes out only when the owner taps
 * «اطلب الموقع دلوقتي» (or asks the bot), never as a side effect of looking at the tab.
 */
@Composable
fun LocationScreen() {
    val context = LocalContext.current
    var lastKnown by remember { mutableStateOf(runCatching { LocationHelper.lastKnown(context) }.getOrNull()) }
    var sentNote by remember { mutableStateOf("") }

    val initialHistory = remember { runCatching { LocationHistory.entries(context) } }
    var history by remember { mutableStateOf(initialHistory.getOrDefault(emptyList())) }
    var historyError by remember {
        mutableStateOf(if (initialHistory.isFailure) "تعذر قراءة سجل الموقع." else "")
    }
    var showClearHistory by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(10.dp))
        Text("الموقع", color = VigilColors.Text, style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(14.dp))

        VigilCard(Modifier.fillMaxWidth()) {
            Column {
                SectionTitle("آخر موقع معروف")
                Spacer(Modifier.height(6.dp))
                Text(
                    LocationHelper.describe(lastKnown),
                    color = VigilColors.TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(12.dp))
                PrimaryButton(text = "اطلب الموقع دلوقتي", onClick = {
                    lastKnown = runCatching { LocationHelper.lastKnown(context) }.getOrNull()
                    AlertDispatcher.dispatch(
                        context,
                        "طلب الموقع",
                        LocationHelper.describe(lastKnown),
                        "انت",
                    )
                    sentNote = "اتبعت طلب الموقع. النتيجة هتوصلك على تيليجرام والإيميل."
                })
                if (sentNote.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(sentNote, color = VigilColors.Ok, style = MaterialTheme.typography.bodySmall)
                }
                lastKnown?.let { location ->
                    Spacer(Modifier.height(8.dp))
                    GhostButton("افتح في الخرائط") {
                        runCatching {
                            context.startActivity(
                                Intent(
                                    Intent.ACTION_VIEW,
                                    Uri.parse("https://maps.google.com/?q=${location.latitude},${location.longitude}"),
                                ),
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        VigilCard(Modifier.fillMaxWidth()) {
            Column {
                SectionTitle("سجل الموقع", "${history.size}")
                Spacer(Modifier.height(4.dp))
                Text(
                    "آخر مواقع التليفون سجلها وهو بيجيب موقع لسبب تاني، محفوظة مشفرة على التليفون بس وبتتمسح لوحدها بعد 30 يوم.",
                    color = VigilColors.TextTertiary,
                    style = MaterialTheme.typography.bodySmall,
                )
                if (historyError.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(historyError, color = VigilColors.Warn, style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(10.dp))
                if (history.isEmpty() && historyError.isEmpty()) {
                    Text(
                        "مفيش مواقع متسجلة لسه. أول ما التليفون يجيب موقع، هيظهر هنا.",
                        color = VigilColors.TextSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    history.take(20).forEach { entry ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickableNoRipple {
                                    runCatching {
                                        context.startActivity(
                                            Intent(
                                                Intent.ACTION_VIEW,
                                                Uri.parse("https://maps.google.com/?q=${entry.latitude},${entry.longitude}"),
                                            ),
                                        )
                                    }
                                }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "https://maps.google.com/?q=${entry.latitude},${entry.longitude}",
                                    color = VigilColors.Text,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                Text(
                                    buildString {
                                        append(LocationHistoryPolicy.sourceLabel(entry.source))
                                        entry.accuracyMeters?.let { append(" — الدقة: ${it.toInt()} متر") }
                                    },
                                    color = VigilColors.TextTertiary,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            Text(
                                SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(entry.at)),
                                color = VigilColors.TextTertiary,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Divider()
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(VigilColors.Surface2)
                            .clickableNoRipple { showClearHistory = true }
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Clear, contentDescription = null, tint = VigilColors.Bad, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("مسح سجل الموقع", color = VigilColors.Bad, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }

        Spacer(Modifier.height(90.dp))
    }

    if (showClearHistory) {
        AlertDialog(
            onDismissRequest = { showClearHistory = false },
            containerColor = VigilColors.Surface1,
            titleContentColor = VigilColors.Text,
            textContentColor = VigilColors.TextSecondary,
            title = { Text("مسح سجل الموقع؟") },
            text = { Text("كل المواقع المتسجلة هتتمسح من التليفون، ومش هينفع ترجع.") },
            confirmButton = {
                TextButton(onClick = {
                    runCatching {
                        LocationHistory.clear(context)
                        LocationHistory.entries(context)
                    }.onSuccess {
                        history = it
                        historyError = ""
                    }.onFailure {
                        historyError = "تعذر مسح سجل الموقع."
                    }
                    showClearHistory = false
                }) { Text("مسح", color = VigilColors.Bad) }
            },
            dismissButton = {
                TextButton(onClick = { showClearHistory = false }) { Text("إلغاء") }
            },
        )
    }
}
