package com.Johnny.wcx.activity.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.Johnny.wcx.BuildConfig
import com.Johnny.wcx.features.core.FeaturesProvider
import com.Johnny.wcx.features.core.SwitchFeature
import com.Johnny.wcx.features.items.ai.AiWorkbench
import com.Johnny.wcx.features.items.beautify.ThemeStore
import com.Johnny.wcx.ui.dashboard.*
import kotlin.math.ceil

// The design shows the first fifteen cards. Keep other (and future) categories reachable
// below them without pinning the quick actions or exposing private category counts.
private val gridCategories by lazy {
    val first = listOf(
        "聊天", "联系人与群组", "红包与支付", "朋友圈", "音视频通话", "通知", "系统与隐私", "界面美化",
        "公众号", "小程序", "视频号", "个人资料", "娱乐", "首页右上角菜单", "联系人详情页面",
    )
    val categories = FEATURE_GROUPS.flatMap { it.second }
    categories.sortedBy { (name, _) ->
        if (name == SwitchFeature.SECRET_FRIEND_CATEGORY) Int.MAX_VALUE
        else first.indexOf(name).takeIf { it >= 0 } ?: first.size
    }
}

private data class CategoryCount(val enabled: Int, val total: Int)

private fun gridCounts(stats: FeatureStatistics): Map<String, CategoryCount> {
    // Each detail screen can list a feature in multiple categories. The dashboard total
    // remains the raw registry count; its enabled snapshot already excludes paused keys.
    val enabled = stats.enabled.toSet()
    val counts = mutableMapOf<String, CategoryCount>()
    FeaturesProvider.ALL_HOOK_ITEMS.forEach { item ->
        if (SwitchFeature.SECRET_FRIEND_CATEGORY in item.categories || item.name in CATEGORY_HIDDEN_ITEMS) {
            return@forEach
        }
        val on = item is SwitchFeature && item in enabled
        item.categories.forEach { category ->
            val old = counts[category] ?: CategoryCount(0, 0)
            counts[category] = CategoryCount(old.enabled + if (on) 1 else 0, old.total + 1)
        }
    }
    return counts
}

@Composable
internal fun SinglePageHome(
    stats: FeatureStatistics,
    onSearch: () -> Unit,
    onSwitchLayout: () -> Unit,
    onOpenCategory: (String) -> Unit,
    onOpenSection: (SettingsSection) -> Unit,
    onOpenEnabledFeatures: () -> Unit,
    onOpenModuleHealth: () -> Unit,
    onOpenTab: (Int) -> Unit,
) {
    val activity = LocalComponentActivity.current
    val version = remember(activity) { safeGetWeChatVersionInfo(activity)?.substringBefore(" (") }
    val counts = remember(stats) { gridCounts(stats) }
    DashboardPage(
        title = "WCX1",
        brand = true,
        actions = {
            DashboardLayoutShortcut(toSinglePage = false, onClick = onSwitchLayout)
            DashboardButton(WcxIcons.Search, "搜索功能", onSearch)
            DashboardButton(WcxIcons.CircleHelp, "关于 WCX1", { onOpenSection(SettingsSection.ABOUT) })
        },
    ) {
        item(key = "activation") {
            SinglePageBanner(version) { onOpenSection(SettingsSection.DEVICE) }
        }
        item(key = "tools") {
            GridHeading("快捷入口")
            SinglePageActions(topPadding = false) {
                QuickAction("脚本", WcxIcons.SquareTerminal) { onOpenTab(2) }
                QuickAction("日志", WcxIcons.ScrollText) { onOpenTab(3) }
                QuickAction("设置", WcxIcons.Settings) { onOpenTab(4) }
            }
            SinglePageActions {
                QuickAction("AI 助手", WcxIcons.Sparkles) { AiWorkbench.onClick(activity) }
                QuickAction("主题工坊", WcxIcons.Palette) { ThemeStore.onClick(activity) }
                QuickAction("模块自检", WcxIcons.Activity, onOpenModuleHealth)
            }
        }
        item(key = "stats") {
            GridHeading("功能统计")
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Stat("模块登记总数", stats.registeredTotal, Tile.Blue)
                Stat("已启用", stats.enabled.size, Tile.Green, onOpenEnabledFeatures)
            }
        }
        item(key = "categories") {
            GridHeading("功能分类", "已启用 / 总数")
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                // Four across by default, with room for larger type on compact screens.
                val columns = when {
                    maxWidth >= 320.dp * LocalDensity.current.fontScale -> 4
                    maxWidth >= 250.dp * LocalDensity.current.fontScale -> 3
                    else -> 2
                }
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    gridCategories.chunked(columns).forEach { row ->
                        Row(
                            Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            row.forEach { (name, icon) ->
                                val count = if (name == SwitchFeature.SECRET_FRIEND_CATEGORY) null
                                    else counts[name] ?: CategoryCount(0, 0)
                                CategoryCard(name, icon, count) { onOpenCategory(name) }
                            }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SinglePageBanner(wechatVersion: String?, onDevice: () -> Unit) {
    val custom = LocalDashboardCustomColors.current
    val gradient = if (custom) Brush.linearGradient(listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary))
        else Brush.linearGradient(listOf(Color(0xFF194DBE), Color(0xFF326CF2), Color(0xFF5795FD)))
    val ink = if (custom) MaterialTheme.colorScheme.onPrimary else Color.White
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(17.dp)).background(gradient)
            .clickable(role = Role.Button, onClickLabel = "设备与环境", onClick = onDevice)
            .padding(horizontal = 12.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(WcxIcons.CircleCheck, null, Modifier.size(19.dp), tint = ink)
        Layout(modifier = Modifier.weight(1f), content = {
            Column {
                Text("模块已激活", color = ink, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold)
                Text(listOfNotNull(BuildConfig.VERSION_NAME, wechatVersion).joinToString(" · "),
                    color = ink, fontSize = 11.sp, lineHeight = 16.sp)
            }
            LayerArtwork(Modifier)
        }) { (text, artwork), constraints ->
            // Text keeps the entire original slot. Only decorate the space it doesn't use.
            val labels = text.measure(constraints.copy(minWidth = 0))
            val gap = constraints.maxWidth - labels.width
            val aspect = 166f / 136f
            // Use at most 8dp of each vertical inset, keeping both + marks inside the card.
            val width = minOf(gap - 8.dp.roundToPx(), 66.dp.roundToPx(),
                ((labels.height + 16.dp.roundToPx()) * aspect).toInt())
            val art = if (width >= 48.dp.roundToPx() && fontScale <= 1.3f) {
                artwork.measure(Constraints.fixed(width, ceil(width / aspect).toInt()))
            } else null
            layout(constraints.maxWidth, labels.height) {
                labels.placeRelative(0, 0)
                art?.placeRelative(labels.width + (gap - art.width) / 2, (labels.height - art.height) / 2)
            }
        }
        Text("设备与环境", Modifier.background(ink.copy(alpha = .13f), RoundedCornerShape(20.dp))
            .border(1.dp, ink.copy(alpha = .3f), RoundedCornerShape(20.dp)).padding(horizontal = 10.dp, vertical = 4.dp),
            color = ink, fontSize = 11.sp, lineHeight = 16.sp)
    }
}

@Composable
private fun GridHeading(text: String, legend: String? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), color = Dashboard.ink, fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold)
        if (legend != null) Text(legend, color = Dashboard.muted, fontSize = 11.sp, lineHeight = 16.sp)
    }
}

@Composable
private fun SinglePageActions(topPadding: Boolean = true, content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = if (topPadding) 8.dp else 0.dp).height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
private fun RowScope.QuickAction(label: String, icon: ImageVector, onClick: () -> Unit) {
    Row(
        Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
            .background(Dashboard.pill.copy(alpha = .4f)).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(17.dp), tint = Dashboard.active)
        Text(label, fontSize = 13.sp, lineHeight = 18.sp, color = Dashboard.ink,
            fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    }
}

@Composable
private fun RowScope.Stat(label: String, count: Int, tile: Tile, onClick: (() -> Unit)? = null) {
    FlowRow(
        Modifier.weight(1f).fillMaxHeight().heightIn(min = 45.dp).clip(RoundedCornerShape(12.dp))
            .background(tile.fill).then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.Center,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(count.toString(), color = tile.tint, fontSize = 23.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold)
        Text(label, color = tile.tint, fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun RowScope.CategoryCard(name: String, icon: ImageVector, count: CategoryCount?, onClick: () -> Unit) {
    val tile = when (name) {
        "联系人与群组", "系统与隐私", "视频号", "娱乐" -> Tile.Purple
        "朋友圈", "红包与支付", "小程序", "联系人详情页面" -> Tile.Green
        "音视频通话", "界面美化", "个人资料" -> Tile.Orange
        else -> Tile.Blue
    }
    Column(
        Modifier.weight(1f).fillMaxHeight().heightIn(min = 73.dp).clip(RoundedCornerShape(13.dp))
            .background(Dashboard.card).border(1.dp, Dashboard.line.copy(alpha = .4f), RoundedCornerShape(13.dp))
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 3.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
    ) {
        DashboardTile(icon, tile, 27.dp, 18.dp)
        Text(name, color = Dashboard.ink, textAlign = TextAlign.Center,
            fontSize = if (name.length >= 7) 11.sp else 12.sp,
            lineHeight = 17.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp)
        if (count != null) {
            val value = buildAnnotatedString {
                withStyle(SpanStyle(color = Tile.Green.tint, fontWeight = FontWeight.SemiBold)) {
                    append(count.enabled.toString())
                }
                append("/${count.total}")
            }
            Text(value, Modifier.clearAndSetSemantics {
                contentDescription = "已启用 ${count.enabled}，共 ${count.total}"
            }, color = Dashboard.muted, fontSize = 11.sp, lineHeight = 15.sp)
        }
    }
}
