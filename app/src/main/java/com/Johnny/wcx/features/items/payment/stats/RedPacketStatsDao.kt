package com.Johnny.wcx.features.items.payment.stats

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

/** Room 聚合查询结果：笔数与总额。 */
data class RedPacketAgg(
    val count: Long = 0L,
    val total: Double = 0.0,
    val missedCount: Long = 0L,
)

@Dao
interface RedPacketStatsDao {

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(record: RedPacketRecordEntity): Long

    @Query(
        """
        UPDATE red_packet_records
        SET timestamp = :timestamp, senderName = :senderName, chatName = :chatName,
            money = :money, msgType = :msgType, missedReason = NULL
        WHERE accountId = :accountId AND sendId = :sendId AND missedReason IS NOT NULL
        """
    )
    suspend fun promoteToSuccess(
        accountId: String,
        sendId: String,
        timestamp: Long,
        senderName: String,
        chatName: String,
        money: Double,
        msgType: String,
    )

    @Transaction
    suspend fun recordResult(record: RedPacketRecordEntity) {
        if (insert(record) == -1L && record.missedReason == null && record.accountId != null && record.sendId != null) {
            promoteToSuccess(
                record.accountId, record.sendId, record.timestamp, record.senderName, record.chatName,
                record.money, record.msgType,
            )
        }
    }

    /** 累计统计（全部记录）。 */
    @Query(
        "SELECT COUNT(*) - COUNT(missedReason) AS count, COALESCE(SUM(money), 0) AS total, " +
            "COUNT(missedReason) AS missedCount " +
            "FROM red_packet_records"
    )
    suspend fun totalStats(): RedPacketAgg

    /** 今日统计（自 [startMillis] 起的记录）。 */
    @Query(
        "SELECT COUNT(*) - COUNT(missedReason) AS count, COALESCE(SUM(money), 0) AS total, " +
            "COUNT(missedReason) AS missedCount " +
            "FROM red_packet_records WHERE timestamp >= :startMillis"
    )
    suspend fun sinceStats(startMillis: Long): RedPacketAgg

    /** 最近的记录（统计页列表展示用，按时间倒序）。 */
    @Query("SELECT * FROM red_packet_records ORDER BY timestamp DESC LIMIT :limit")
    suspend fun recentRecords(limit: Int): List<RedPacketRecordEntity>

    /** 全部记录（导出用，按时间倒序）。 */
    @Query("SELECT * FROM red_packet_records ORDER BY timestamp DESC")
    suspend fun allRecords(): List<RedPacketRecordEntity>

    /** 清空全部记录。 */
    @Query("DELETE FROM red_packet_records")
    suspend fun clearAll()
}
