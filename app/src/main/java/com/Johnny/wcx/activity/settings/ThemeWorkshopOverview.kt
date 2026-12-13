package com.Johnny.wcx.activity.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.Johnny.wcx.features.items.beautify.BackgroundRule
import com.Johnny.wcx.ui.dashboard.*
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.outlined.Text_fields
import kotlin.math.roundToInt

@Composable
internal fun WorkshopHeader(title: String, subtitle: String?, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 10.dp, end = 16.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(16.dp)).clickable(role = Role.Button, onClick = onBack),
            contentAlignment = Alignment.Center) {
            Icon(WcxIcons.ArrowRight, "返回", Modifier.size(37.dp)
                .background(Dashboard.card, RoundedCornerShape(12.dp)).padding(7.dp).rotate(180f), tint = Dashboard.ink)
        }
        Column(Modifier.weight(1f).padding(start = 7.dp)) {
            Text(title, Modifier.semantics { heading() }, fontSize = 22.sp, lineHeight = 29.sp,
                fontWeight = FontWeight.Bold, letterSpacing = 0.sp, color = Dashboard.ink)
            if (subtitle != null) Text(subtitle, fontSize = 12.sp, lineHeight = 17.sp, color = Dashboard.muted)
        }
    }
}

@Composable
private fun WorkshopToggle(title: String, subtitle: String, checked: Boolean, enabled: Boolean = true,
                           palette: Boolean = false, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).background(Dashboard.card, RoundedCornerShape(16.dp))
        .padding(start = if (palette) 13.dp else 16.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        if (palette) {
            DashboardTile(WcxIcons.Palette, Tile.Blue, size = 34.dp, iconSize = 22.dp)
            Spacer(Modifier.width(11.dp))
        }
        Column(Modifier.weight(1f).padding(top = 6.dp, bottom = 6.dp, end = 4.dp)) {
            Text(title, fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold, color = Dashboard.ink)
            Text(subtitle, fontSize = 11.sp, lineHeight = 17.sp, color = Dashboard.muted)
        }
        DashboardSwitch(title, checked, enabled = enabled, onChange = onChange)
    }
}

/** Decorative card art only. It is not an installed theme or a replacement for a page preview. */
@Composable
private fun WorkshopSky(modifier: Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        drawRect(Brush.linearGradient(listOf(Color(0xFF2747AB), Color(0xFF5073DF), Color(0xFF9C9EED))))
        val moon = Offset(w * .806f, h * .284f)
        listOf(.097f to .27f, .078f to .28f, .064f to .43f).forEach { (r, alpha) ->
            drawCircle(Color.White.copy(alpha = alpha), radius = w * r, center = moon)
        }
        drawCircle(Color.White.copy(alpha = .85f), w * .0055f, Offset(w * .578f, h * .244f))
        drawCircle(Color.White.copy(alpha = .85f), w * .0035f, Offset(w * .664f, h * .136f))
        drawCircle(Color.White.copy(alpha = .85f), w * .0055f, Offset(w * .911f, h * .216f))
        fun wave(start: Float, crest: Float, trough: Float, end: Float, color: Color) {
            val path = Path().apply {
                moveTo(0f, h * start)
                cubicTo(w * .32f, h * crest, w * .35f, h * trough, w * .66f, h * (start - .025f))
                cubicTo(w * .76f, h * (end - .055f), w * .88f, h * (end - .085f), w, h * end)
                lineTo(w, h); lineTo(0f, h); close()
            }
            drawPath(path, color)
        }
        wave(.69f, .21f, 1.02f, .53f, Color(0xFF866FE0))
        wave(.80f, .27f, 1.25f, .73f, Color(0xFF5266CF))
        wave(.93f, .54f, 1.33f, .86f, Color(0xFF3048AB))
    }
}

@Composable
private fun HeroAction(label: String, primary: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(Modifier.heightIn(min = 40.dp).widthIn(min = 93.dp).clip(shape)
        .background(if (primary) Color(0xFFF0F4FF) else Color(0xFF4158B5))
        .border(1.dp, Color.White.copy(alpha = .54f), shape).clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = 14.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
        Text(label, fontWeight = FontWeight.Bold, fontSize = 12.sp, lineHeight = 17.sp,
            color = if (primary) Color(0xFF243FAD) else Color.White)
    }
}

private data class WorkshopEntry(val route: String, val title: String, val detail: String, val icon: ImageVector, val tile: Tile)

private val workshopEntries by lazy {
    listOf(
        WorkshopEntry("backgrounds", "四页背景", "主页 / 通讯录 / 发现 / 我", WcxIcons.Image, Tile.Blue),
        WorkshopEntry("text", "文字与图标", "调整颜色与底栏图标", MaterialSymbols.Outlined.Text_fields, Tile.Purple),
        WorkshopEntry("chat", "聊天与气泡", "背景、气泡及正文颜色", WcxIcons.MessagesSquare, Tile.Green),
        WorkshopEntry("mode", "深浅模式", "跟随系统或手动设置", WcxIcons.SunMoon, Tile.Blue),
        WorkshopEntry("owned", "抽屉和悬浮按钮", "设置背景、文字与图标", WcxIcons.Layers, Tile.Orange),
        WorkshopEntry("schedule", "日夜自动切换", "设置日间和夜间主题", WcxIcons.Clock3, Tile.Blue),
    )
}

@Composable
private fun WorkshopSectionTitle(text: String) {
    Text(text, Modifier.padding(start = 3.dp, top = 19.dp, bottom = 9.dp).semantics { heading() },
        color = Dashboard.ink, fontSize = 16.sp, lineHeight = 23.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.sp)
}

@Composable
internal fun WorkshopOverview(
    enabled: Boolean, unavailable: String?, name: String?, hasPacks: Boolean,
    current: Boolean, valid: Boolean, cover: BackgroundRule?, image: ImageBitmap?,
    onToggle: (Boolean) -> Unit, onPick: () -> Unit, onCreate: () -> Unit, onImport: () -> Unit,
    onApply: () -> Unit, onOpen: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        WorkshopToggle("启用主题", unavailable ?: "关闭后保留你的主题配置", enabled,
            enabled = unavailable == null, palette = true, onChange = onToggle)
        Spacer(Modifier.height(13.dp))
        Box(Modifier.fillMaxWidth().heightIn(min = 176.dp).clip(RoundedCornerShape(20.dp))) {
            if ((cover is BackgroundRule.Image && image != null) || cover is BackgroundRule.Solid) {
                Box(Modifier.matchParentSize().background(Dashboard.track)) {
                    if (cover is BackgroundRule.Solid) Box(Modifier.matchParentSize().background(Color(cover.argb)))
                    if (cover is BackgroundRule.Image && image != null) Image(image, null, Modifier.matchParentSize(),
                        contentScale = ContentScale.Crop, alpha = cover.opacity)
                    Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                        listOf(Color(0xD010204B), Color(0x9C122049), Color(0x22122049)))))
                }
            } else WorkshopSky(Modifier.matchParentSize())
            Column(Modifier.padding(horizontal = 14.dp, vertical = 13.dp)) {
                val status = when {
                    name == null -> if (hasPacks) "待选择" else "未设置"
                    !valid -> "配置不可用"
                    !current -> "草稿"
                    !enabled -> "已停用"
                    else -> "使用中"
                }
                Text(status, Modifier.background(Color(0xFFEAF0FF), RoundedCornerShape(13.dp))
                    .padding(horizontal = 13.dp, vertical = 4.dp), color = Color(0xFF2849BB),
                    fontWeight = FontWeight.Bold, fontSize = 11.sp, lineHeight = 16.sp)
                Spacer(Modifier.height(11.dp))
                Text(name ?: if (hasPacks) "选择主题" else "我的第一套主题", color = Color.White,
                    fontWeight = FontWeight.Bold, fontSize = 28.sp, lineHeight = 36.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, letterSpacing = 0.sp)
                Text(when {
                    name == null -> if (hasPacks) "先选择一套主题，再编辑外观" else "新建一套主题，或导入本地主题包"
                    !valid -> "请到「我的主题」切换或重新导入"
                    !current -> "正在编辑 · 只保存草稿，应用后生效"
                    !enabled -> "当前主题 · 设置已保留"
                    cover is BackgroundRule.Image || cover is BackgroundRule.Solid -> "当前主题 · 主页背景预览"
                    else -> "当前主题 · ${cover?.let(::backgroundRuleLabel) ?: "未设背景"}"
                }, color = Color.White, fontSize = 12.sp, lineHeight = 18.sp)
                Spacer(Modifier.height(15.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (!hasPacks) {
                        HeroAction("新建主题", true, onCreate)
                        HeroAction("导入主题", false, onImport)
                    } else {
                        HeroAction("切换主题", true, onPick)
                        HeroAction("我的主题", false) { onOpen("themes") }
                    }
                }
            }
        }
        if (valid && name != null && !current) {
            Spacer(Modifier.height(10.dp))
            WorkshopAction("应用这套主题", onApply)
        }
        WorkshopSectionTitle("外观设置")
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = if (maxWidth.value >= 322f * LocalDensity.current.fontScale) 2 else 1
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                workshopEntries.chunked(columns).forEach { pair ->
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        pair.forEach { entry ->
                            Row(Modifier.weight(1f).fillMaxHeight().heightIn(min = 66.dp)
                                .clip(RoundedCornerShape(17.dp)).background(Dashboard.card)
                                .clickable(role = Role.Button) { onOpen(entry.route) }
                                .padding(start = 12.dp, end = 5.dp, top = 7.dp, bottom = 7.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                DashboardTile(entry.icon, entry.tile, size = 35.dp, iconSize = 21.dp)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(entry.title, fontSize = 13.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold,
                                        color = Dashboard.ink, letterSpacing = 0.sp)
                                    Spacer(Modifier.height(2.dp))
                                    Text(entry.detail, fontSize = 10.5.sp, lineHeight = 15.sp, color = Dashboard.muted, letterSpacing = 0.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(28.dp))
        Row(Modifier.fillMaxWidth().heightIn(min = 63.dp).clip(RoundedCornerShape(17.dp)).background(Dashboard.card)
            .clickable(role = Role.Button) { onOpen("diagnostics") }.padding(horizontal = 15.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(WcxIcons.Wrench, null, Modifier.size(35.dp).background(Dashboard.track, RoundedCornerShape(11.dp))
                .padding(7.dp), tint = Dashboard.muted)
            Column(Modifier.weight(1f).padding(horizontal = 11.dp)) {
                Text("诊断与恢复", color = Dashboard.ink, fontSize = 14.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold)
                Text("查看渲染状态，恢复原生外观", color = Dashboard.muted, fontSize = 11.sp, lineHeight = 17.sp)
            }
            Icon(WcxIcons.ChevronRight, null, Modifier.size(16.dp), tint = Dashboard.muted)
        }
    }
}

@Composable
private fun WorkshopAction(label: String, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().heightIn(min = 46.dp).clip(RoundedCornerShape(14.dp)).background(Dashboard.pill)
        .clickable(role = Role.Button, onClick = onClick).padding(8.dp), contentAlignment = Alignment.Center) {
        Text(label, color = Dashboard.onPill, fontWeight = FontWeight.Bold, fontSize = 14.sp, lineHeight = 20.sp)
    }
}

@Composable
private fun PagePreview(rule: BackgroundRule, image: ImageBitmap?, opacity: Float) {
    Box(Modifier.fillMaxWidth().aspectRatio(1.86f).clip(RoundedCornerShape(14.dp)).background(Dashboard.track),
        contentAlignment = Alignment.Center) {
        when (rule) {
            is BackgroundRule.Image -> if (image != null) {
                Image(image, "所选页面背景", Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = opacity)
            } else Text("暂无可用预览", color = Dashboard.muted, fontSize = 13.sp)
            is BackgroundRule.Solid -> Box(Modifier.fillMaxSize().background(Color(rule.argb)))
            BackgroundRule.Transparent -> {
                val tint = Dashboard.muted.copy(alpha = .12f)
                Canvas(Modifier.matchParentSize()) {
                    val unit = 12.dp.toPx()
                    for (x in 0..(size.width / unit).toInt()) for (y in 0..(size.height / unit).toInt()) {
                        if ((x + y) % 2 == 0) drawRect(tint, Offset(x * unit, y * unit), Size(unit, unit))
                    }
                }
                Text("透明背景", color = Dashboard.muted, fontSize = 13.sp)
            }
            else -> Text(backgroundRuleLabel(rule), color = Dashboard.muted, fontSize = 13.sp)
        }
    }
}

internal val workshopPages = listOf("主页" to "chats", "通讯录" to "contacts", "发现" to "discover", "我" to "me")

@Composable
internal fun WorkshopPageEditor(
    name: String, page: Int, rule: BackgroundRule, image: ImageBitmap?, pagesEnabled: Boolean,
    current: Boolean, enabled: Boolean, onPage: (Int) -> Unit, onToggle: (Boolean) -> Unit, onMode: () -> Unit,
    onSaveOpacity: (Float) -> Boolean, onPickAll: () -> Unit,
) {
    val initial = (rule as? BackgroundRule.Image)?.opacity ?: 1f
    var opacity by remember(page, rule) { mutableStateOf(initial) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        DashboardSegments(workshopPages.map { it.first }, page, onPage)
        Spacer(Modifier.height(14.dp))
        DashboardCard {
            Column(Modifier.padding(14.dp)) {
                Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${workshopPages[page].first}背景预览", Modifier.weight(1f), color = Dashboard.ink,
                        fontWeight = FontWeight.Bold, fontSize = 14.sp, lineHeight = 20.sp)
                    Text(name, Modifier.fillMaxWidth(.45f), color = Dashboard.muted, fontSize = 11.sp, lineHeight = 16.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                PagePreview(rule, image, opacity)
            }
        }
        Spacer(Modifier.height(15.dp))
        WorkshopToggle("启用四页背景", "关闭后保留各页设置", pagesEnabled, onChange = onToggle)
        WorkshopSectionTitle("本页设置")
        DashboardCard {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 49.dp).clickable(role = Role.Button, onClick = onMode)
                    .padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("背景图片与模式", Modifier.weight(1f), color = Dashboard.ink, fontWeight = FontWeight.Bold,
                        fontSize = 14.sp, lineHeight = 20.sp)
                    Text(if (rule is BackgroundRule.Image) "图片" else backgroundRuleLabel(rule), color = Dashboard.active,
                        fontWeight = FontWeight.SemiBold, fontSize = 12.sp, lineHeight = 18.sp)
                    Icon(WcxIcons.ChevronRight, null, Modifier.size(14.dp), tint = Dashboard.active)
                }
                if (rule is BackgroundRule.Image) {
                    DashboardDivider(0.dp)
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("图片不透明度", Modifier.weight(1f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                            color = Dashboard.ink, lineHeight = 18.sp)
                        Text("${(opacity * 100).roundToInt()}%", color = Dashboard.muted, fontSize = 13.sp,
                            lineHeight = 18.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Slider(value = opacity, onValueChange = { opacity = it },
                        onValueChangeFinished = { if (!onSaveOpacity(opacity)) opacity = initial },
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "图片不透明度" },
                        colors = SliderDefaults.colors(thumbColor = Dashboard.active, activeTrackColor = Dashboard.active,
                            inactiveTrackColor = Dashboard.track))
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        WorkshopAction("一张图片应用四页", onPickAll)
        Spacer(Modifier.height(18.dp))
        Text(when {
            !current -> "正在编辑草稿：更改只会保存到这套主题，不会自动应用。"
            !enabled || !pagesEnabled -> "背景已停用：更改会保留，启用主题和四页背景后生效。"
            else -> "当前使用的主题：修改即时生效。\n编辑其他主题：只保存草稿，不自动应用。"
        }, Modifier.fillMaxWidth().background(Dashboard.track, RoundedCornerShape(13.dp)).padding(12.dp),
            color = Dashboard.muted, fontSize = 12.sp, lineHeight = 18.sp)
        Spacer(Modifier.height(12.dp))
    }
}
