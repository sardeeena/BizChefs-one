package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        BusinessEntity::class,
        BusinessMemberEntity::class,
        AiAgentEntity::class,
        BusinessTaskEntity::class,
        ApprovalRequestEntity::class,
        FinancialRecordEntity::class,
        NotificationEntity::class,
        AuditEventEntity::class,
        AutomationRuleEntity::class,
        AutomationLogEntity::class,
        ChannelConfigEntity::class,
        AssistantMessageEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class BizChefsDatabase : RoomDatabase() {
    abstract fun businessDao(): BusinessDao
    abstract fun businessMemberDao(): BusinessMemberDao
    abstract fun aiAgentDao(): AiAgentDao
    abstract fun businessTaskDao(): BusinessTaskDao
    abstract fun approvalRequestDao(): ApprovalRequestDao
    abstract fun financialRecordDao(): FinancialRecordDao
    abstract fun notificationDao(): NotificationDao
    abstract fun auditEventDao(): AuditEventDao
    abstract fun automationDao(): AutomationDao
    abstract fun channelConfigDao(): ChannelConfigDao
    abstract fun assistantMessageDao(): AssistantMessageDao

    companion object {
        @Volatile
        private var INSTANCE: BizChefsDatabase? = null

        fun getInstance(context: Context): BizChefsDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    BizChefsDatabase::class.java,
                    "bizchefs_one_vault.db"
                ).build().also { INSTANCE = it }
            }
    }
}
