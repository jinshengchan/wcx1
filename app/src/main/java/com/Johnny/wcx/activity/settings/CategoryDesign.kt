package com.Johnny.wcx.activity.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.Johnny.wcx.ui.dashboard.Dashboard
import com.Johnny.wcx.ui.dashboard.DashboardTile
import com.Johnny.wcx.ui.dashboard.Tile
import com.Johnny.wcx.ui.dashboard.WcxIcons

@Composable
internal fun CategoryDesignScaffold(
    title: String,
    subtitle: String?,
    onBack: () -> Unit,
    searchVisible: Boolean,
    query: String,
    onSearchClick: (() -> Unit)?,
    onQueryChange: (String) -> Unit,
    showEnabledFilter: Boolean,
    onlyEnabled: Boolean,
    onFilterChange: (Boolean) -> Unit,
    listState: LazyListState,
    content: LazyListScope.() -> Unit,
) {
    val searchFocus = remember { FocusRequester() }
    var focusOnOpen by remember(title) { mutableStateOf(false) }
    BoxWithConstraints(
        Modifier.fillMaxSize().background(Dashboard.canvas).windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.TopCenter,
    ) {
        val side = if (maxWidth < 350.dp) 12.dp else 18.dp
        // Leave room for the list when the keyboard is up or the device is in landscape.
        val compact = maxHeight < 420.dp || maxHeight / LocalDensity.current.fontScale < 360.dp
        Column(Modifier.widthIn(max = 680.dp).fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button, onClick = onBack).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(WcxIcons.ArrowRight, "返回", Modifier.size(20.dp).rotate(180f), tint = Dashboard.muted)
                    Spacer(Modifier.width(6.dp))
                    Text("功能", color = Dashboard.muted, fontSize = 14.sp, letterSpacing = 0.sp)
                }
                if (compact) {
                    Text(
                        title, Modifier.weight(1f).padding(horizontal = 8.dp).semantics { heading() },
                        color = Dashboard.ink, fontSize = 18.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                if (onSearchClick != null) {
                    Box(
                        Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) {
                            focusOnOpen = !searchVisible
                            onSearchClick()
                        },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            WcxIcons.Search, if (searchVisible) "收起搜索" else "分类内搜索",
                            Modifier.size(20.dp), tint = Dashboard.active,
                        )
                    }
                }
            }
            if (!compact) {
                Column(Modifier.padding(start = side, end = side, top = 3.dp, bottom = 16.dp)) {
                    Text(
                        title, Modifier.semantics { heading() }, color = Dashboard.ink, fontWeight = FontWeight.Bold,
                        fontSize = 29.sp, lineHeight = 37.sp, letterSpacing = 0.sp,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            subtitle, Modifier.padding(top = 5.dp), color = Dashboard.muted,
                            fontSize = 13.sp, lineHeight = 19.sp, letterSpacing = 0.sp,
                        )
                    }
                }
            }
            if (searchVisible) {
                Box(Modifier.padding(horizontal = side)) {
                    CategorySearch(title, query, onQueryChange, searchFocus)
                }
                LaunchedEffect(title) {
                    // Restoring a category after opening a detail should not bring up the keyboard.
                    if (focusOnOpen) {
                        focusOnOpen = false
                        searchFocus.requestFocus()
                    }
                }
            }
            if (showEnabledFilter && (!searchVisible || query.isBlank())) {
                Row(
                    Modifier.fillMaxWidth().padding(start = side, end = side, top = if (searchVisible) 10.dp else 0.dp)
                        .clip(RoundedCornerShape(13.dp)).background(Dashboard.track).selectableGroup(),
                ) {
                    for (enabled in listOf(false, true)) {
                        val selected = onlyEnabled == enabled
                        Box(
                            Modifier.weight(1f).selectable(selected, role = Role.Tab) { onFilterChange(enabled) }
                                .padding(3.dp).heightIn(min = 38.dp)
                                .background(if (selected) Dashboard.card else Color.Transparent, RoundedCornerShape(10.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                if (enabled) "已启用" else "全部", color = if (selected) Dashboard.active else Dashboard.muted,
                                fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.sp,
                            )
                        }
                    }
                }
            }
            // Keep the caller's exact lazy indices for focused-feature navigation and position restoration.
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                state = listState,
                contentPadding = PaddingValues(start = side, end = side, bottom = 24.dp),
                content = content,
            )
        }
    }
}

@Composable
private fun CategorySearch(title: String, query: String, onQueryChange: (String) -> Unit, focus: FocusRequester) {
    val focusManager = LocalFocusManager.current
    val shape = RoundedCornerShape(14.dp)
    BasicTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = "分类内搜索词" }
            .background(Dashboard.card, shape)
            .border(1.dp, if (Dashboard.themed) Dashboard.line else Color(0xFFD9E5FB), shape),
        textStyle = TextStyle(color = Dashboard.active, fontSize = 16.sp, letterSpacing = 0.sp),
        cursorBrush = SolidColor(Dashboard.active),
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
    ) { field ->
        Row(
            Modifier.heightIn(min = 48.dp).padding(start = 13.dp, end = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(WcxIcons.Search, null, Modifier.size(18.dp), tint = Dashboard.active)
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) {
                    Text(
                        "在${title}内搜索", color = Dashboard.muted, fontSize = 16.sp, letterSpacing = 0.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                field()
            }
            if (query.isNotEmpty()) {
                Box(
                    Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) {
                        onQueryChange("")
                        focus.requestFocus()
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(WcxIcons.X, "清除搜索", Modifier.size(18.dp), tint = Dashboard.muted)
                }
            }
        }
    }
}

@Composable
internal fun CategoryDesignSection(title: String) {
    Text(
        title, Modifier.padding(start = 2.dp, end = 2.dp, top = 16.dp, bottom = 7.dp).semantics { heading() },
        color = Dashboard.ink, fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.sp,
    )
}

@Composable
internal fun CategoryDesignEmpty(message: String = "没有匹配的功能") {
    Text(
        message, Modifier.fillMaxWidth().padding(top = 14.dp).background(Dashboard.card, RoundedCornerShape(18.dp))
            .padding(horizontal = 12.dp, vertical = 24.dp),
        color = Dashboard.muted, fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.sp, textAlign = TextAlign.Center,
    )
}

// Shape each lazy item separately so a long category never needs to compose the entire section.
@Composable
internal fun CategoryDesignCardItem(index: Int, count: Int, content: @Composable ColumnScope.() -> Unit) {
    val top = if (index == 0) 18.dp else 0.dp
    val bottom = if (index == count - 1) 18.dp else 0.dp
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(top, top, bottom, bottom)).background(Dashboard.card)) {
        if (index > 0) {
            Spacer(Modifier.padding(start = 54.dp, end = 12.dp).fillMaxWidth().height(1.dp).background(Dashboard.line))
        }
        content()
    }
}

@Composable
internal fun CategoryDesignRow(
    title: String,
    summary: String?,
    icon: ImageVector,
    tile: Tile = Tile.Blue,
    checked: Boolean? = null,
    switchEnabled: Boolean = true,
    onCheckedChange: ((Boolean) -> Unit)? = null,
    onOpen: (() -> Unit)? = null,
    status: String? = null,
    showStatusSummary: Boolean = false,
    toggleRow: Boolean = false,
) {
    // The whole row toggles only when it has no separate settings destination.
    val rowToggle = toggleRow && onOpen == null && checked != null && switchEnabled && onCheckedChange != null
    val rowModifier = Modifier.fillMaxWidth().then(
        if (rowToggle && checked != null && onCheckedChange != null) {
            Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
        } else Modifier,
    )
    Row(rowModifier.padding(end = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).heightIn(min = 62.dp)
                .then(if (onOpen == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onOpen))
                .padding(start = 12.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DashboardTile(icon, tile, 32.dp, 17.dp)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    title, color = Dashboard.ink, fontWeight = FontWeight.Bold,
                    fontSize = 14.sp, lineHeight = 19.sp, letterSpacing = 0.sp,
                )
                val caption = status?.takeIf { it.isNotBlank() } ?: summary
                if (!caption.isNullOrBlank()) {
                    val paused = !status.isNullOrBlank()
                    val showSummary = paused && !summary.isNullOrBlank() && summary != status
                    Text(
                        caption,
                        Modifier.padding(top = 4.dp).then(
                            if (showSummary && !showStatusSummary) Modifier.semantics { contentDescription = "$caption，$summary" } else Modifier,
                        ),
                        color = when {
                            !paused -> Dashboard.muted
                            Dashboard.dark -> Tile.Purple.night
                            else -> Color(0xFF694688)
                        },
                        fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.sp,
                    )
                    if (showSummary && showStatusSummary) {
                        Text(
                            summary.orEmpty(), Modifier.padding(top = 3.dp), color = Dashboard.muted,
                            fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.sp,
                        )
                    }
                }
            }
        }
        if (checked != null) {
            CategorySwitch(title, checked, switchEnabled && onCheckedChange != null, onCheckedChange, interactive = !rowToggle)
        }
        if (onOpen != null) {
            Box(
                Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onOpen),
                contentAlignment = Alignment.Center,
            ) {
                Icon(WcxIcons.ChevronRight, "进入${title}设置", Modifier.size(18.dp), tint = Dashboard.muted)
            }
        }
    }
}

@Composable
private fun CategorySwitch(
    title: String,
    checked: Boolean,
    enabled: Boolean,
    onChange: ((Boolean) -> Unit)?,
    interactive: Boolean,
) {
    val themed = Dashboard.themed
    val track = when {
        !enabled -> if (themed) Dashboard.muted.copy(alpha = .36f) else Color(0xFFC5D0E4)
        checked -> Dashboard.active
        themed -> Dashboard.track
        else -> Color(0xFFE9EDF4)
    }
    val outline = when {
        enabled && checked -> track
        themed -> MaterialTheme.colorScheme.outline
        !enabled -> Color(0xFFA5B3CC)
        else -> Color(0xFFA8B4C8)
    }
    val thumb = when {
        checked && enabled && themed -> MaterialTheme.colorScheme.onPrimary
        checked -> Color.White
        themed -> Dashboard.muted
        else -> Color(0xFF687990)
    }
    Box(
        Modifier.size(48.dp).then(
            if (interactive) Modifier.semantics { contentDescription = title }
                .toggleable(value = checked, enabled = enabled, role = Role.Switch) { if (enabled) onChange?.invoke(it) }
            else Modifier,
        ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(34.dp, 20.dp).background(track, CircleShape).border(1.dp, outline, CircleShape).padding(4.dp),
            contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            Spacer(Modifier.size(12.dp).background(thumb, CircleShape))
        }
    }
}
