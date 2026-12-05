package com.example.data.local

import androidx.annotation.VisibleForTesting
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface OwnerWorkspaceDao {
    @Query("SELECT * FROM owner_workspaces WHERE ownerId = :ownerId LIMIT 1")
    suspend fun getById(ownerId: String): OwnerWorkspaceEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(entity: OwnerWorkspaceEntity): Long
}

@Dao
interface BusinessDao {
    @Query("SELECT * FROM businesses WHERE ownerId = :ownerId AND active = 1 ORDER BY createdAt DESC")
    fun observeBusinessesForOwner(ownerId: String): Flow<List<BusinessEntity>>

    @Query("SELECT id FROM businesses WHERE ownerId = :ownerId")
    fun observeAllBusinessIdsForOwner(ownerId: String): Flow<List<String>>

    @VisibleForTesting(otherwise = VisibleForTesting.NONE)
    @Query("SELECT * FROM businesses WHERE active = 1 ORDER BY createdAt DESC")
    fun observeBusinesses(): Flow<List<BusinessEntity>>

    @Query("SELECT * FROM businesses WHERE id = :id AND ownerId = :ownerId LIMIT 1")
    suspend fun getByIdForOwner(id: String, ownerId: String): BusinessEntity?

    @VisibleForTesting(otherwise = VisibleForTesting.NONE)
    @Query("SELECT * FROM businesses WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): BusinessEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun upsert(entity: BusinessEntity)

    @Query("UPDATE businesses SET active = 0 WHERE id = :id AND ownerId = :ownerId")
    suspend fun deactivate(id: String, ownerId: String): Int

    @Query("DELETE FROM businesses WHERE id = :id AND ownerId = :ownerId")
    suspend fun deleteById(id: String, ownerId: String): Int
}

@Dao
interface BusinessMemberDao {
    @Query("""
        SELECT m.* FROM business_members m
        INNER JOIN businesses b ON b.id = m.businessId
        WHERE m.businessId = :businessId AND b.ownerId = :ownerId
        ORDER BY m.addedAt DESC
    """)
    fun observeMembersForOwner(businessId: String, ownerId: String): Flow<List<BusinessMemberEntity>>

    @Query("""
        SELECT COUNT(*) FROM business_members m
        INNER JOIN businesses b ON b.id = m.businessId
        WHERE m.businessId = :businessId AND b.ownerId = :ownerId
    """)
    suspend fun countForBusinessForOwner(businessId: String, ownerId: String): Int

    @VisibleForTesting(otherwise = VisibleForTesting.NONE)
    @Query("SELECT * FROM business_members WHERE businessId = :businessId ORDER BY addedAt DESC")
    fun observeMembersForBusiness(businessId: String): Flow<List<BusinessMemberEntity>>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun upsert(entity: BusinessMemberEntity)

    @Query(
        """
        DELETE FROM business_members
        WHERE id = :id AND businessId = :businessId
          AND EXISTS (SELECT 1 FROM businesses WHERE id = :businessId AND ownerId = :ownerId)
        """
    )
    suspend fun deleteById(id: String, businessId: String, ownerId: String): Int
}

@Dao
interface AiAgentDao {
    @Query("SELECT * FROM ai_agents WHERE ownerId = :ownerId ORDER BY createdAt DESC")
    fun observeAgentsForOwner(ownerId: String): Flow<List<AiAgentEntity>>

    @Query("SELECT COUNT(*) FROM ai_agents WHERE businessId = :businessId AND ownerId = :ownerId")
    suspend fun countForBusinessForOwner(businessId: String, ownerId: String): Int

    @Query("SELECT * FROM ai_agents WHERE id = :id AND ownerId = :ownerId LIMIT 1")
    suspend fun getByIdForOwner(id: String, ownerId: String): AiAgentEntity?

    @VisibleForTesting(otherwise = VisibleForTesting.NONE)
    @Query("SELECT * FROM ai_agents WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): AiAgentEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun upsert(entity: AiAgentEntity)

    @Query("UPDATE ai_agents SET status = :status WHERE id = :id AND ownerId = :ownerId")
    suspend fun updateStatus(id: String, ownerId: String, status: String): Int

    @Query("UPDATE ai_agents SET lastActiveAt = :timestamp WHERE id = :id AND ownerId = :ownerId")
    suspend fun updateLastActive(id: String, ownerId: String, timestamp: Long): Int

    @Query("DELETE FROM ai_agents WHERE id = :id AND ownerId = :ownerId")
    suspend fun deleteById(id: String, ownerId: String): Int
}

@Dao
interface BusinessTaskDao {
    @Query("SELECT * FROM business_tasks WHERE ownerId = :ownerId ORDER BY dueAt ASC, createdAt DESC")
    fun observeTasksForOwner(ownerId: String): Flow<List<BusinessTaskEntity>>

    @Query("SELECT COUNT(*) FROM business_tasks WHERE businessId = :businessId AND ownerId = :ownerId")
    suspend fun countForBusinessForOwner(businessId: String, ownerId: String): Int

    @Query("SELECT * FROM business_tasks WHERE id = :id AND ownerId = :ownerId LIMIT 1")
    suspend fun getByIdForOwner(id: String, ownerId: String): BusinessTaskEntity?

    @VisibleForTesting(otherwise = VisibleForTesting.NONE)
    @Query("SELECT * FROM business_tasks WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): BusinessTaskEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun upsert(entity: BusinessTaskEntity)

    @Query(
        """
        UPDATE business_tasks SET status = :status
        WHERE id = :id AND ownerId = :ownerId AND (
            (
                businessId IN (SELECT id FROM businesses WHERE ownerId = :ownerId)
                AND (
                    assignedAgentId IS NULL OR EXISTS (
                        SELECT 1 FROM ai_agents a
                        WHERE a.id = business_tasks.assignedAgentId
                          AND a.ownerId = :ownerId
                          AND (a.businessId IS NULL OR a.businessId = business_tasks.businessId)
                    )
                )
            )
            OR (
                businessId IS NULL AND (
                    assignedAgentId IS NULL OR assignedAgentId IN (
                        SELECT id FROM ai_agents WHERE ownerId = :ownerId AND businessId IS NULL
                    )
                )
            )
        )
        """
    )
    suspend fun updateStatus(id: String, status: String, ownerId: String): Int

    @Query(
        """
        DELETE FROM business_tasks
        WHERE id = :id AND ownerId = :ownerId AND (
            (
                businessId IN (SELECT id FROM businesses WHERE ownerId = :ownerId)
                AND (
                    assignedAgentId IS NULL OR EXISTS (
                        SELECT 1 FROM ai_agents a
                        WHERE a.id = business_tasks.assignedAgentId
                          AND a.ownerId = :ownerId
                          AND (a.businessId IS NULL OR a.businessId = business_tasks.businessId)
                    )
                )
            )
            OR (
                businessId IS NULL AND (
                    assignedAgentId IS NULL OR assignedAgentId IN (
                        SELECT id FROM ai_agents WHERE ownerId = :ownerId AND businessId IS NULL
                    )
                )
            )
        )
        """
    )
    suspend fun deleteById(id: String, ownerId: String): Int
}

@Dao
interface ApprovalRequestDao {
    @Query("""
        SELECT ar.* FROM approval_requests ar
        INNER JOIN ai_agents a ON a.id = ar.agentId
        WHERE a.ownerId = :ownerId
          AND (a.businessId IS NULL OR a.businessId = ar.businessId)
          AND (ar.businessId IS NULL OR EXISTS (
              SELECT 1 FROM businesses b WHERE b.id = ar.businessId AND b.ownerId = :ownerId
          ))
        ORDER BY ar.createdAt DESC
    """)
    fun observeForOwner(ownerId: String): Flow<List<ApprovalRequestEntity>>

    @Query("""
        SELECT COUNT(*) FROM approval_requests ar
        WHERE ar.businessId = :businessId
          AND EXISTS (SELECT 1 FROM businesses b WHERE b.id = :businessId AND b.ownerId = :ownerId)
    """)
    suspend fun countForBusinessForOwner(businessId: String, ownerId: String): Int

    @Query("SELECT * FROM approval_requests WHERE id = :id AND EXISTS (SELECT 1 FROM ai_agents a WHERE a.id = approval_requests.agentId AND a.ownerId = :ownerId AND (a.businessId IS NULL OR a.businessId = approval_requests.businessId)) AND (businessId IS NULL OR EXISTS (SELECT 1 FROM businesses b WHERE b.id = approval_requests.businessId AND b.ownerId = :ownerId)) LIMIT 1")
    suspend fun getByIdForOwner(id: String, ownerId: String): ApprovalRequestEntity?

    @Query("SELECT * FROM approval_requests WHERE actionId = :actionId AND EXISTS (SELECT 1 FROM ai_agents a WHERE a.id = approval_requests.agentId AND a.ownerId = :ownerId AND (a.businessId IS NULL OR a.businessId = approval_requests.businessId)) AND (businessId IS NULL OR EXISTS (SELECT 1 FROM businesses b WHERE b.id = approval_requests.businessId AND b.ownerId = :ownerId)) LIMIT 1")
    suspend fun getByActionIdForOwner(actionId: String, ownerId: String): ApprovalRequestEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM approval_requests WHERE actionId = :actionId)")
    suspend fun actionIdExists(actionId: String): Boolean

    @VisibleForTesting(otherwise = VisibleForTesting.NONE)
    @Query("SELECT * FROM approval_requests WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ApprovalRequestEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: ApprovalRequestEntity)

    /**
     * Atomic conditional transition from PENDING -> newStatus.
     * Returns 1 if and only if this caller won the transition; 0 if already resolved or missing.
     */
    @Query(
        """
        UPDATE approval_requests
        SET status = :newStatus,
            resolvedAt = :resolvedAt,
            resolvedBy = :resolvedBy,
            executionOutcome = :executionOutcome
        WHERE id = :id AND status = 'PENDING'
          AND EXISTS (
              SELECT 1 FROM ai_agents a
              WHERE a.id = approval_requests.agentId
                AND a.ownerId = :ownerId
                AND (a.businessId IS NULL OR a.businessId = approval_requests.businessId)
          )
          AND (businessId IS NULL OR EXISTS (
              SELECT 1 FROM businesses b
              WHERE b.id = approval_requests.businessId AND b.ownerId = :ownerId
          ))
        """
    )
    suspend fun resolveIfPendingForOwner(
        id: String,
        ownerId: String,
        newStatus: String,
        resolvedAt: Long,
        resolvedBy: String,
        executionOutcome: String
    ): Int
}

@Dao
interface FinancialRecordDao {
    @Query("""
        SELECT fr.* FROM financial_records fr
        INNER JOIN businesses b ON b.id = fr.businessId
        WHERE b.ownerId = :ownerId
        ORDER BY fr.recordedAt DESC
    """)
    fun observeForOwner(ownerId: String): Flow<List<FinancialRecordEntity>>

    @Query("SELECT COUNT(*) FROM financial_records WHERE businessId = :businessId AND EXISTS (SELECT 1 FROM businesses b WHERE b.id = financial_records.businessId AND b.ownerId = :ownerId)")
    suspend fun countForBusinessForOwner(businessId: String, ownerId: String): Int

    @VisibleForTesting(otherwise = VisibleForTesting.NONE)
    @Query("SELECT COUNT(*) FROM financial_records WHERE businessId = :businessId")
    suspend fun countForBusiness(businessId: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: FinancialRecordEntity)
}

@Dao
interface NotificationDao {
    @Query("SELECT * FROM notifications WHERE ownerId = :ownerId ORDER BY createdAt DESC")
    fun observeForOwner(ownerId: String): Flow<List<NotificationEntity>>

    @Query("SELECT * FROM notifications WHERE id = :id AND ownerId = :ownerId LIMIT 1")
    suspend fun getByIdForOwner(id: String, ownerId: String): NotificationEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun upsert(entity: NotificationEntity)

    @Query(
        """
        UPDATE notifications SET isRead = 1
        WHERE id = :id AND ownerId = :ownerId
        """
    )
    suspend fun markRead(id: String, ownerId: String): Int
}

@Dao
interface AuditEventDao {
    @Query("SELECT * FROM audit_events WHERE ownerId = :ownerId ORDER BY timestamp DESC LIMIT 150")
    fun observeRecentEventsForOwner(ownerId: String): Flow<List<AuditEventEntity>>

    @Query("SELECT COUNT(*) FROM audit_events WHERE businessId = :businessId AND ownerId = :ownerId")
    suspend fun countForBusinessForOwner(businessId: String, ownerId: String): Int

    @VisibleForTesting(otherwise = VisibleForTesting.NONE)
    @Query("SELECT COUNT(*) FROM audit_events WHERE businessId = :businessId")
    suspend fun countForBusiness(businessId: String): Int

    // Append-only audit table: ABORT on duplicate ID, no UPDATE or DELETE methods.
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: AuditEventEntity)
}

@Dao
interface AutomationDao {
    @Query("SELECT * FROM automation_rules WHERE ownerId = :ownerId ORDER BY createdAt DESC")
    fun observeRulesForOwner(ownerId: String): Flow<List<AutomationRuleEntity>>

    @Query("SELECT COUNT(*) FROM automation_rules WHERE businessId = :businessId AND ownerId = :ownerId")
    suspend fun countRulesForBusinessForOwner(businessId: String, ownerId: String): Int

    @Query("SELECT * FROM automation_rules WHERE id = :id AND ownerId = :ownerId LIMIT 1")
    suspend fun getRuleByIdForOwner(id: String, ownerId: String): AutomationRuleEntity?

    @Query("SELECT * FROM automation_logs WHERE ownerId = :ownerId ORDER BY timestamp DESC LIMIT 100")
    fun observeLogsForOwner(ownerId: String): Flow<List<AutomationLogEntity>>

    @Query("SELECT COUNT(*) FROM automation_logs WHERE businessId = :businessId AND ownerId = :ownerId")
    suspend fun countLogsForBusinessForOwner(businessId: String, ownerId: String): Int

    @Query("SELECT * FROM automation_logs WHERE idempotencyKey = :key AND ownerId = :ownerId LIMIT 1")
    suspend fun findLogByIdempotencyKeyForOwner(key: String, ownerId: String): AutomationLogEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun upsertRule(entity: AutomationRuleEntity)

    @Query("UPDATE automation_rules SET enabled = :enabled WHERE id = :id AND ownerId = :ownerId")
    suspend fun setEnabled(id: String, enabled: Boolean, ownerId: String): Int

    @Query("UPDATE automation_rules SET lastRunAt = :lastRunAt WHERE id = :id AND ownerId = :ownerId")
    suspend fun updateLastRun(id: String, lastRunAt: Long, ownerId: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertLog(entity: AutomationLogEntity)

    @Query("DELETE FROM automation_rules WHERE id = :id AND ownerId = :ownerId")
    suspend fun deleteRule(id: String, ownerId: String): Int

}

@Dao
interface ChannelConfigDao {
    @Query("SELECT * FROM channel_configs WHERE ownerId = :ownerId ORDER BY channelName")
    fun observeConfigsForOwner(ownerId: String): Flow<List<ChannelConfigEntity>>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: ChannelConfigEntity)

    @Query("UPDATE channel_configs SET configuredAccount = :account, connected = :connected, updatedAt = :updatedAt WHERE id = :id AND ownerId = :ownerId")
    suspend fun updateForOwner(id: String, ownerId: String, account: String, connected: Boolean, updatedAt: Long): Int
}

@Dao
interface AssistantMessageDao {
    @Query("SELECT * FROM assistant_messages WHERE conversationKey = :conversationKey AND ownerId = :ownerId ORDER BY createdAt ASC")
    fun observeConversationForOwner(conversationKey: String, ownerId: String): Flow<List<AssistantMessageEntity>>

    @Query("SELECT * FROM assistant_messages WHERE id = :id AND ownerId = :ownerId LIMIT 1")
    suspend fun getByIdForOwner(id: String, ownerId: String): AssistantMessageEntity?

    @Query("SELECT * FROM assistant_messages WHERE conversationKey = :conversationKey AND ownerId = :ownerId ORDER BY createdAt ASC")
    suspend fun getByConversationForOwner(conversationKey: String, ownerId: String): List<AssistantMessageEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: AssistantMessageEntity)

    /**
     * Atomic guard against duplicate execution/replay of prepared assistant tool actions.
     */
    @Query("UPDATE assistant_messages SET actionResolved = 1 WHERE id = :id AND ownerId = :ownerId AND actionResolved = 0")
    suspend fun markActionResolvedIfUnresolved(id: String, ownerId: String): Int

    @Query("DELETE FROM assistant_messages WHERE conversationKey = :conversationKey AND ownerId = :ownerId")
    suspend fun clearConversationForOwner(conversationKey: String, ownerId: String)

    @Query("SELECT EXISTS(SELECT 1 FROM assistant_messages WHERE conversationKey = :conversationKey AND (ownerId IS NULL OR ownerId != :ownerId))")
    suspend fun hasConversationOutsideOwner(conversationKey: String, ownerId: String): Boolean
}

@Dao
interface LegacyQuarantineDao {
    @Query("SELECT * FROM legacy_quarantine WHERE ownerId = :ownerId ORDER BY quarantinedAt DESC, sourceTable ASC")
    fun observeForOwner(ownerId: String): Flow<List<LegacyQuarantineEntity>>

    @Query("SELECT * FROM legacy_quarantine WHERE sourceTable = :table ORDER BY quarantinedAt DESC")
    suspend fun getForTable(table: String): List<LegacyQuarantineEntity>

    @Query("SELECT COUNT(*) FROM legacy_quarantine WHERE sourceTable = :table AND resolution = 'QUARANTINED'")
    suspend fun countQuarantinedForTable(table: String): Int

    @Query("SELECT COUNT(*) FROM legacy_quarantine")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: LegacyQuarantineEntity)
}
