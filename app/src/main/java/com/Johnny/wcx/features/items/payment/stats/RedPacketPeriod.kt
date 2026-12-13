package com.Johnny.wcx.features.items.payment.stats

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import kotlin.math.roundToLong

/** 统计、列表、导出和清空共用同一个半开区间，包含起点、不含终点。 */
internal data class PacketWindow(val start: Long, val end: Long) {
    companion object {
        fun dates(first: LocalDate, afterLast: LocalDate, zone: ZoneId) = PacketWindow(
            first.atStartOfDay(zone).toInstant().toEpochMilli(),
            afterLast.atStartOfDay(zone).toInstant().toEpochMilli(),
        )

        fun today(date: LocalDate, zone: ZoneId) = dates(date, date.plusDays(1), zone)

        fun week(date: LocalDate, zone: ZoneId): PacketWindow {
            val monday = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            return dates(monday, monday.plusWeeks(1), zone)
        }
    }
}

internal data class PacketPeriod(val year: Int? = null, val month: Int? = null) {
    init {
        require(month == null || (year != null && month in 1..12))
    }

    val label: String get() = when {
        year == null -> "全部时间"
        month == null -> "${year}年"
        else -> "${year}年${month}月"
    }

    fun window(zone: ZoneId): PacketWindow {
        if (year == null) return PacketWindow(Long.MIN_VALUE, Long.MAX_VALUE)
        val first = LocalDate.of(year, month ?: 1, 1)
        return PacketWindow.dates(first, if (month == null) first.plusYears(1) else first.plusMonths(1), zone)
    }
}

/** Room 聚合查询结果：笔数与总额。 */
data class RedPacketAgg(
    val count: Long = 0L,
    val total: Double = 0.0,
    val missedCount: Long = 0L,
)

/** 年度分月统计只读取本年时间和金额，不把姓名、会话等全部明细加载到内存。 */
data class PacketAmount(val timestamp: Long, val received: Double?)

internal fun monthlyStats(rows: List<PacketAmount>, zone: ZoneId): Map<Int, RedPacketAgg> {
    return rows.groupBy { Instant.ofEpochMilli(it.timestamp).atZone(zone).monthValue }
        .mapValues { (_, entries) ->
            val missed = entries.count { it.received == null }.toLong()
            val cents = entries.sumOf { ((it.received ?: 0.0) * 100).roundToLong() }
            RedPacketAgg(entries.size - missed, cents / 100.0, missed)
        }
        .toSortedMap(reverseOrder())
}
