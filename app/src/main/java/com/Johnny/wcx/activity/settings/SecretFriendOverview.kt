package com.Johnny.wcx.activity.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.Johnny.wcx.ui.dashboard.Dashboard
import com.Johnny.wcx.ui.dashboard.DashboardCard
import com.Johnny.wcx.ui.dashboard.DashboardSwitch
import com.Johnny.wcx.ui.dashboard.DashboardTile
import com.Johnny.wcx.ui.dashboard.Tile
import com.Johnny.wcx.ui.dashboard.WcxIcons

@Composable
internal fun SecretFriendOverview(
    onBack: () -> Unit,
    masterEnabled: Boolean,
    onMasterChange: (Boolean) -> Unit,
    onOpenGroup: (SecretFriendSection) -> Unit,
    onOpenManager: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    commonSwitch: @Composable (String) -> Unit,
) {
    Column(Modifier.fillMaxSize().background(Dashboard.canvas).windowInsetsPadding(WindowInsets.safeDrawing)) {
        SecretFriendHeader("密友功能", onBack)
        Column(
            Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
        ) {
            MasterCard(masterEnabled, onMasterChange)
            Spacer(Modifier.height(12.dp))
            DashboardCard {
                DestinationRow("密友名单管理", "查看或编辑名单", WcxIcons.UsersRound, Tile.Blue,
                    prominent = true, onClick = onOpenManager)
            }
            GroupHeading("常用开关")
            DashboardCard {
                commonSwitch("主页会话隐藏")
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = Dashboard.line)
                commonSwitch("通讯录隐藏")
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = Dashboard.line)
                commonSwitch("主页搜索隐藏")
            }
            GroupHeading("更多设置")
            DashboardCard {
                SecretFriendSection.entries.forEachIndexed { index, section ->
                    if (index > 0) {
                        HorizontalDivider(Modifier.padding(start = 59.dp, end = 16.dp), color = Dashboard.line)
                    }
                    val (icon, tile) = when (section) {
                        SecretFriendSection.HiddenSurfaces -> EyeIcon to Tile.Blue
                        SecretFriendSection.Notifications -> WcxIcons.Bell to Tile.Green
                        SecretFriendSection.TemporaryReveal -> HistoryIcon to Tile.Purple
                        SecretFriendSection.EntryAndCopy -> MessageIcon to Tile.Orange
                    }
                    DestinationRow(section.title, section.subtitle, icon, tile) { onOpenGroup(section) }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(15.dp))
                    .background(Dashboard.card).clickable(role = Role.Button, onClick = onOpenDiagnostics)
                    .padding(start = 19.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(WcxIcons.Activity, null,
                    Modifier.size(20.dp).background(Dashboard.track, CircleShape).padding(4.dp), tint = Dashboard.muted)
                Text("密友功能诊断", Modifier.weight(1f).padding(horizontal = 9.dp), color = Dashboard.muted,
                    fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 19.sp, letterSpacing = 0.sp)
                Icon(WcxIcons.ChevronRight, null, Modifier.size(16.dp), tint = Dashboard.muted)
            }
        }
    }
}

@Composable
internal fun SecretFriendHeader(title: String, onBack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 59.dp).padding(start = 10.dp, end = 16.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(48.dp).clip(RoundedCornerShape(16.dp)).clickable(role = Role.Button, onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(WcxIcons.ArrowRight, "返回", Modifier.size(36.dp)
                .background(Dashboard.card, RoundedCornerShape(12.dp)).padding(7.dp).rotate(180f), tint = Dashboard.ink)
        }
        Text(title, Modifier.padding(start = 3.dp).semantics { heading() }, color = Dashboard.ink,
            fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 30.sp, letterSpacing = 0.sp)
    }
}

@Composable
private fun MasterCard(checked: Boolean, onChange: (Boolean) -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    val accent = Dashboard.active
    val edge = accent.copy(alpha = if (Dashboard.dark) .28f else .14f)
    val wash = Brush.linearGradient(listOf(accent.copy(alpha = .095f), accent.copy(alpha = .035f)))
    Column(
        Modifier.fillMaxWidth().background(Dashboard.card, shape).background(wash, shape)
            .border(1.dp, edge, shape).padding(horizontal = 16.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 70.dp).padding(top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(WcxIcons.ShieldCheck, null, Modifier.size(42.dp)
                .background(accent.copy(alpha = .09f), RoundedCornerShape(14.dp)).padding(9.dp), tint = accent)
            Column(Modifier.weight(1f).padding(start = 12.dp, end = 8.dp)) {
                Text("密友功能总开关", color = Dashboard.ink, fontWeight = FontWeight.Bold,
                    fontSize = 16.sp, lineHeight = 23.sp, letterSpacing = 0.sp)
                Text("仅控制密友模块", color = Dashboard.muted, fontSize = 12.sp,
                    lineHeight = 18.sp, letterSpacing = 0.sp)
            }
            DashboardSwitch("密友功能总开关", checked, onChange = onChange)
        }
        HorizontalDivider(color = edge)
        Text("关闭后恢复显示；名单和各项设置保留。", Modifier.padding(vertical = 10.dp),
            color = Dashboard.muted, fontSize = 12.sp, lineHeight = 18.sp, letterSpacing = 0.sp)
    }
}

@Composable
private fun GroupHeading(label: String) {
    Text(label, Modifier.padding(start = 3.dp, top = 15.dp, bottom = 6.dp).semantics { heading() },
        color = Dashboard.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, lineHeight = 21.sp, letterSpacing = 0.sp)
}

@Composable
private fun DestinationRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    tile: Tile,
    prominent: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = if (prominent) 64.dp else 50.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = if (prominent) 15.dp else 14.dp, end = 16.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (prominent) DashboardTile(icon, tile, 38.dp, 22.dp) else DashboardTile(icon, tile, 33.dp, 20.dp)
        Column(Modifier.weight(1f).padding(start = if (prominent) 13.dp else 12.dp, end = 8.dp)) {
            Text(title, color = Dashboard.ink, fontWeight = if (prominent) FontWeight.Bold else FontWeight.SemiBold,
                fontSize = if (prominent) 15.sp else 14.sp, lineHeight = 21.sp, letterSpacing = 0.sp)
            Text(subtitle, color = Dashboard.muted, fontSize = if (prominent) 12.sp else 11.5.sp,
                lineHeight = 18.sp, letterSpacing = 0.sp)
        }
        Icon(WcxIcons.ChevronRight, null, Modifier.size(16.dp), tint = Dashboard.muted)
    }
}

// Page-specific line icons from the design, drawn on the same 24-unit grid as WcxIcons.
private fun outline(name: String, path: String) =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
        addPath(
            pathData = addPathNodes(path),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
    }.build()

private val EyeIcon by lazy {
    outline("eye", "M1 12Q12 0 23 12Q12 24 1 12ZM9.5 12a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0 -5 0")
}
private val HistoryIcon by lazy {
    outline("history", "M3.5 11a8.5 8.5 0 1 1 2.4 6M3.5 5v6h6M12 7v5l3.5 2.5")
}
private val MessageIcon by lazy {
    outline("message", "M3.5 5h17v12h-7l-5 5v-5h-5ZM8.5 10h7")
}
