package com.Johnny.wcx.activity.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.Johnny.wcx.ui.dashboard.*

@Composable
internal fun FeatureStatsButton(onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        Modifier.padding(end = 4.dp).size(48.dp).clip(shape).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            WcxIcons.ChartColumn, "功能统计",
            Modifier.size(36.dp).background(Dashboard.pill, shape)
                .border(1.dp, Dashboard.active.copy(alpha = .30f), shape).padding(8.dp),
            tint = Dashboard.onPill,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FeatureStatsSheet(stats: FeatureStatistics, onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = if (Dashboard.themed) Dashboard.canvas else Color(0xFFFAFBFF),
        scrimColor = if (Dashboard.dark) Color.Black.copy(alpha = .45f) else Dashboard.ink.copy(alpha = .22f),
        dragHandle = {
            Spacer(Modifier.padding(top = 10.dp).size(34.dp, 4.dp)
                .background(Dashboard.muted.copy(alpha = .30f), RoundedCornerShape(2.dp)))
        },
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "功能统计", Modifier.weight(1f).semantics { heading() },
                    color = Dashboard.ink, fontSize = 20.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold,
                )
                DashboardButton(WcxIcons.X, "关闭统计", onDismiss)
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatTile("全部功能", stats.total, Tile.Blue, Modifier.weight(1f))
                    StatTile("已启用", stats.enabled.size, Tile.Green, Modifier.weight(1f))
                }
                Row(
                    Modifier.fillMaxWidth().padding(start = 3.dp, end = 3.dp, top = 14.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("按分类", Modifier.weight(1f), color = Dashboard.ink, fontSize = 16.sp,
                        lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
                    Text("已启用 / 全部", color = Dashboard.muted, fontSize = 12.sp, lineHeight = 18.sp)
                }
                val shape = RoundedCornerShape(16.dp)
                Column(
                    Modifier.fillMaxWidth().background(Dashboard.card, shape)
                        .border(1.dp, Dashboard.line, shape).padding(horizontal = 12.dp),
                ) {
                    stats.groups.forEachIndexed { index, group ->
                        if (index > 0) DashboardDivider(0.dp)
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(vertical = 6.dp)
                                .semantics(mergeDescendants = true) {},
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(group.title, Modifier.weight(1f), color = Dashboard.ink,
                                fontSize = 14.sp, lineHeight = 20.sp)
                            Text(group.enabled.toString(), color = Dashboard.active, fontSize = 14.sp,
                                lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
                            Text(" / ${group.total}", color = Dashboard.muted, fontSize = 14.sp, lineHeight = 20.sp)
                        }
                    }
                }
                Text("当前微信版本可用的公开功能", Modifier.padding(start = 2.dp, top = 10.dp),
                    color = Dashboard.muted, fontSize = 12.sp, lineHeight = 18.sp)
            }
        }
    }
}

@Composable
private fun StatTile(label: String, count: Int, tile: Tile, modifier: Modifier) {
    Column(
        modifier.background(tile.fill, RoundedCornerShape(16.dp)).padding(12.dp)
            .semantics(mergeDescendants = true) {},
    ) {
        Text(label, color = Dashboard.muted, fontSize = 13.sp, lineHeight = 18.sp)
        FlowRow(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(count.toString(), Modifier.alignByBaseline(), color = tile.tint,
                fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold)
            Text("项", Modifier.alignByBaseline(), color = tile.tint, fontSize = 12.sp, lineHeight = 18.sp)
        }
    }
}
