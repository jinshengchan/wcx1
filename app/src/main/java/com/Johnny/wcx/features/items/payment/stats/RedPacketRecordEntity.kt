package com.Johnny.wcx.features.items.payment.stats

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 本地抢红包统计记录（仅本机保存，不上传）。
 *
 * 旧记录没有红包 ID，保留原有数据。新记录按领取账号和红包 ID 去重。
 */
@Entity(tableName = "red_packet_records", indices = [Index(value = ["accountId", "sendId"], unique = true)])
data class RedPacketRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    /** 抢到红包的时间（毫秒时间戳）。 */
    val timestamp: Long,
    /** 发送人昵称；解析失败时为空字符串。 */
    val senderName: String,
    /** 会话名（群聊/私聊显示名）；解析失败时为空字符串。 */
    val chatName: String,
    /** 抢到金额（元，由回调中的“分”换算而来）。 */
    val money: Double,
    /** 红包类型展示文本（普通红包/拼手气红包等）。 */
    val msgType: String,
    val accountId: String? = null,
    val sendId: String? = null,
    val missedReason: String? = null,
)
