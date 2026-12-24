package com.deeper.vigil.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.deeper.vigil.data.EventLog
import com.deeper.vigil.ui.theme.VigilColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Everything that happened on the phone, newest first, with who caused it. */
@Composable
fun LogScreen() {
    val context = LocalContext.current
    val entries = EventLog(context).list()
    val dayFormat = SimpleDateFormat("d MMM", Locale.getDefault())
    val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
    ) {
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(
                "السجل",
                color = VigilColors.Text,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
            StatusChip("${entries.size} حدث", VigilColors.TextSecondary, filled = false)
        }
        Spacer(Modifier.height(14.dp))

        if (entries.isEmpty()) {
            VigilCard(Modifier.fillMaxWidth()) {
                Column {
                    Text("لسه مفيش حاجة", color = VigilColors.Text, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "أي محاولة فتح، تغيير شريحة، أو أمر من التليجرام هيظهر هنا بوقته ومين عمله.",
                        color = VigilColors.TextTertiary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        } else {
            VigilCard(Modifier.fillMaxWidth()) {
                Column {
                    entries.forEachIndexed { index, entry ->
                        if (index > 0) Divider()
                        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(entry.title, color = VigilColors.Text, style = MaterialTheme.typography.titleMedium)
                                if (entry.detail.isNotEmpty()) {
                                    Text(entry.detail, color = VigilColors.TextTertiary, style = MaterialTheme.typography.bodySmall)
                                }
                                Text(
                                    entry.actor,
                                    color = VigilColors.TextTertiary,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Normal,
                                )
                            }
                            Column {
                                Text(
                                    timeFormat.format(Date(entry.at)),
                                    color = VigilColors.TextSecondary,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                Text(
                                    dayFormat.format(Date(entry.at)),
                                    color = VigilColors.TextTertiary,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(90.dp))
    }
}
