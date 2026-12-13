package com.Johnny.wcx.activity.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.Johnny.wcx.ui.dashboard.*

/** "未启用"是用户选择，不是故障。正常的空插件列表也可以带 inactive=true；优先认 ok。 */
internal data class HealthItem(
    val label: String,
    val section: String,
    val value: String,
    val ok: Boolean,
    val detail: String,
    val actionLabel: String? = null,
    val action: (() -> String)? = null,
    val inactive: Boolean = false,
) {
    val status get() = when {
        ok -> HealthStatus.Pass
        inactive -> HealthStatus.Off
        else -> HealthStatus.Fail
    }

    // Some existing item callbacks have wider or narrower effects than their legacy labels imply.
    val actionTitle get() = when (actionLabel) {
        "一键修复" -> "重建脚本引导链路"
        "重试安装", "重排重试" -> "重试全部待装任务"
        else -> actionLabel ?: "执行"
    }

    val suggestion get() = when (actionLabel) {
        "重排重试", "重试安装" -> "将重新安排所有待装任务，不限于当前这一项。完成后自动复检。"
        "一键修复" -> "先重建脚本引导链路并复检。若仍未解析，请检查当前微信版本是否已适配。"
        "重载全部插件" -> "将重新加载全部已启用的插件，之后自动复检。"
        "开启总开关" -> "如确实需要此功能，再开启总开关；保持关闭不影响检测结论。"
        "重新对账" -> "将按密友名单重新隐藏或恢复会话，并刷新会话列表。"
        else -> null
    }
}

internal enum class HealthStatus(val label: String, val tile: Tile) {
    Pass("通过", Tile.Green), Fail("异常", Tile.Orange), Off("未启用", Tile.Purple)
}

internal data class HealthProgress(val title: String, val step: String = "", val fraction: Float = 0f)

private const val MAX_VISIBLE_FAILURES = 4

private fun List<HealthItem>.copyText(): String = joinToString("\n") {
    "${it.status.label} · ${it.label}：${it.value}"
}

@Composable
internal fun ModuleHealthDashboard(
    results: List<HealthItem>?,
    progress: HealthProgress?,
    moduleVersion: String,
    wechatVersion: String,
    lastScan: String,
    durationMs: Long,
    onBack: () -> Unit,
    onRescan: () -> Unit,
    onRepair: () -> Unit,
    onAction: (HealthItem) -> Unit,
    onCopy: (String, String) -> Unit,
) {
    var full by remember { mutableStateOf(false) }
    var filter by remember(results) { mutableStateOf<HealthStatus?>(null) }
    var detail by remember(results, progress != null) { mutableStateOf<HealthItem?>(null) }
    var confirming by remember(results, progress != null) { mutableStateOf(false) }
    val outcomes = results.orEmpty()
    val failures = remember(outcomes) { outcomes.filter { it.status == HealthStatus.Fail } }
    val passed = remember(outcomes) { outcomes.count { it.status == HealthStatus.Pass } }
    val counts = mapOf(
        HealthStatus.Pass to passed,
        HealthStatus.Fail to failures.size,
        HealthStatus.Off to outcomes.size - passed - failures.size,
    )
    val title = when {
        progress != null -> progress.title
        results == null -> "尚未检测"
        outcomes.isEmpty() -> "未取得检测结果"
        failures.isNotEmpty() -> "${failures.size} 项需要处理"
        passed == 0 -> "暂无已启用的检测项"
        else -> "检测通过"
    }
    val filtered = remember(outcomes, filter) {
        if (filter == null) outcomes else outcomes.filter { it.status == filter }
    }
    val groups = remember(filtered) { filtered.groupBy { it.section } }
    fun back() {
        when {
            filter != null -> filter = null
            full -> full = false
            else -> onBack()
        }
    }
    BackHandler(enabled = full, onBack = ::back)
    Box(
        Modifier.fillMaxSize().background(Dashboard.canvas).windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(Modifier.widthIn(max = 680.dp).fillMaxSize()) {
            DashboardHeader(if (full) "完整报告" else "模块自检", onBack = ::back) {
                if (full && progress == null && filtered.isNotEmpty()) {
                    DashboardButton(WcxIcons.FileText, "复制检测结果", {
                        onCopy(filter?.label ?: "模块自检", filtered.copyText())
                    })
                }
            }
            key(full, filter, progress != null) {
                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                ) {
                    item {
                        Column(
                            Modifier.fillMaxWidth().background(
                                Brush.linearGradient(listOf(Dashboard.pill, Dashboard.card)), RoundedCornerShape(20.dp)
                            ).padding(16.dp),
                        ) {
                            Text("检测结果", color = Dashboard.onPill, fontSize = 13.sp, lineHeight = 18.sp)
                            Text(
                                title, Modifier.padding(top = 4.dp), fontSize = 25.sp, lineHeight = 34.sp,
                                color = Dashboard.ink, fontWeight = FontWeight.Bold,
                            )
                            if (progress != null) {
                                val ratio = progress.fraction.coerceIn(0f, 1f)
                                Box(Modifier.fillMaxWidth().padding(vertical = 12.dp).height(6.dp)
                                    .clip(RoundedCornerShape(3.dp)).background(Dashboard.track)) {
                                    Spacer(Modifier.fillMaxWidth(ratio).fillMaxHeight().background(Dashboard.accent))
                                }
                                Text(
                                    "${(ratio * 100).toInt()}%  ${progress.step}",
                                    color = Dashboard.muted, fontSize = 13.sp, lineHeight = 19.sp,
                                )
                            } else if (full) {
                                Text(
                                    "微信 $wechatVersion · WCX1 $moduleVersion",
                                    Modifier.padding(top = 4.dp), color = Dashboard.muted, fontSize = 12.sp,
                                )
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 12.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    counts.forEach { (status, count) ->
                                        val active = filter == status
                                        Column(
                                            Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                                                .background(if (active) status.tile.fill else Dashboard.canvas)
                                                .semantics { selected = active }
                                                .clickable(role = Role.Button) { filter = if (active) null else status }
                                                .padding(vertical = 8.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                        ) {
                                            Text("$count", color = status.tile.tint, fontSize = 21.sp,
                                                lineHeight = 26.sp, fontWeight = FontWeight.Bold)
                                            Text(status.label, color = Dashboard.muted, fontSize = 12.sp, lineHeight = 18.sp)
                                        }
                                    }
                                }
                                Text(
                                    "上次检测 $lastScan · 耗时 $durationMs 毫秒",
                                    color = Dashboard.muted, fontSize = 12.sp, lineHeight = 18.sp,
                                )
                            }
                        }
                    }
                    if (progress == null) {
                        item {
                            Row(
                                Modifier.padding(top = 12.dp).fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                HealthButton("重新检测", Modifier.weight(1f), WcxIcons.RefreshCcw, true, onRescan)
                                if (!full) {
                                    HealthButton("查看完整报告", Modifier.weight(1f)) { full = true }
                                } else {
                                    HealthButton("一键修复", Modifier.weight(1f)) { confirming = true }
                                }
                            }
                        }
                        if (full) {
                            item {
                                DashboardSection(
                                    "${filter?.label ?: "全部检测项"} · ${filtered.size}",
                                    action = if (filter != null) "显示全部" else null, onAction = { filter = null },
                                )
                            }
                            groups.forEach { (section, group) ->
                                item {
                                    Text(section, Modifier.padding(start = 3.dp, bottom = 8.dp, top = 8.dp),
                                        color = Dashboard.muted, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                                }
                                itemsIndexed(group) { index, item ->
                                    HealthRow(item, index, group.size, compact = false) { detail = item }
                                }
                            }
                        } else if (failures.isNotEmpty()) {
                            item { DashboardSection("需要处理") }
                            val visible = failures.take(MAX_VISIBLE_FAILURES)
                            itemsIndexed(visible) { index, item ->
                                HealthRow(item, index, visible.size, compact = true) { detail = item }
                            }
                            if (failures.size > visible.size) {
                                item {
                                    HealthButton("查看全部 ${failures.size} 项异常", Modifier.fillMaxWidth().padding(top = 10.dp)) {
                                        filter = HealthStatus.Fail
                                        full = true
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    detail?.let { item ->
        HealthSheet(onDismiss = { detail = null }) {
            HealthLabel(item)
            val explanation = item.detail.ifBlank { item.value }
                .replace("点「一键修复」重建引导链路后可重试。", "")
                .replace("点「重试安装」立即重排重试", "可重试全部待装任务").trim()
            HealthNote(if (item.action == null) "检测详情" else "这是什么意思？", explanation)
            if (item.action != null) {
                item.suggestion?.let { HealthNote("建议怎么做？", it) }
                HealthButton(item.actionTitle, Modifier.fillMaxWidth(), primary = true) {
                    detail = null
                    onAction(item)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HealthButton("复制详情", Modifier.weight(1f)) {
                    onCopy(item.label, "${item.label}：${item.value}\n\n${item.detail}")
                }
                HealthButton("关闭", Modifier.weight(1f)) { detail = null }
            }
        }
    }
    if (confirming) {
        HealthSheet(onDismiss = { confirming = false }) {
            Text("确认一键修复？", color = Dashboard.ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            HealthNote(
                "此操作会修改配置，不只处理异常项",
                "• 补建脚本目录，开启插件总开关，重建脚本引导链路。\n" +
                    "• 推进就绪阶段，重新安排所有待装 Hook，重新加载已启用的插件。\n" +
                    "• 按密友名单重新隐藏或恢复会话并刷新列表。\n\n" +
                    "完成后会自动复检并对比结果。如需保留原开关状态，请取消并查看单项详情。",
            )
            HealthButton("确认修复", Modifier.fillMaxWidth(), primary = true) {
                confirming = false
                onRepair()
            }
            HealthButton("取消", Modifier.fillMaxWidth()) { confirming = false }
        }
    }
}

@Composable
private fun HealthRow(item: HealthItem, index: Int, size: Int, compact: Boolean, onClick: () -> Unit) {
    val top = if (index == 0) 16.dp else 0.dp
    val bottom = if (index == size - 1) 16.dp else 0.dp
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(top, top, bottom, bottom))
            .background(Dashboard.card).clickable(role = Role.Button, onClick = onClick)
    ) {
        if (index > 0) DashboardDivider()
        HealthLabel(item, compact = compact, row = true)
    }
}

@Composable
private fun HealthLabel(item: HealthItem, compact: Boolean = false, row: Boolean = false) {
    val status = item.status
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = if (row) 12.dp else 0.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        val icon = when {
            status == HealthStatus.Pass -> WcxIcons.CircleCheck
            status == HealthStatus.Off -> WcxIcons.Power
            item.section.startsWith("微信公共 API") -> WcxIcons.Globe
            else -> WcxIcons.Activity
        }
        DashboardTile(icon, status.tile)
        Column(Modifier.weight(1f)) {
            Text(
                item.label, color = Dashboard.ink, fontSize = if (row) 14.sp else 17.sp,
                lineHeight = 21.sp, fontWeight = FontWeight.SemiBold,
                maxLines = if (row) 2 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis,
            )
            // Avoid copying raw plugin log text into the default landing view.
            val desc = if (item.label == "插件加载错误" && !item.ok && (compact || !row)) {
                if (row) "查看加载失败原因" else "加载失败"
            } else item.value
            Text(
                desc, color = Dashboard.muted, fontSize = 12.sp, lineHeight = 17.sp,
                maxLines = if (row) 1 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            status.label, Modifier.background(status.tile.fill, RoundedCornerShape(20.dp))
                .padding(horizontal = 8.dp, vertical = 3.dp),
            color = status.tile.tint, fontSize = 11.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium,
        )
        if (row) Icon(WcxIcons.ChevronRight, null, Modifier.size(15.dp), tint = Dashboard.muted)
    }
}

@Composable
private fun HealthNote(title: String, body: String) {
    Column(Modifier.fillMaxWidth().background(Dashboard.canvas, RoundedCornerShape(14.dp)).padding(13.dp)) {
        Text(title, color = Dashboard.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Text(body, Modifier.padding(top = 6.dp), color = Dashboard.muted, fontSize = 13.sp, lineHeight = 21.sp)
    }
}

@Composable
private fun HealthButton(
    label: String,
    modifier: Modifier,
    icon: ImageVector? = null,
    primary: Boolean = false,
    onClick: () -> Unit,
) {
    val textColor = if (!primary) Dashboard.active else if (Dashboard.themed) MaterialTheme.colorScheme.onPrimary else Color.White
    Row(
        modifier.clip(RoundedCornerShape(13.dp)).background(if (primary) Dashboard.accent else Dashboard.track)
            .clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(18.dp), tint = textColor)
            Spacer(Modifier.width(6.dp))
        }
        Text(label, color = textColor, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun HealthSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Dashboard.card,
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}
