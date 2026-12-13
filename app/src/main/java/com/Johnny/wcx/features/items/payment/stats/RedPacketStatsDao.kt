package com.Johnny.wcx.features.items.payment.stats

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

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

    // v1 中没有账号标记的记录原样保留，不能随意归到当前账号，也不连带清空。
    @Query("SELECT MIN(timestamp) FROM red_packet_records WHERE accountId = :accountId")
    suspend fun firstTimestamp(accountId: String): Long?

    @Query(
        """
        SELECT COUNT(*) - COUNT(missedReason) AS count,
               COALESCE(SUM(CASE WHEN missedReason IS NULL THEN ROUND(money * 100) ELSE 0 END), 0) / 100.0 AS total,
               COUNT(missedReason) AS missedCount
        FROM red_packet_records
        WHERE accountId = :accountId AND timestamp >= :start AND timestamp < :end
        """
    )
    suspend fun stats(accountId: String, start: Long, end: Long): RedPacketAgg

    @Query(
        """
        SELECT timestamp, CASE WHEN missedReason IS NULL THEN money ELSE NULL END AS received
        FROM red_packet_records
        WHERE accountId = :accountId AND timestamp >= :start AND timestamp < :end
        """
    )
    suspend fun amounts(accountId: String, start: Long, end: Long): List<PacketAmount>

    /** 页面只读最近 200 笔；导出用 LIMIT -1，范围仍受账号和日期约束。 */
    @Query(
        """
        SELECT * FROM red_packet_records
        WHERE accountId = :accountId AND timestamp >= :start AND timestamp < :end
        ORDER BY timestamp DESC, id DESC LIMIT :limit
        """
    )
    suspend fun records(accountId: String, start: Long, end: Long, limit: Int): List<RedPacketRecordEntity>

    @Query(
        """
        DELETE FROM red_packet_records
        WHERE accountId = :accountId AND timestamp >= :start AND timestamp < :end
        """
    )
    suspend fun clear(accountId: String, start: Long, end: Long): Int
}
