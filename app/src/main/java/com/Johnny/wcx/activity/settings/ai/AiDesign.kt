package com.Johnny.wcx.activity.settings.ai

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.Johnny.wcx.ui.utils.theme.ThemeSettings
import com.Johnny.wcx.ui.dashboard.WcxIcons
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// Keep the assistant palette local: changing the workbench must not recolor WeChat dialogs.
internal object AiTone {
    val themed @Composable get() = ThemeSettings.customColor || MaterialTheme.colorScheme.surface.luminance() < .5f
    val backdrop @Composable get() = if (themed) MaterialTheme.colorScheme.surfaceContainerLow else Color(0xFFF4F6FA)
    val panel @Composable get() = if (themed) MaterialTheme.colorScheme.surface else Color.White
    val ink @Composable get() = if (themed) MaterialTheme.colorScheme.onSurface else Color(0xFF16223A)
    val hint @Composable get() = if (themed) MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFF54647D)
    val accent @Composable get() = if (themed) MaterialTheme.colorScheme.primary else Color(0xFF326CF5)
    val onAccent @Composable get() = if (themed) MaterialTheme.colorScheme.onPrimary else Color.White
    val line @Composable get() = if (themed) MaterialTheme.colorScheme.outlineVariant.copy(alpha = .55f) else Color(0xFFE9ECF3)
    val quiet @Composable get() = if (themed) MaterialTheme.colorScheme.surfaceContainerHighest else Color(0xFFE9EEF5)
}

internal enum class AiTint(private val color: Color, private val pale: Color) {
    BLUE(Color(0xFF245CE0), Color(0xFFEAF0FF)), GREEN(Color(0xFF027C68), Color(0xFFE1F6EF)),
    PURPLE(Color(0xFF7047BD), Color(0xFFF0EBFF)), ORANGE(Color(0xFFAC5014), Color(0xFFFFF0DF));

    val ink @Composable get() = if (AiTone.themed) AiTone.accent else color
    val background @Composable get() = if (AiTone.themed) AiTone.accent.copy(alpha = .12f) else pale
}

private val longDay = DateTimeFormatter.ofPattern("M 月 d 日    EEEE", Locale.CHINA)
private val shortDay = DateTimeFormatter.ofPattern("M 月 d 日", Locale.CHINA)
private val clock = DateTimeFormatter.ofPattern("HH:mm", Locale.CHINA)
internal fun aiDay(day: LocalDate): String = day.format(longDay)
internal fun aiDate(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()
internal fun aiTimestamp(ms: Long, today: LocalDate = LocalDate.now(), labelToday: Boolean = false): String {
    val time = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
    return when (val day = time.toLocalDate()) {
        today -> (if (labelToday) "今天   " else "") + time.format(clock)
        today.minusDays(1) -> "昨天"
        today.plusDays(1) -> "明天 " + time.format(clock)
        else -> if (day.year == today.year) day.format(shortDay) else day.toString()
    }
}

@Composable
internal fun AiPanel(
    modifier: Modifier = Modifier, first: Boolean = true, last: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val top = if (first) 20.dp else 0.dp
    val bottom = if (last) 20.dp else 0.dp
    Surface(modifier.fillMaxWidth(), color = AiTone.panel, contentColor = AiTone.ink,
        shape = RoundedCornerShape(top, top, bottom, bottom)) {
        Column(content = content)
    }
}

@Composable
internal fun AiDivider(start: Dp = 16.dp) {
    HorizontalDivider(Modifier.fillMaxWidth().padding(start = start, end = 16.dp), color = AiTone.line)
}

@Composable
internal fun AiHeading(label: String, compact: Boolean = false, trailing: @Composable (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(start = 3.dp, end = 2.dp, top = if (compact) 4.dp else 8.dp).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f).semantics { heading() }, fontWeight = FontWeight.Bold,
            fontSize = 18.sp, lineHeight = 25.sp, color = AiTone.ink)
        trailing?.invoke()
    }
}

@Composable
internal fun AiHint(label: String, modifier: Modifier = Modifier, lines: Int = Int.MAX_VALUE) {
    Text(label, modifier, color = AiTone.hint, fontSize = 13.sp, lineHeight = 20.sp, maxLines = lines,
        overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun AiChip(label: String, tint: AiTint, compact: Boolean = false, modifier: Modifier = Modifier) {
    Text(label, modifier.background(tint.background, RoundedCornerShape(if (compact) 6.dp else 8.dp))
        .padding(horizontal = if (compact) 7.dp else 10.dp, vertical = if (compact) 2.dp else 4.dp),
        color = tint.ink, fontSize = if (compact) 12.sp else 13.sp, lineHeight = if (compact) 17.sp else 20.sp,
        maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun AiAvatar(url: String, group: Boolean = false, unread: Int = 0, size: Dp = 46.dp) {
    Box {
        Box(Modifier.size(size).clip(if (group) RoundedCornerShape(14.dp) else CircleShape)
            .background(AiTint.BLUE.background), contentAlignment = Alignment.Center) {
            Icon(if (group) WcxIcons.UsersRound else WcxIcons.UserRound, null,
                Modifier.size(size * .56f), tint = AiTint.BLUE.ink)
            if (url.isNotBlank()) AsyncImage(model = url, contentDescription = null,
                modifier = Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        }
        if (unread > 0) Box(Modifier.align(Alignment.TopEnd).size(12.dp)
            .background(Color(0xFFF65765), CircleShape).border(2.dp, AiTone.panel, CircleShape)
            .semantics { contentDescription = "$unread 条未读" })
    }
}

@Composable
internal fun AiSegments(labels: List<String>, selected: Int, choose: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).background(AiTone.quiet).padding(4.dp)
        .selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
        labels.forEachIndexed { index, text ->
            val active = index == selected
            val shape = RoundedCornerShape(11.dp)
            Box(Modifier.weight(1f).then(if (active) Modifier.shadow(2.dp, shape).background(AiTone.panel) else Modifier)
                .clip(shape).selectable(active, role = Role.Tab, onClick = { choose(index) })
                .heightIn(min = 39.dp).padding(horizontal = 3.dp, vertical = 5.dp),
                contentAlignment = Alignment.Center) {
                Text(text, color = if (active) AiTint.BLUE.ink else AiTone.hint, fontSize = 14.sp, lineHeight = 19.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
            }
        }
    }
}

@Composable
private fun AiTile(icon: ImageVector, tint: AiTint) {
    Box(Modifier.size(37.dp).background(tint.background, RoundedCornerShape(13.dp)), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(20.dp), tint.ink)
    }
}

@Composable
internal fun AiLink(
    title: String, icon: ImageVector, subtitle: String? = null, tint: AiTint = AiTint.BLUE,
    trailing: String? = null, minHeight: Dp = if (subtitle == null) 56.dp else 67.dp,
    onClick: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = minHeight)
        .padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        AiTile(icon, tint)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 22.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) AiHint(subtitle)
        }
        if (trailing != null) AiHint(trailing)
        Icon(WcxIcons.ChevronRight, null, Modifier.size(18.dp), AiTone.hint)
    }
}

@Composable
internal fun AiSwitchLine(
    title: String, checked: Boolean, icon: ImageVector? = null, tint: AiTint = AiTint.GREEN,
    onChange: (Boolean) -> Unit,
) {
    val offset by animateDpAsState(if (checked) 18.dp else 0.dp, label = "开关位置")
    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onChange)
        .heightIn(min = if (icon == null) 56.5.dp else 54.5.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (icon != null) AiTile(icon, tint)
        Text(title, Modifier.weight(1f), fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
        Box(Modifier.size(44.dp, 26.dp).background(if (checked) AiTone.accent else AiTone.hint.copy(alpha = .35f),
            CircleShape).padding(3.dp)) {
            Box(Modifier.offset(x = offset).size(20.dp).background(if (checked) AiTone.onAccent else Color.White,
                CircleShape))
        }
    }
}

@Composable
internal fun AiAction(
    label: String, modifier: Modifier = Modifier, icon: ImageVector = WcxIcons.Sparkles,
    enabled: Boolean = true, secondary: Boolean = false, onClick: () -> Unit,
) {
    Button(onClick = onClick, enabled = enabled, modifier = modifier.heightIn(min = 48.dp),
        colors = ButtonDefaults.buttonColors(containerColor = if (secondary) AiTint.BLUE.background else AiTone.accent,
            contentColor = if (secondary) AiTint.BLUE.ink else AiTone.onAccent),
        shape = RoundedCornerShape(14.dp), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 9.dp)) {
        Icon(icon, null, Modifier.size(19.dp))
        Spacer(Modifier.width(7.dp))
        Text(label, fontSize = 15.sp, fontWeight = FontWeight.Bold, lineHeight = 21.sp)
    }
}

@Composable
internal fun AiActions(content: @Composable RowScope.() -> Unit) {
    HorizontalDivider(color = AiTone.line)
    Row(Modifier.fillMaxWidth().background(AiTone.panel).padding(start = 17.dp, end = 17.dp, top = 12.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), content = content)
}
