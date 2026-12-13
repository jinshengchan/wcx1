package com.Johnny.wcx.activity

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.Keep
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.Johnny.wcx.features.items.payment.RedPacketStatsFeature
import com.Johnny.wcx.features.items.payment.stats.PacketPeriod
import com.Johnny.wcx.features.items.payment.stats.RedPacketRecordEntity
import com.Johnny.wcx.features.items.payment.stats.RedPacketStatsManager
import com.Johnny.wcx.features.items.payment.stats.RedPacketStatsManager.Report
import com.Johnny.wcx.ui.content.Button
import com.Johnny.wcx.ui.content.TextButton
import com.Johnny.wcx.ui.dashboard.Dashboard
import com.Johnny.wcx.ui.dashboard.DashboardButton
import com.Johnny.wcx.ui.dashboard.DashboardCard
import com.Johnny.wcx.ui.dashboard.DashboardHeader
import com.Johnny.wcx.ui.dashboard.DashboardRow
import com.Johnny.wcx.ui.dashboard.WcxIcons
import com.Johnny.wcx.ui.utils.theme.ModuleTheme
import com.Johnny.wcx.utils.WeLogger
import com.Johnny.wcx.utils.android.showToast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Keep
class RedPacketStatsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { ModuleTheme { RedPacketStatsScreen(this@RedPacketStatsActivity) } }
    }
}

private data class StatsState(val report: Report? = null, val message: String = "正在读取本机记录…")

/** 跟随真实 Activity，而非设置弹窗的独立生命周期。切回前台时重新核对开关和当前账号。 */
@Composable
private fun rememberStats(
    host: ComponentActivity,
    period: PacketPeriod,
    revision: Int,
    preview: Boolean,
): StatsState {
    var state by remember(host, period, revision) { mutableStateOf(StatsState()) }
    LaunchedEffect(host, period, revision) {
        host.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                state = try {
                    val report = RedPacketStatsManager.loadReport(period, preview)
                    when {
                        report != null -> StatsState(report)
                        !RedPacketStatsManager.isEnabled() -> StatsState(message = "如需记录，请在「红包与支付」开启「抢红包金额统计」")
                        else -> StatsState(message = "当前账号未就绪，请稍后重试")
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    WeLogger.e("RedPacketStats", "failed to load local summary", e)
                    StatsState(message = "读取失败，请刷新重试")
                }
                awaitCancellation()
            } finally {
                state = StatsState()
            }
        }
    }
    return state
}

/** 入口只展示已有的本地数据，不改变统计开关或弹窗中未保存的设置。 */
@Composable
internal fun RedPacketStatsPreview(host: ComponentActivity) {
    val state = rememberStats(host, PacketPeriod(), 0, preview = true)
    val report = state.report
    val today = report?.today
    val week = report?.week
    DashboardCard {
        DashboardRow(
            title = "领取统计",
            icon = WcxIcons.Wallet,
            summary = if (report == null || today == null || week == null) state.message else {
                "今日 ${money(today.total)}（${today.count} 笔） · 本周 ${money(week.total)}\n" +
                    "累计 ${money(report.total.total)}（${report.total.count} 笔） · 未抢到 ${report.total.missedCount} 笔"
            },
            onClick = { RedPacketStatsFeature.onClick(host) },
        )
    }
}

@Composable
private fun RedPacketStatsScreen(host: ComponentActivity) {
    val scope = rememberCoroutineScope()
    var year by rememberSaveable { mutableStateOf<Int?>(null) }
    var month by rememberSaveable { mutableStateOf<Int?>(null) }
    val yearsScroll = rememberScrollState()
    val monthsScroll = key(year) { rememberScrollState() }
    var revision by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    val period = PacketPeriod(year, month)
    val state = rememberStats(host, period, revision, preview = false)
    val report = state.report
    var confirmClear by remember(report) { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(Dashboard.canvas).safeDrawingPadding()) {
        DashboardHeader("抢红包金额统计", onBack = { host.finish() }) {
            DashboardButton(WcxIcons.RefreshCcw, "刷新", onClick = { if (!busy) revision++ })
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (report == null) {
                item { Text(state.message, color = Dashboard.muted) }
            } else {
                item {
                    PeriodSelector(report, yearsScroll, monthsScroll) {
                        month = it.month
                        year = it.year
                    }
                    SummaryCard(report)
                }
                item {
                    Text("仅显示当前账号。未标明账号的旧记录仍保留，不显示也不清空。", fontSize = 12.sp, color = Dashboard.muted)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                busy = true
                                scope.launch {
                                    try {
                                        showToast(RedPacketStatsManager.exportText(report).message)
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                            enabled = !busy && report.size > 0,
                            modifier = Modifier.weight(1f),
                        ) { Text("导出所选记录") }
                        TextButton(
                            onClick = { confirmClear = true },
                            enabled = !busy && report.size > 0,
                            modifier = Modifier.weight(1f),
                        ) { Text("清空所选记录") }
                    }
                }
                item {
                    val label = when {
                        report.size == 0L -> "该时段暂无记录"
                        report.size > report.records.size -> "共 ${report.size} 笔 · 最近 ${report.records.size} 笔"
                        else -> "记录明细 · ${report.size} 笔"
                    }
                    Text(label, color = Dashboard.ink, fontWeight = FontWeight.SemiBold)
                }
                items(report.records, key = { it.id }) { RecordRow(it, report.zone) }
            }
        }
    }

    if (report != null && confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清空所选记录？") },
            text = { Text("将永久删除当前账号「${report.period.label}」的全部 ${report.size} 笔本机记录，无法撤销。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    busy = true
                    scope.launch {
                        try {
                            val cleared = RedPacketStatsManager.clear(report)
                            showToast(if (cleared) "已清空所选记录" else "清空未完成，请核对最新记录")
                            revision++
                        } finally {
                            busy = false
                        }
                    }
                }) { Text("确认清空") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun PeriodSelector(
    report: Report,
    yearsScroll: ScrollState,
    monthsScroll: ScrollState,
    select: (PacketPeriod) -> Unit,
) {
    val period = report.period
    Row(Modifier.fillMaxWidth().horizontalScroll(yearsScroll), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(period.year == null, { select(PacketPeriod()) }, { Text("全部时间") })
        report.years.forEach { year ->
            FilterChip(period.year == year, { select(PacketPeriod(year)) }, { Text("${year}年") })
        }
    }
    val year = period.year ?: return
    Row(Modifier.fillMaxWidth().horizontalScroll(monthsScroll), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(period.month == null, { select(PacketPeriod(year)) }, { Text("全年") })
        // 清空所选月份后仍显示该筛选，避免空结果看起来像是全年无记录。
        if (period.month != null && period.month !in report.months) {
            FilterChip(true, { select(PacketPeriod(year)) }, { Text("${period.month}月 · 暂无记录") })
        }
        report.months.forEach { (month, stats) ->
            FilterChip(
                selected = period.month == month,
                onClick = { select(PacketPeriod(year, month)) },
                label = {
                    val misses = if (stats.missedCount == 0L) "" else " · 未抢到 ${stats.missedCount}笔"
                    Text("${month}月 · ${money(stats.total)} · ${stats.count}笔$misses")
                },
            )
        }
    }
}

@Composable
private fun SummaryCard(report: Report) {
    val total = report.total
    DashboardCard {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${report.period.label} · 已领取", color = Dashboard.muted, fontSize = 13.sp)
            Text(money(total.total), fontWeight = FontWeight.Bold, fontSize = 27.sp, color = Dashboard.active)
            StatItem("领取 ${total.count} 笔", "未抢到 ${total.missedCount} 笔")
            StatItem("单个平均", money(if (total.count == 0L) 0.0 else total.total / total.count))
            report.today?.let { StatItem("今日", "${money(it.total)} · ${it.count} 笔 · 未抢到 ${it.missedCount} 笔") }
            report.week?.let { StatItem("本周", money(it.total)) }
        }
    }
}

@Composable
private fun StatItem(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = Dashboard.muted, fontSize = 14.sp)
        Text(value, color = Dashboard.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun RecordRow(record: RedPacketRecordEntity, zone: ZoneId) {
    DashboardCard {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = record.chatName.ifBlank { "未知会话" },
                    color = Dashboard.ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = if (record.missedReason == null) money(record.money) else "未抢到",
                    color = if (record.missedReason == null) Dashboard.active else Dashboard.muted,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text("发送人：${record.senderName.ifBlank { "未知" }}　${record.msgType}", fontSize = 13.sp, color = Dashboard.muted)
            record.missedReason?.let { Text(it, fontSize = 13.sp, color = Dashboard.muted) }
            Text(timestamp.format(Instant.ofEpochMilli(record.timestamp).atZone(zone)), fontSize = 12.sp, color = Dashboard.muted)
        }
    }
}

private val timestamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US)
private fun money(value: Double): String = String.format(Locale.US, "¥%.2f", value)
