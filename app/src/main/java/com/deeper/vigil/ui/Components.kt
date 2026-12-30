package com.deeper.vigil.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.deeper.vigil.ui.theme.VigilColors

val CardShape = RoundedCornerShape(24.dp)
val TileShape = RoundedCornerShape(14.dp)
val ChipShape = RoundedCornerShape(10.dp)

/** The one card style every screen uses. */
@Composable
fun VigilCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(
        modifier
            .clip(CardShape)
            .background(Brush.verticalGradient(listOf(VigilColors.Surface1, Color(0xFF111925))))
            .border(1.dp, VigilColors.Line, CardShape)
            .padding(16.dp)
    ) { content() }
}

@Composable
fun IconTile(
    icon: ImageVector,
    tint: Color,
    background: Color,
    size: Int = 44,
) {
    Box(
        Modifier
            .size(size.dp)
            .clip(TileShape)
            .background(background)
            .border(1.dp, tint.copy(alpha = 0.22f), TileShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size((size * 0.48f).dp))
    }
}

@Composable
fun StatusChip(text: String, tone: Color, filled: Boolean = true) {
    Box(
        Modifier
            .clip(ChipShape)
            .background(if (filled) tone.copy(alpha = 0.12f) else VigilColors.Surface2)
            .border(1.dp, if (filled) tone.copy(alpha = 0.30f) else VigilColors.Line, ChipShape)
            .padding(horizontal = 11.dp, vertical = 6.dp)
    ) {
        Text(text, color = if (filled) tone else VigilColors.TextSecondary, style = androidx.compose.material3.MaterialTheme.typography.labelSmall)
    }
}

@Composable
fun SectionTitle(text: String, trailing: String? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text,
            color = VigilColors.Text,
            style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f),
        )
        if (trailing != null) {
            Text(trailing, color = VigilColors.TextTertiary, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, enabled: Boolean = true) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(54.dp)
            .clip(RoundedCornerShape(17.dp))
            .background(
                if (enabled) Brush.horizontalGradient(listOf(VigilColors.Primary, Color(0xFF3B7BEA)))
                else Brush.horizontalGradient(listOf(VigilColors.Surface3, VigilColors.Surface3))
            )
            .clickableNoRipple(onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (enabled) Color.White else VigilColors.TextTertiary, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun GhostButton(text: String, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(15.dp))
            .background(VigilColors.Surface2)
            .border(1.dp, VigilColors.Line, RoundedCornerShape(15.dp))
            .clickableNoRipple(onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = VigilColors.Text, style = androidx.compose.material3.MaterialTheme.typography.labelSmall)
    }
}

@Composable
fun RowSpacer(height: Int) = Box(Modifier.height(height.dp))

@Composable
fun Divider() = Box(
    Modifier
        .fillMaxWidth()
        .height(1.dp)
        .background(VigilColors.Line)
)

@Composable
fun StatRow(items: List<Pair<String, String>>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { (label, value) ->
            Row(
                Modifier
                    .clip(ChipShape)
                    .background(VigilColors.Surface2)
                    .border(1.dp, VigilColors.Line, ChipShape)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label, color = VigilColors.TextTertiary, style = androidx.compose.material3.MaterialTheme.typography.labelSmall)
                Text("  $value", color = VigilColors.TextSecondary, style = androidx.compose.material3.MaterialTheme.typography.labelSmall)
            }
        }
    }
}

/** A click target with no ripple, so cards and tiles stay flat like the design. */
@Composable
fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    return this.clickable(interactionSource = source, indication = null, onClick = onClick)
}

/** App background: base color with two very soft brand glows. No blur, one Canvas. */
@Composable
fun VigilBackground(content: @Composable BoxScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(VigilColors.Bg)) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(VigilColors.Primary.copy(alpha = 0.16f), Color.Transparent),
                    center = Offset(size.width * 0.92f, -size.height * 0.04f),
                    radius = size.width * 0.85f,
                ),
                radius = size.width * 0.85f,
                center = Offset(size.width * 0.92f, -size.height * 0.04f),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(VigilColors.Accent.copy(alpha = 0.09f), Color.Transparent),
                    center = Offset(-size.width * 0.05f, size.height * 0.38f),
                    radius = size.width * 0.75f,
                ),
                radius = size.width * 0.75f,
                center = Offset(-size.width * 0.05f, size.height * 0.38f),
            )
        }
        content()
    }
}

/** Screen title header used by every tab: title 24sp/700 + optional subtitle. */
@Composable
fun ScreenHeader(title: String, subtitle: String? = null) {
    Column {
        Text(
            title,
            color = VigilColors.Text,
            style = androidx.compose.material3.MaterialTheme.typography.headlineMedium,
        )
        if (subtitle != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                subtitle,
                color = VigilColors.TextSecondary,
                style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/** Circular protection score ring, Primary arc on Surface3 track. */
@Composable
fun ScoreRing(score: Int, modifier: Modifier = Modifier) {
    Box(modifier.size(96.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 10.dp.toPx()
            val inset = stroke / 2
            drawArc(
                color = VigilColors.Surface3,
                startAngle = -90f, sweepAngle = 360f, useCenter = false,
                topLeft = Offset(inset, inset),
                size = Size(size.width - stroke, size.height - stroke),
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
            drawArc(
                brush = Brush.sweepGradient(listOf(VigilColors.Primary, VigilColors.Accent)),
                startAngle = -90f, sweepAngle = 360f * (score.coerceIn(0, 100) / 100f),
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = Size(size.width - stroke, size.height - stroke),
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                "$score",
                color = VigilColors.Text,
                style = androidx.compose.material3.MaterialTheme.typography.headlineMedium,
            )
            Text(
                "نقاط الحماية",
                color = VigilColors.TextTertiary,
                style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/** The five top-level tabs, in order. One list so labels/icons/order never drift. */
private val TABS: List<Pair<String, ImageVector>> = listOf(
    "الرئيسية" to Icons.Filled.Home,
    "الموقع" to Icons.Filled.LocationOn,
    "السجل" to Icons.Filled.List,
    "التحكم" to Icons.Filled.Send,
    "الإعدادات" to Icons.Filled.Settings,
)

@Composable
fun BottomNav(selected: Int, onSelect: (Int) -> Unit) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(26.dp))
                .background(VigilColors.Surface1)
                .border(1.dp, VigilColors.Line, RoundedCornerShape(26.dp))
                .padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TABS.forEachIndexed { index, (label, icon) ->
                NavItem(label, icon, selected == index) { onSelect(index) }
            }
        }
    }
}

@Composable
private fun NavItem(label: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit) {
    if (selected) {
        Row(
            Modifier
                .height(48.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Brush.horizontalGradient(listOf(VigilColors.Primary, VigilColors.Accent)))
                .clickableNoRipple(onClick)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(24.dp))
            Spacer(Modifier.size(8.dp))
            Text(label, color = Color.White, style = androidx.compose.material3.MaterialTheme.typography.labelSmall)
        }
    } else {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .size(width = 48.dp, height = 48.dp)
                .clickableNoRipple(onClick),
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(icon, contentDescription = label, tint = VigilColors.TextTertiary, modifier = Modifier.size(24.dp))
            Text(label, color = VigilColors.TextTertiary, style = androidx.compose.material3.MaterialTheme.typography.labelSmall)
        }
    }
}
