package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface BusinessDao {
    @Query("SELECT * FROM businesses ORDER BY createdAt DESC")
    fun observeBusinesses(): Flow<List<BusinessEntity>>

    @Query("SELECT * FROM businesses WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): BusinessEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: BusinessEntity)

    @Query("DELETE FROM businesses WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface BusinessMemberDao {
    @Query("SELECT * FROM business_members WHERE businessId = :businessId ORDER BY addedAt DESC")
    fun observeMembersForBusiness(businessId: String): Flow<List<BusinessMemberEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: BusinessMemberEntity)

    @Query("DELETE FROM business_members WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface AiAgentDao {
    @Query("SELECT * FROM ai_agents ORDER BY createdAt DESC")
    fun observeAllAgents(): Flow<List<AiAgentEntity>>

    @Query("SELECT * FROM ai_agents WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): AiAgentEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: AiAgentEntity)

    @Query("UPDATE ai_agents SET status = :status WHERE id = :id")
    suspend fun updateStatus(id: String, status: String)

    @Query("UPDATE ai_agents SET lastActiveAt = :timestamp WHERE id = :id")
    suspend fun updateLastActive(id: String, timestamp: Long)

    @Query("DELETE FROM ai_agents WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface BusinessTaskDao {
    @Query("SELECT * FROM business_tasks ORDER BY dueAt ASC, createdAt DESC")
    fun observeAllTasks(): Flow<List<BusinessTaskEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: BusinessTaskEntity)

    @Query("UPDATE business_tasks SET status = :status WHERE id = :id")
    suspend fun updateStatus(id: String, status: String)

    @Query("DELETE FROM business_tasks WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface ApprovalRequestDao {
    @Query("SELECT * FROM approval_requests ORDER BY createdAt DESC")
    fun observeAllApprovals(): Flow<List<ApprovalRequestEntity>>

    @Query("SELECT * FROM approval_requests WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ApprovalRequestEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ApprovalRequestEntity)

    @Query("UPDATE approval_requests SET status = :status, resolvedAt = :resolvedAt WHERE id = :id")
    suspend fun resolve(id: String, status: String, resolvedAt: Long)
}

@Dao
interface FinancialRecordDao {
    @Query("SELECT * FROM financial_records ORDER BY recordedAt DESC")
    fun observeAllRecords(): Flow<List<FinancialRecordEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: FinancialRecordEntity)
}

@Dao
interface NotificationDao {
    @Query("SELECT * FROM notifications ORDER BY createdAt DESC")
    fun observeAllNotifications(): Flow<List<NotificationEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: NotificationEntity)

    @Query("UPDATE notifications SET isRead = 1 WHERE id = :id")
    suspend fun markRead(id: String)
}

@Dao
interface AuditEventDao {
    @Query("SELECT * FROM audit_events ORDER BY timestamp DESC LIMIT 150")
    fun observeRecentEvents(): Flow<List<AuditEventEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: AuditEventEntity)
}

@Dao
interface AutomationDao {
    @Query("SELECT * FROM automation_rules ORDER BY createdAt DESC")
    fun observeRules(): Flow<List<AutomationRuleEntity>>

    @Query("SELECT * FROM automation_logs ORDER BY timestamp DESC LIMIT 100")
    fun observeLogs(): Flow<List<AutomationLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRule(entity: AutomationRuleEntity)

    @Query("UPDATE automation_rules SET enabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: String, enabled: Boolean)

    @Query("UPDATE automation_rules SET lastRunAt = :lastRunAt WHERE id = :id")
    suspend fun updateLastRun(id: String, lastRunAt: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLog(entity: AutomationLogEntity)

    @Query("DELETE FROM automation_rules WHERE id = :id")
    suspend fun deleteRule(id: String)
}

@Dao
interface ChannelConfigDao {
    @Query("SELECT * FROM channel_configs")
    fun observeConfigs(): Flow<List<ChannelConfigEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ChannelConfigEntity)
}

@Dao
interface AssistantMessageDao {
    @Query("SELECT * FROM assistant_messages WHERE conversationKey = :conversationKey ORDER BY createdAt ASC")
    fun observeConversation(conversationKey: String): Flow<List<AssistantMessageEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: AssistantMessageEntity)

    @Query("UPDATE assistant_messages SET actionResolved = 1 WHERE id = :id")
    suspend fun markActionResolved(id: String)

    @Query("DELETE FROM assistant_messages WHERE conversationKey = :conversationKey")
    suspend fun clearConversation(conversationKey: String)
}
