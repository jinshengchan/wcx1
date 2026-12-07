package com.Johnny.wcx.features.items.payment.stats

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * 抢红包金额统计的本地数据库。
 *
 * 与 agent 的 WeAgentDatabase 相互独立（不同库文件），互不影响。
 * 保留 v1 已有的金额记录，新的结果按领取账号和红包 ID 去重。
 */
@Database(
    entities = [RedPacketRecordEntity::class],
    version = 2,
    exportSchema = false,
)
abstract class RedPacketStatsDatabase : RoomDatabase() {

    abstract fun dao(): RedPacketStatsDao

    companion object {
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE red_packet_records ADD COLUMN accountId TEXT")
                db.execSQL("ALTER TABLE red_packet_records ADD COLUMN sendId TEXT")
                db.execSQL("ALTER TABLE red_packet_records ADD COLUMN missedReason TEXT")
                db.execSQL("CREATE UNIQUE INDEX index_red_packet_records_accountId_sendId ON red_packet_records (accountId, sendId)")
            }
        }

        @Volatile
        private var instance: RedPacketStatsDatabase? = null

        fun get(context: Context): RedPacketStatsDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    RedPacketStatsDatabase::class.java,
                    "red_packet_stats.db",
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
