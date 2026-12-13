// kotlinc app/src/main/java/com/Johnny/wcx/features/items/payment/stats/RedPacketPeriod.kt \
//   scripts/test-red-packet-period.kt -include-runtime -d /tmp/period.jar && java -jar /tmp/period.jar
package com.Johnny.wcx.features.items.payment.stats

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

fun main() {
    fun utc(value: String) = Instant.parse(value).toEpochMilli()
    val china = ZoneId.of("Asia/Shanghai")
    val leap = PacketPeriod(2024, 2).window(china)
    check(leap.start == utc("2024-01-31T16:00:00Z"))
    check(leap.end == utc("2024-02-29T16:00:00Z"))
    check(leap.end == PacketPeriod(2024, 3).window(china).start)
    check(PacketPeriod(2025, 12).window(china).end == PacketPeriod(2026).window(china).start)
    check(PacketWindow.week(LocalDate.of(2026, 1, 4), china) ==
        PacketWindow(utc("2025-12-28T16:00:00Z"), utc("2026-01-04T16:00:00Z")))
    val dst = ZoneId.of("America/New_York")
    fun dayHours(date: String) = PacketWindow.today(LocalDate.parse(date), dst).run { (end - start) / 3_600_000 }
    check(dayHours("2026-03-08") == 23L)
    check(dayHours("2026-11-01") == 25L)
    check(runCatching { PacketPeriod(month = 2) }.isFailure)
    check(runCatching { PacketPeriod(2026, 13) }.isFailure)
    val report = monthlyStats(
        listOf(
            PacketAmount(leap.start - 1, null),
            PacketAmount(leap.start, 0.1), PacketAmount(leap.end - 1, 0.2),
            PacketAmount(leap.start, null), PacketAmount(leap.end, 1.0),
        ),
        china,
    )
    check(report.keys.toList() == listOf(3, 2, 1))
    check(report[1] == RedPacketAgg(0, 0.0, 1))
    check(report[2] == RedPacketAgg(2, 0.3, 1))
    check(report[3] == RedPacketAgg(1, 1.0, 0))
    check(monthlyStats(emptyList(), china).isEmpty())
    println("PASS: 14 time-window and monthly-report checks")
}
