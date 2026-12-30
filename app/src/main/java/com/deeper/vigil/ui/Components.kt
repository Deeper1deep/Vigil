package com.deeper.vigil.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.deeper.vigil.ui.theme.VigilColors

val CardShape = RoundedCornerShape(16.dp)
val TileShape = RoundedCornerShape(12.dp)
val ChipShape = RoundedCornerShape(8.dp)

/** Flat panel. [rail] draws the state stripe on the start edge (right side in Arabic). */
@Composable
fun VigilCard(
    modifier: Modifier = Modifier,
    rail: Color? = null,
    content: @Composable () -> Unit,
) {
    Box(
        modifier
            .clip(CardShape)
            .background(VigilColors.Surface1)
            .drawBehind {
                if (rail != null) {
                    val w = 4.dp.toPx()
                    val x = if (layoutDirection == LayoutDirection.Rtl) size.width - w else 0f
                    drawRect(rail, topLeft = Offset(x, 0f), size = Size(w, size.height))
                }
            }
            .padding(16.dp)
    ) { content() }
}

/** A named screen division: title on the background, its content in one panel. */
@Composable
fun Section(title: String, trailing: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 24.dp)) {
        SectionTitle(title, trailing)
        Spacer(Modifier.height(8.dp))
        VigilCard(Modifier.fillMaxWidth()) { Column(content = content) }
    }
}

@Composable
fun IconTile(icon: ImageVector, tint: Color, background: Color, size: Int = 40) {
    Box(
        Modifier.size(size.dp).clip(TileShape).background(background),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size((size / 2).dp))
    }
}

@Composable
fun StatusChip(text: String, tone: Color, filled: Boolean = true) {
    Box(
        Modifier
            .clip(ChipShape)
            .background(if (filled) tone.copy(alpha = 0.14f) else VigilColors.Surface2)
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(text, color = if (filled) tone else VigilColors.TextSecondary, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
fun SectionTitle(text: String, trailing: String? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text,
            color = VigilColors.Text,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f),
        )
        if (trailing != null) {
            Text(trailing, color = VigilColors.TextSecondary, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** The single emphasised action of a screen. */
@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, enabled: Boolean = true) {
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(TileShape)
            .background(if (enabled) VigilColors.Primary else VigilColors.Surface3)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (enabled) VigilColors.Bg else VigilColors.TextSecondary, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun GhostButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tone: Color = VigilColors.Text,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .heightIn(min = 48.dp)
            .clip(TileShape)
            .background(VigilColors.Surface3)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (enabled) tone else VigilColors.TextSecondary, style = MaterialTheme.typography.titleMedium)
    }
}

/** Full-width secondary action. */
@Composable
fun SecondaryButton(
    text: String,
    enabled: Boolean = true,
    tone: Color = VigilColors.Text,
    onClick: () -> Unit,
) = GhostButton(text, Modifier.fillMaxWidth(), enabled, tone, onClick)

@Composable
fun ToggleRow(title: String, checked: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = { onToggle() }),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = VigilColors.Text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null)
    }
}

/** A settings group: tappable header with its current state, content underneath when open. */
@Composable
fun SettingsGroup(
    title: String,
    status: String,
    open: Boolean,
    onToggle: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .clip(CardShape)
            .background(VigilColors.Surface1)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 72.dp)
                .background(if (open) VigilColors.Surface2 else VigilColors.Surface1)
                .clickable(onClickLabel = if (open) "اقفل" else "افتح", onClick = onToggle)
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, color = VigilColors.Text, style = MaterialTheme.typography.titleMedium)
                Text(status, color = VigilColors.TextSecondary, style = MaterialTheme.typography.bodySmall)
            }
            Icon(
                if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = VigilColors.TextSecondary,
            )
        }
        if (open) Column(Modifier.padding(16.dp), content = content)
    }
}

/** Splits one screen into views. */
@Composable
fun SegmentedTabs(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(TileShape).background(VigilColors.Surface1)) {
        labels.forEachIndexed { index, label ->
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(TileShape)
                    .background(if (index == selected) VigilColors.Surface3 else VigilColors.Surface1)
                    .selectable(selected = index == selected, role = Role.Tab, onClick = { onSelect(index) }),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    color = if (index == selected) VigilColors.Text else VigilColors.TextSecondary,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
    }
}

@Composable
fun RowSpacer(height: Int) = Box(Modifier.height(height.dp))

@Composable
fun Divider() = Box(Modifier.fillMaxWidth().height(1.dp).background(VigilColors.Line))

@Composable
fun StatRow(items: List<Pair<String, String>>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { (label, value) -> StatusChip("$label $value", VigilColors.TextSecondary, filled = false) }
    }
}

/** A click target with no ripple, so cards and tiles stay flat like the design. */
@Composable
fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    return this.clickable(interactionSource = source, indication = null, onClick = onClick)
}

/** Plain app background: depth comes from the surface steps, not from glows. */
@Composable
fun VigilBackground(content: @Composable BoxScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(VigilColors.Bg), content = content)
}

/** Screen title used by every tab, with an optional end-side status or action. */
@Composable
fun ScreenHeader(title: String, subtitle: String? = null, trailing: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(top = 16.dp).heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = VigilColors.Text, style = MaterialTheme.typography.headlineMedium)
            if (subtitle != null) {
                Text(subtitle, color = VigilColors.TextSecondary, style = MaterialTheme.typography.bodySmall)
            }
        }
        trailing?.invoke()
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
    Column(Modifier.fillMaxWidth().background(VigilColors.Surface1)) {
        Divider()
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            TABS.forEachIndexed { index, (label, icon) ->
                val on = selected == index
                Column(
                    Modifier
                        .weight(1f)
                        .heightIn(min = 56.dp)
                        .selectable(selected = on, role = Role.Tab, onClick = { onSelect(index) }),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box(
                        Modifier
                            .size(width = 56.dp, height = 32.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (on) VigilColors.Primary.copy(alpha = 0.18f) else Color.Transparent),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(icon, contentDescription = null, tint = if (on) VigilColors.Primary else VigilColors.TextSecondary)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        label,
                        color = if (on) VigilColors.Text else VigilColors.TextSecondary,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
    }
}
