package com.deeper.vigil.ui

import android.content.Context
import android.location.Location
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.deeper.vigil.location.LiveLocation
import com.deeper.vigil.location.LocationAccessState
import com.deeper.vigil.location.LocationHelper
import com.deeper.vigil.location.LocationHistory
import com.deeper.vigil.location.LocationHistoryPolicy
import com.deeper.vigil.notify.AlertDispatcher
import com.deeper.vigil.ui.theme.VigilColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class LocationScreenState(
    val lastKnown: Location?,
    val history: List<LocationHistory.Entry>,
    val access: LocationAccessState,
    val liveRunning: Boolean,
)

private suspend fun loadLocationScreenState(context: Context): LocationScreenState =
    withContext(Dispatchers.IO) {
        LocationScreenState(
            lastKnown = runCatching { LocationHelper.lastKnown(context) }.getOrNull(),
            history = runCatching { LocationHistory.entries(context) }.getOrDefault(emptyList()),
            access = LocationHelper.accessState(context),
            liveRunning = LiveLocation.running,
        )
    }

/**
 * The location tab: what the phone last knew, an explicit request button, and the
 * encrypted location history. Opening this screen sends nothing on its own; only the
 * buttons here trigger a fix and an alert.
 */
@Composable
fun LocationScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current

    var lastKnown by remember { mutableStateOf<Location?>(null) }
    var history by remember { mutableStateOf<List<LocationHistory.Entry>>(emptyList()) }
    var access by remember { mutableStateOf(LocationHelper.accessState(context)) }
    var liveRunning by remember { mutableStateOf(LiveLocation.running) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var showClearDialog by remember { mutableStateOf(false) }

    suspend fun refresh() {
        val state = loadLocationScreenState(context)
        lastKnown = state.lastKnown
        history = state.history
        access = state.access
        liveRunning = state.liveRunning
    }

    LaunchedEffect(Unit) { refresh() }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
    ) {
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "الموقع",
                color = VigilColors.Text,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
            StatusChip(
                when (access) {
                    LocationAccessState.AVAILABLE -> "الموقع متاح"
                    LocationAccessState.PERMISSION_DENIED -> "محتاج صلاحية الموقع"
                    LocationAccessState.LOCATION_DISABLED -> "خدمات الموقع مقفولة"
                },
                if (access == LocationAccessState.AVAILABLE) VigilColors.Ok else VigilColors.Warn,
            )
            Spacer(Modifier.width(8.dp))
            Row(
                Modifier
                    .clickableNoRipple {
                        if (!busy) {
                            scope.launch { refresh() }
                        }
                    }
                    .padding(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Filled.Refresh,
                    contentDescription = "تحديث",
                    tint = VigilColors.TextSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        VigilCard(Modifier.fillMaxWidth()) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconTile(
                        Icons.Filled.LocationOn,
                        VigilColors.Ok,
                        VigilColors.Ok.copy(alpha = 0.12f),
                        40,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            "آخر موقع معروف",
                            color = VigilColors.Text,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            "الموقع اللي التليفون حصل عليه آخر مرة — مش موقع لايف.",
                            color = VigilColors.TextTertiary,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    LocationHelper.describe(lastKnown),
                    color = VigilColors.TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(12.dp))
                PrimaryButton(
                    text = if (busy) "جاري تحديد الموقع…" else "اطلب الموقع دلوقتي",
                    enabled = !busy,
                    onClick = {
                        if (!busy) {
                            busy = true
                            status = "جاري تحديد الموقع وإرساله…"
                            scope.launch {
                                val note = withContext(Dispatchers.IO) {
                                    val currentAccess = LocationHelper.accessState(context)
                                    val fix = if (currentAccess == LocationAccessState.AVAILABLE) {
                                        LocationHelper.fresh(context, 15_000, source = "fresh")
                                    } else {
                                        null
                                    }
                                    val chosen = fix ?: runCatching {
                                        LocationHelper.lastKnown(context)
                                    }.getOrNull()
                                    val text = LocationHelper.describe(chosen)
                                    runCatching {
                                        AlertDispatcher.dispatch(context, "طلب الموقع", text, "انت")
                                    }
                                    when {
                                        fix != null ->
                                            "اتبعت الموقع الحالي على قنوات التنبيه المفعّلة."
                                        currentAccess == LocationAccessState.PERMISSION_DENIED ->
                                            "صلاحية الموقع مش ممنوحة، فاتبعت آخر موقع محفوظ بدل الموقع الحالي."
                                        currentAccess == LocationAccessState.LOCATION_DISABLED ->
                                            "خدمات الموقع مقفولة، فاتبعت آخر موقع محفوظ بدل الموقع الحالي."
                                        else ->
                                            "مفيش موقع حديث اتوصل في الوقت المحدد، فاتبعت آخر موقع محفوظ."
                                    }
                                }
                                status = note
                                refresh()
                                busy = false
                            }
                        }
                    },
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                    GhostButton(
                        if (liveRunning) "إيقاف التتبع المباشر" else "تتبع مباشر 15 دقيقة",
                    ) {
                        if (liveRunning) {
                            LiveLocation.stop(context)
                            liveRunning = false
                            status = "التتبع المباشر اتوقف."
                        } else {
                            status = when (LiveLocation.start(context)) {
                                LiveLocation.StartResult.STARTED -> {
                                    liveRunning = true
                                    "بدأ التتبع المباشر: نقطة كل 30 ثانية لمدة 15 دقيقة."
                                }
                                LiveLocation.StartResult.ALREADY_RUNNING -> {
                                    liveRunning = true
                                    "التتبع المباشر شغال، واتمدد 15 دقيقة كمان."
                                }
                                LiveLocation.StartResult.PERMISSION_DENIED -> {
                                    liveRunning = false
                                    "محتاج صلاحية الموقع الأول عشان التتبع المباشر يشتغل."
                                }
                                LiveLocation.StartResult.LOCATION_DISABLED -> {
                                    liveRunning = false
                                    "فعّل خدمات الموقع على التليفون الأول."
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    if (status.isNotEmpty()) status
                    else "الشاشة دي مش بتبعت حاجة لوحدها؛ الضغط على زر الطلب هو اللي يجيب الموقع ويبعته.",
                    color = if (status.isNotEmpty()) VigilColors.TextSecondary else VigilColors.TextTertiary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        VigilCard(Modifier.fillMaxWidth()) {
            Column {
                SectionTitle("سجل المواقع المشفر", "${history.size} نقطة")
                Spacer(Modifier.height(6.dp))
                Text(
                    "آخر 200 نقطة كحد أقصى، وبتتمسح لوحدها بعد 30 يوم. محفوظة مشفرة على التليفون بس.",
                    color = VigilColors.TextTertiary,
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(10.dp))
                if (history.isEmpty()) {
                    Text(
                        "مفيش مواقع متسجلة لسه. أول ما التليفون يجيب موقع، هيظهر هنا.",
                        color = VigilColors.TextSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    history.forEachIndexed { index, entry ->
                        if (index > 0) Divider()
                        val time = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(entry.at))
                        val mapsLink = "https://maps.google.com/?q=${entry.latitude},${entry.longitude}"
                        Column(Modifier.fillMaxWidth().padding(vertical = 9.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    LocationHistoryPolicy.sourceLabel(entry.source),
                                    color = VigilColors.Text,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    time,
                                    color = VigilColors.TextTertiary,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            entry.accuracyMeters?.let { accuracy ->
                                Text(
                                    "الدقة: ${accuracy.toInt()} متر",
                                    color = VigilColors.TextTertiary,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            Text(
                                mapsLink,
                                color = VigilColors.Primary,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.clickableNoRipple {
                                    runCatching { uriHandler.openUri(mapsLink) }
                                },
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier
                            .clickableNoRipple { showClearDialog = true }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Filled.Clear,
                            contentDescription = null,
                            tint = VigilColors.Bad,
                            modifier = Modifier.size(17.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "مسح سجل الموقع",
                            color = VigilColors.Bad,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(90.dp))
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            containerColor = VigilColors.Surface1,
            titleContentColor = VigilColors.Text,
            textContentColor = VigilColors.TextSecondary,
            title = { Text("مسح سجل الموقع؟") },
            text = { Text("كل المواقع المتسجلة هتتمسح من التليفون، ومش هينفع ترجع.") },
            confirmButton = {
                TextButton(onClick = {
                    showClearDialog = false
                    scope.launch {
                        withContext(Dispatchers.IO) { LocationHistory.clear(context) }
                        refresh()
                        status = "سجل الموقع اتمسح."
                    }
                }) { Text("مسح", color = VigilColors.Bad) }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) { Text("إلغاء") }
            },
        )
    }
}
