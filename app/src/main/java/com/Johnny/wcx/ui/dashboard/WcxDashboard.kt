package com.Johnny.wcx.ui.dashboard

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// The standalone app doesn't have access to the host's theme preferences.
internal val LocalDashboardCustomColors = staticCompositionLocalOf { false }

// Only the five root pages use these. Detail routes do not inherit the pager inset or back action.
internal val LocalDashboardBarSpace = staticCompositionLocalOf { 0.dp }
internal val LocalDashboardBack = staticCompositionLocalOf<(() -> Unit)?> { null }

internal object Dashboard {
    val dark @Composable get() = MaterialTheme.colorScheme.surface.luminance() < .5f
    val themed @Composable get() = dark || LocalDashboardCustomColors.current
    val canvas @Composable get() = if (themed) MaterialTheme.colorScheme.surface else Color(0xFFF4F6FA)
    val card @Composable get() = if (themed) MaterialTheme.colorScheme.surfaceContainerLow else Color.White
    val ink @Composable get() = if (themed) MaterialTheme.colorScheme.onSurface else Color(0xFF16223A)
    val muted @Composable get() = if (themed) MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFF54647D)
    val line @Composable get() = if (themed) MaterialTheme.colorScheme.outlineVariant else Color(0xFFE7ECF5)
    val track @Composable get() = if (themed) MaterialTheme.colorScheme.surfaceContainerHigh else Color(0xFFE9ECF3)
    val accent @Composable get() = if (themed) MaterialTheme.colorScheme.primary else Color(0xFF326CF5)
    val active @Composable get() = if (themed) MaterialTheme.colorScheme.primary else Color(0xFF1657E7)
    val pill @Composable get() = if (themed) MaterialTheme.colorScheme.primaryContainer else Color(0xFFE8EFFF)
    val onPill @Composable get() = if (themed) MaterialTheme.colorScheme.onPrimaryContainer else active
}

internal enum class Tile(val foreground: Color, val background: Color, val night: Color) {
    Blue(Color(0xFF1657E7), Color(0xFFE8EFFF), Color(0xFFA5C3FF)),
    Purple(Color(0xFF7045F3), Color(0xFFF1EDFF), Color(0xFFC8B8FF)),
    Green(Color(0xFF007D62), Color(0xFFE1F6EF), Color(0xFF74DFC2)),
    Orange(Color(0xFFAB5700), Color(0xFFFFF1DB), Color(0xFFFFC280)),
    Red(Color(0xFFBD313E), Color(0xFFFFE9ED), Color(0xFFFFA6AE));

    val tint @Composable get() = if (Dashboard.dark) night else foreground
    val fill @Composable get() = if (Dashboard.dark) night.copy(alpha = .15f) else background
}

@Composable
internal fun DashboardPage(
    title: String,
    state: LazyListState = rememberLazyListState(),
    brand: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
    content: LazyListScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize().background(Dashboard.canvas)) {
        DashboardHeader(title, brand = brand, actions = actions)
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            state = state,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 20.dp + LocalDashboardBarSpace.current),
            content = content,
        )
    }
}

@Composable
internal fun DashboardHeader(
    title: String,
    brand: Boolean = false,
    onBack: (() -> Unit)? = LocalDashboardBack.current,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = if (onBack == null) 18.dp else 12.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            DashboardButton(WcxIcons.ChevronLeft, "返回", onBack, width = 36.dp)
        }
        if (brand) {
            val blue = Dashboard.accent
            val onBlue = if (Dashboard.themed) MaterialTheme.colorScheme.onPrimary else Color.White
            Canvas(Modifier.size(30.dp).background(blue, RoundedCornerShape(10.dp))) {
                val w = size.width
                val pts = listOf(.23f to .34f, .37f to .67f, .5f to .34f, .64f to .67f, .79f to .34f)
                pts.zipWithNext { a, b ->
                    drawLine(onBlue, Offset(a.first * w, a.second * w), Offset(b.first * w, b.second * w), w * .11f, StrokeCap.Round)
                }
            }
            Spacer(Modifier.width(11.dp))
        }
        Text(
            title, Modifier.weight(1f).padding(bottom = 3.dp), color = Dashboard.ink,
            fontSize = if (onBack == null) 24.sp else 20.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.sp,
            lineHeight = 32.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        actions()
    }
}

@Composable
internal fun DashboardButton(icon: ImageVector, label: String, onClick: () -> Unit, width: Dp = 48.dp) {
    Box(
        Modifier.size(width, 48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, Modifier.size(22.dp), tint = Dashboard.ink)
    }
}

/** Homepage layout toggle: the icon and short label both describe the destination. */
@Composable
internal fun DashboardLayoutShortcut(toSinglePage: Boolean, onClick: () -> Unit) {
    val label = if (toSinglePage) "单页" else "五页"
    val shape = RoundedCornerShape(9.dp)
    Box(
        Modifier.heightIn(min = 48.dp).widthIn(min = 52.dp)
            .clip(shape)
            .clickable(role = Role.Button, onClickLabel = "切到${label}模式", onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.background(Dashboard.pill.copy(alpha = .50f), shape)
                .border(1.dp, Dashboard.line, shape)
                .heightIn(min = 32.dp).padding(horizontal = 7.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                if (toSinglePage) WcxIcons.LayoutGrid else WcxIcons.PageWithBottomBar,
                null, Modifier.size(15.dp), tint = Dashboard.onPill,
            )
            Text(label, fontSize = 12.sp, lineHeight = 17.sp, maxLines = 1,
                color = Dashboard.onPill, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
internal fun DashboardSection(
    label: String,
    first: Boolean = false,
    action: String? = null,
    badge: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = if (first) 36.dp else 50.dp)
            .padding(start = 3.dp, top = if (first) 0.dp else 2.dp, bottom = if (first) 12.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (badge == null) {
            Text(label, Modifier.weight(1f), color = Dashboard.ink, fontSize = 16.sp, lineHeight = 22.sp,
                letterSpacing = 0.sp, fontWeight = FontWeight.SemiBold)
        } else {
            FlowRow(
                Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label, color = Dashboard.ink, fontSize = 16.sp, lineHeight = 22.sp,
                    letterSpacing = 0.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    badge, Modifier.background(Dashboard.track, RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    color = Dashboard.muted, fontSize = 12.sp, lineHeight = 16.sp,
                    fontWeight = FontWeight.Medium, letterSpacing = 0.sp,
                )
            }
        }
        if (action != null && onAction != null) {
            Row(
                Modifier.clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClick = onAction)
                    .padding(horizontal = 4.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(action, color = Dashboard.active, fontSize = 13.sp, lineHeight = 18.sp)
                Icon(WcxIcons.ChevronRight, null, Modifier.size(14.dp), tint = Dashboard.active)
            }
        }
    }
}

@Composable
internal fun DashboardCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Dashboard.card), content = content)
}

@Composable
internal fun DashboardTile(icon: ImageVector, tile: Tile, size: Dp = 34.dp, iconSize: Dp = 19.dp) {
    Box(Modifier.size(size).background(tile.fill, RoundedCornerShape(size * .33f)), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(iconSize), tint = tile.tint)
    }
}

@Composable
internal fun DashboardDivider(inset: Dp = 59.dp) {
    Spacer(Modifier.padding(start = inset).fillMaxWidth().height(1.dp).background(Dashboard.line))
}

// Independent hit targets: opening the detail page must never flip the switch.
@Composable
internal fun DashboardRow(
    title: String,
    icon: ImageVector,
    tile: Tile = Tile.Blue,
    summary: String? = null,
    value: String? = null,
    divider: Boolean = false,
    arrow: Boolean = true,
    toggle: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    if (divider) DashboardDivider()
    Row(
        Modifier.fillMaxWidth().heightIn(min = (if (summary == null) 56 else 64).dp - if (divider) 1.dp else 0.dp)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DashboardTile(icon, tile)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).padding(top = 6.dp, bottom = 9.dp)) {
            Text(title, color = Dashboard.ink, fontSize = 15.sp, lineHeight = 21.sp,
                letterSpacing = 0.sp, fontWeight = FontWeight.SemiBold)
            if (summary != null) {
                Spacer(Modifier.height(2.dp))
                Text(summary, color = Dashboard.muted, fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.sp)
            }
        }
        if (value != null) {
            Text(value, Modifier.padding(horizontal = 4.dp).widthIn(max = 132.dp), color = Dashboard.muted, fontSize = 13.sp,
                lineHeight = 18.sp, overflow = TextOverflow.Ellipsis, maxLines = 2)
        }
        if (arrow) Icon(WcxIcons.ChevronRight, null, Modifier.size(16.dp), tint = Dashboard.muted)
        if (toggle != null) {
            if (arrow) Spacer(Modifier.width(8.dp))
            toggle()
        }
    }
}

@Composable
internal fun DashboardSwitch(
    label: String,
    checked: Boolean,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    Box(
        Modifier.size(48.dp).alpha(if (enabled) 1f else .48f)
            .semantics { contentDescription = label }
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Box(
            Modifier.size(44.dp, 26.dp)
                .background(if (checked) Dashboard.accent else Dashboard.muted.copy(alpha = .36f), CircleShape)
                .padding(3.dp),
            contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            val thumb = if (checked && Dashboard.themed) MaterialTheme.colorScheme.onPrimary else Color.White
            Spacer(Modifier.size(20.dp).background(thumb, CircleShape))
        }
    }
}

@Composable
internal fun DashboardSegments(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = 12.dp).background(Dashboard.track, RoundedCornerShape(14.dp))
            .padding(3.dp).selectableGroup(),
    ) {
        labels.forEachIndexed { index, label ->
            val active = index == selected
            Box(
                Modifier.weight(1f).heightIn(min = 38.dp).clip(RoundedCornerShape(11.dp))
                    .background(if (active) Dashboard.card else Color.Transparent)
                    .selectable(active, role = Role.Tab) { onSelect(index) }.padding(vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp,
                    color = if (active) Dashboard.active else Dashboard.muted)
            }
        }
    }
}

@Composable
internal fun DashboardNav(
    tabs: List<Pair<String, ImageVector>>,
    selected: Int,
    modifier: Modifier = Modifier,
    onSelect: (Int) -> Unit,
) {
    Column(modifier.fillMaxWidth()) {
        DashboardDivider(0.dp)
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp).selectableGroup()) {
            tabs.forEachIndexed { index, (label, icon) ->
                val active = index == selected
                Column(
                    Modifier.weight(1f).heightIn(min = 65.dp)
                        .selectable(active, role = Role.Tab) { onSelect(index) }.padding(top = 10.dp, bottom = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(
                        Modifier.widthIn(max = 52.dp).fillMaxWidth().height(31.dp)
                            .background(if (active) Dashboard.pill else Color.Transparent, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(icon, null, Modifier.size(21.dp), tint = if (active) Dashboard.onPill else Dashboard.muted)
                    }
                    Text(label, color = if (active) Dashboard.active else Dashboard.muted,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
