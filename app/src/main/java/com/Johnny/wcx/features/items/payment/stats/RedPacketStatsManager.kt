package com.Johnny.wcx.features.items.payment.stats

import androidx.room.withTransaction
import com.Johnny.wcx.features.api.core.WeApi
import com.Johnny.wcx.preferences.WePrefs
import com.Johnny.wcx.utils.HostInfo
import com.Johnny.wcx.utils.WeLogger
import com.Johnny.wcx.utils.fs.KnownPaths
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Calendar
import java.util.Locale
import kotlin.io.path.createDirectories
import kotlin.io.path.div
import kotlin.io.path.writeText

/**
 * 抢红包金额统计的本地数据管理。
 *
 * 线程约束：所有数据库读写/文件导出都在 IO 协程执行，严禁主线程 IO。
 * 容错：全部逻辑 try-catch；任一环节异常仅记日志，不影响抢红包核心流程与微信稳定性。
 */
object RedPacketStatsManager {

    private const val TAG = "RedPacketStatsManager"

    /** 功能开关配置键：与 @Feature(name=...) 保持一致（工程以 @Feature name 为 SP 键）。 */
    private const val ENABLED_KEY = "抢红包金额统计"

    /** 最近记录列表展示条数上限（避免一次性加载过多数据）。 */
    private const val RECENT_LIMIT = 200

    /** 进程级 IO 作用域：写库/导出都是短任务，随进程存活，不持有 Activity 引用。 */
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 开关关闭时调用方不应进入本类任何读写路径。 */
    fun isEnabled(): Boolean =
        runCatching { WePrefs.getBoolOrFalse(ENABLED_KEY) }.getOrDefault(false)

    fun recordResult(
        accountId: String,
        sendId: String,
        senderName: String?,
        chatName: String?,
        money: Double,
        msgType: String,
        timestamp: Long,
        missedReason: String? = null,
    ) {
        if (accountId.isBlank() || sendId.isBlank() || !money.isFinite() || (missedReason == null && money <= 0)) return

        ioScope.launch {
            runCatching {
                RedPacketStatsDatabase.get(HostInfo.application).dao().recordResult(
                    RedPacketRecordEntity(
                        timestamp = timestamp,
                        senderName = senderName.orEmpty(),
                        chatName = chatName.orEmpty(),
                        money = if (missedReason == null) money else 0.0,
                        msgType = msgType,
                        accountId = accountId,
                        sendId = sendId,
                        missedReason = missedReason,
                    )
                )
            }.onFailure { WeLogger.e(TAG, "failed to insert red packet record", it) }
        }
    }

    internal data class Report(
        val accountId: String,
        val period: PacketPeriod,
        val zone: ZoneId,
        val total: RedPacketAgg,
        val today: RedPacketAgg?,
        val week: RedPacketAgg?,
        val years: List<Int>,
        val months: Map<Int, RedPacketAgg>,
        val records: List<RedPacketRecordEntity>,
    ) {
        val size get() = total.count + total.missedCount
    }

    // 账号来源与原有写入端一致。主开关关闭或账号未就绪时，绝不退回整库查询。
    private fun currentAccount(): String? = if (isEnabled()) {
        runCatching { WeApi.selfWxId }.getOrNull()?.takeIf { it.isNotBlank() }
    } else null

    private fun Report.isCurrent() = currentAccount() == accountId && zone == ZoneId.systemDefault()

    /** 设置卡片只查聚合值。详情页的范围、汇总、明细在同一数据库快照中读取。 */
    internal suspend fun loadReport(period: PacketPeriod, preview: Boolean): Report? = withContext(Dispatchers.IO) {
        val account = currentAccount() ?: return@withContext null
        val zone = ZoneId.systemDefault()
        val date = LocalDate.now(zone)
        val window = period.window(zone)
        val db = RedPacketStatsDatabase.get(HostInfo.application)
        db.withTransaction {
            val dao = db.dao()
            suspend fun stats(range: PacketWindow) = dao.stats(account, range.start, range.end)
            val firstYear = if (preview) null else dao.firstTimestamp(account)?.let {
                Instant.ofEpochMilli(it).atZone(zone).year.coerceIn(1970, date.year)
            }
            val year = period.year
            val months = if (year == null || preview) emptyMap() else {
                val fullYear = PacketPeriod(year).window(zone)
                monthlyStats(dao.amounts(account, fullYear.start, fullYear.end), zone)
            }
            Report(
                accountId = account,
                period = period,
                zone = zone,
                total = stats(window),
                today = if (year == null) stats(PacketWindow.today(date, zone)) else null,
                week = if (year == null) stats(PacketWindow.week(date, zone)) else null,
                years = if (preview) emptyList() else
                    (date.year downTo minOf(firstYear ?: date.year, year ?: date.year)).toList(),
                months = months,
                records = if (preview) emptyList() else dao.records(account, window.start, window.end, RECENT_LIMIT),
            )
        }.takeIf { it.isCurrent() }
    }

    internal suspend fun clear(report: Report): Boolean = withContext(Dispatchers.IO) {
        if (!report.isCurrent()) return@withContext false
        try {
            val db = RedPacketStatsDatabase.get(HostInfo.application)
            val range = report.period.window(report.zone)
            db.withTransaction {
                val dao = db.dao()
                // 确认框弹出后若统计有变，刷新再确认，不把新收到的记录一并清掉。
                if (dao.stats(report.accountId, range.start, range.end) != report.total || !report.isCurrent()) {
                    return@withTransaction false
                }
                check(dao.clear(report.accountId, range.start, range.end).toLong() == report.size)
                true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            WeLogger.e(TAG, "failed to clear red packet records", e)
            false
        }
    }

    data class ExportResult(val success: Boolean, val message: String)

    /** 导出当前账号所选时段的完整明细（不受 200 笔列表上限影响）。 */
    internal suspend fun exportText(report: Report): ExportResult = withContext(Dispatchers.IO) {
        val changed = ExportResult(false, "账号、统计开关或时区已改变，请刷新重试")
        if (!report.isCurrent()) return@withContext changed
        try {
            val db = RedPacketStatsDatabase.get(HostInfo.application)
            val range = report.period.window(report.zone)
            val (records, total) = db.withTransaction {
                val dao = db.dao()
                dao.records(report.accountId, range.start, range.end, -1) to
                    dao.stats(report.accountId, range.start, range.end)
            }
            val now = System.currentTimeMillis()

            val text = buildString {
                appendLine("抢红包金额统计导出")
                appendLine("范围：当前账号 · ${report.period.label}")
                appendLine("导出时间：${formatTime(now)}")
                appendLine("累计：${total.count} 笔，总额 ¥${formatMoney(total.total)}")
                appendLine("未抢到：${total.missedCount} 笔")
                appendLine("平均：¥${formatMoney(if (total.count > 0) total.total / total.count else 0.0)}")
                appendLine("----------------------------------------")
                if (records.isEmpty()) {
                    appendLine("（暂无记录）")
                } else {
                    records.forEach { record ->
                        appendLine(
                            "${formatTime(record.timestamp)} | " +
                                "${record.senderName} | ${record.chatName} | " +
                                "${record.missedReason?.let { "未抢到（$it）" } ?: "¥${formatMoney(record.money)}"} | " +
                                record.msgType
                        )
                    }
                }
            }

            val targetDir = runCatching { KnownPaths.moduleData }
                .onFailure { WeLogger.e(TAG, "failed to resolve export directory", it) }
                .getOrNull() ?: return@withContext ExportResult(false, "导出目录不可用")

            runCatching { targetDir.createDirectories() }
                .onFailure { WeLogger.e(TAG, "failed to create export directory", it) }
                .getOrNull() ?: return@withContext ExportResult(false, "创建导出目录失败")

            val fileName = "red_packet_stats_export_${formatFileStamp(now)}_${now % 1000}.txt"
            if (!report.isCurrent()) return@withContext changed
            val targetFile = targetDir / fileName
            targetFile.writeText(text, Charsets.UTF_8)
            ExportResult(true, targetFile.toString())
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            WeLogger.e(TAG, "failed to export red packet stats (IOException)", e)
            ExportResult(false, "导出失败：${e.message.orEmpty()}")
        } catch (e: SecurityException) {
            WeLogger.e(TAG, "failed to export red packet stats (SecurityException)", e)
            ExportResult(false, "导出失败：存储权限不足")
        } catch (e: Exception) {
            WeLogger.e(TAG, "failed to export red packet stats", e)
            ExportResult(false, "导出失败：${e.message.orEmpty()}")
        }
    }

    private fun formatMoney(value: Double): String = String.format(Locale.US, "%.2f", value)

    private fun formatTime(millis: Long): String {
        val calendar = Calendar.getInstance().apply { timeInMillis = millis }
        return String.format(
            Locale.US,
            "%04d-%02d-%02d %02d:%02d:%02d",
            calendar.get(Calendar.YEAR),
            calendar.get(Calendar.MONTH) + 1,
            calendar.get(Calendar.DAY_OF_MONTH),
            calendar.get(Calendar.HOUR_OF_DAY),
            calendar.get(Calendar.MINUTE),
            calendar.get(Calendar.SECOND),
        )
    }

    private fun formatFileStamp(millis: Long): String {
        val calendar = Calendar.getInstance().apply { timeInMillis = millis }
        return String.format(
            Locale.US,
            "%04d%02d%02d_%02d%02d%02d",
            calendar.get(Calendar.YEAR),
            calendar.get(Calendar.MONTH) + 1,
            calendar.get(Calendar.DAY_OF_MONTH),
            calendar.get(Calendar.HOUR_OF_DAY),
            calendar.get(Calendar.MINUTE),
            calendar.get(Calendar.SECOND),
        )
    }
}
