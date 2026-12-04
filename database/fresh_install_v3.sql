-- BizChefs One Room v3 fresh-install schema
-- Generated from app/schemas/com.example.data.local.BizChefsDatabase/3.json
-- Runtime integrity triggers copied from BizChefsDatabase.INTEGRITY_CALLBACK.
-- Room version: 3
-- Room identity hash: 9b128c0e5c309045fd60322bf6fff012
-- This script is for a NEW/EMPTY database only. Do not run against an existing vault.
-- Existing databases must use the app's non-destructive Room migrations.
-- Requires SQLite with foreign key support.

PRAGMA foreign_keys = ON;

BEGIN IMMEDIATE;

CREATE TABLE IF NOT EXISTS `owner_workspaces` (`ownerId` TEXT NOT NULL, `ownerName` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`ownerId`));

CREATE TABLE IF NOT EXISTS `businesses` (`id` TEXT NOT NULL, `ownerId` TEXT NOT NULL, `name` TEXT NOT NULL, `industry` TEXT NOT NULL, `currency` TEXT NOT NULL, `description` TEXT NOT NULL, `active` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`ownerId`) REFERENCES `owner_workspaces`(`ownerId`) ON UPDATE CASCADE ON DELETE RESTRICT );

CREATE TABLE IF NOT EXISTS `business_members` (`id` TEXT NOT NULL, `businessId` TEXT NOT NULL, `fullName` TEXT NOT NULL, `email` TEXT NOT NULL, `role` TEXT NOT NULL, `canApproveAgentActions` INTEGER NOT NULL, `addedAt` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`businessId`) REFERENCES `businesses`(`id`) ON UPDATE CASCADE ON DELETE RESTRICT );

CREATE TABLE IF NOT EXISTS `ai_agents` (`id` TEXT NOT NULL, `ownerId` TEXT NOT NULL, `businessId` TEXT, `name` TEXT NOT NULL, `role` TEXT NOT NULL, `responsibilities` TEXT NOT NULL, `permissionsCsv` TEXT NOT NULL, `requireOwnerApproval` INTEGER NOT NULL, `status` TEXT NOT NULL, `lastActiveAt` INTEGER, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`ownerId`) REFERENCES `owner_workspaces`(`ownerId`) ON UPDATE CASCADE ON DELETE RESTRICT , FOREIGN KEY(`businessId`) REFERENCES `businesses`(`id`) ON UPDATE CASCADE ON DELETE RESTRICT );

CREATE TABLE IF NOT EXISTS `business_tasks` (`id` TEXT NOT NULL, `businessId` TEXT, `assignedAgentId` TEXT, `title` TEXT NOT NULL, `notes` TEXT NOT NULL, `status` TEXT NOT NULL, `priority` TEXT NOT NULL, `dueAt` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`businessId`) REFERENCES `businesses`(`id`) ON UPDATE CASCADE ON DELETE RESTRICT , FOREIGN KEY(`assignedAgentId`) REFERENCES `ai_agents`(`id`) ON UPDATE CASCADE ON DELETE SET NULL );

CREATE TABLE IF NOT EXISTS `approval_requests` (`id` TEXT NOT NULL, `businessId` TEXT, `agentId` TEXT NOT NULL, `agentName` TEXT NOT NULL, `actionId` TEXT NOT NULL, `actionType` TEXT NOT NULL, `summary` TEXT NOT NULL, `payloadJson` TEXT NOT NULL, `payloadHash` TEXT NOT NULL, `status` TEXT NOT NULL, `expiresAt` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `resolvedAt` INTEGER, `resolvedBy` TEXT, `executionOutcome` TEXT, PRIMARY KEY(`id`), FOREIGN KEY(`businessId`) REFERENCES `businesses`(`id`) ON UPDATE CASCADE ON DELETE RESTRICT , FOREIGN KEY(`agentId`) REFERENCES `ai_agents`(`id`) ON UPDATE CASCADE ON DELETE RESTRICT );

CREATE TABLE IF NOT EXISTS `financial_records` (`id` TEXT NOT NULL, `businessId` TEXT NOT NULL, `entryType` TEXT NOT NULL, `title` TEXT NOT NULL, `amountCents` INTEGER NOT NULL, `currency` TEXT NOT NULL, `verifiedSource` TEXT NOT NULL, `recordedAt` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`businessId`) REFERENCES `businesses`(`id`) ON UPDATE CASCADE ON DELETE RESTRICT );

CREATE TABLE IF NOT EXISTS `notifications` (`id` TEXT NOT NULL, `businessId` TEXT, `title` TEXT NOT NULL, `body` TEXT NOT NULL, `severity` TEXT NOT NULL, `isRead` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`businessId`) REFERENCES `businesses`(`id`) ON UPDATE CASCADE ON DELETE SET NULL );

CREATE TABLE IF NOT EXISTS `audit_events` (`id` TEXT NOT NULL, `actorId` TEXT NOT NULL, `actorRole` TEXT NOT NULL, `businessId` TEXT, `action` TEXT NOT NULL, `outcome` TEXT NOT NULL, `details` TEXT NOT NULL, `timestamp` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`businessId`) REFERENCES `businesses`(`id`) ON UPDATE CASCADE ON DELETE RESTRICT );

CREATE TABLE IF NOT EXISTS `automation_rules` (`id` TEXT NOT NULL, `businessId` TEXT, `name` TEXT NOT NULL, `trigger` TEXT NOT NULL, `conditionText` TEXT NOT NULL, `action` TEXT NOT NULL, `requireApproval` INTEGER NOT NULL, `enabled` INTEGER NOT NULL, `maxRetries` INTEGER NOT NULL, `lastRunAt` INTEGER, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`businessId`) REFERENCES `businesses`(`id`) ON UPDATE CASCADE ON DELETE RESTRICT );

CREATE TABLE IF NOT EXISTS `automation_logs` (`id` TEXT NOT NULL, `ruleId` TEXT NOT NULL, `ruleName` TEXT NOT NULL, `businessId` TEXT, `idempotencyKey` TEXT NOT NULL, `outcome` TEXT NOT NULL, `attemptCount` INTEGER NOT NULL, `succeeded` INTEGER NOT NULL, `message` TEXT NOT NULL, `timestamp` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`ruleId`) REFERENCES `automation_rules`(`id`) ON UPDATE CASCADE ON DELETE CASCADE , FOREIGN KEY(`businessId`) REFERENCES `businesses`(`id`) ON UPDATE CASCADE ON DELETE RESTRICT );

CREATE TABLE IF NOT EXISTS `channel_configs` (`channelName` TEXT NOT NULL, `configuredAccount` TEXT NOT NULL, `connected` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`channelName`));

CREATE TABLE IF NOT EXISTS `assistant_messages` (`id` TEXT NOT NULL, `conversationKey` TEXT NOT NULL, `sender` TEXT NOT NULL, `agentId` TEXT, `agentName` TEXT NOT NULL, `businessId` TEXT, `text` TEXT NOT NULL, `kind` TEXT NOT NULL, `actionId` TEXT, `proposedToolName` TEXT, `proposedToolPayload` TEXT, `payloadHash` TEXT, `approvalId` TEXT, `actionResolved` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`agentId`) REFERENCES `ai_agents`(`id`) ON UPDATE CASCADE ON DELETE SET NULL , FOREIGN KEY(`businessId`) REFERENCES `businesses`(`id`) ON UPDATE CASCADE ON DELETE SET NULL );

CREATE TABLE IF NOT EXISTS `legacy_quarantine` (`id` TEXT NOT NULL, `sourceTable` TEXT NOT NULL, `sourceRowId` TEXT NOT NULL, `missingParentTable` TEXT NOT NULL, `missingParentId` TEXT, `resolution` TEXT NOT NULL, `reason` TEXT NOT NULL, `rawRowPayload` TEXT NOT NULL, `quarantinedAt` INTEGER NOT NULL, PRIMARY KEY(`id`));

-- Room-generated indexes
CREATE INDEX IF NOT EXISTS `index_businesses_ownerId` ON `businesses` (`ownerId`);
CREATE INDEX IF NOT EXISTS `index_businesses_ownerId_name` ON `businesses` (`ownerId`, `name`);
CREATE INDEX IF NOT EXISTS `index_business_members_businessId` ON `business_members` (`businessId`);
CREATE INDEX IF NOT EXISTS `index_ai_agents_ownerId` ON `ai_agents` (`ownerId`);
CREATE INDEX IF NOT EXISTS `index_ai_agents_businessId` ON `ai_agents` (`businessId`);
CREATE INDEX IF NOT EXISTS `index_business_tasks_businessId_status` ON `business_tasks` (`businessId`, `status`);
CREATE INDEX IF NOT EXISTS `index_business_tasks_assignedAgentId` ON `business_tasks` (`assignedAgentId`);
CREATE INDEX IF NOT EXISTS `index_approval_requests_businessId_status` ON `approval_requests` (`businessId`, `status`);
CREATE INDEX IF NOT EXISTS `index_approval_requests_agentId` ON `approval_requests` (`agentId`);
CREATE UNIQUE INDEX IF NOT EXISTS `index_approval_requests_actionId` ON `approval_requests` (`actionId`);
CREATE INDEX IF NOT EXISTS `index_financial_records_businessId_recordedAt` ON `financial_records` (`businessId`, `recordedAt`);
CREATE INDEX IF NOT EXISTS `index_financial_records_businessId_currency` ON `financial_records` (`businessId`, `currency`);
CREATE INDEX IF NOT EXISTS `index_notifications_businessId_isRead_createdAt` ON `notifications` (`businessId`, `isRead`, `createdAt`);
CREATE INDEX IF NOT EXISTS `index_audit_events_businessId_timestamp` ON `audit_events` (`businessId`, `timestamp`);
CREATE INDEX IF NOT EXISTS `index_audit_events_actorId_timestamp` ON `audit_events` (`actorId`, `timestamp`);
CREATE INDEX IF NOT EXISTS `index_automation_rules_businessId_enabled` ON `automation_rules` (`businessId`, `enabled`);
CREATE INDEX IF NOT EXISTS `index_automation_logs_ruleId_timestamp` ON `automation_logs` (`ruleId`, `timestamp`);
CREATE INDEX IF NOT EXISTS `index_automation_logs_businessId` ON `automation_logs` (`businessId`);
CREATE INDEX IF NOT EXISTS `index_automation_logs_idempotencyKey` ON `automation_logs` (`idempotencyKey`);
CREATE INDEX IF NOT EXISTS `index_assistant_messages_conversationKey_createdAt` ON `assistant_messages` (`conversationKey`, `createdAt`);
CREATE INDEX IF NOT EXISTS `index_assistant_messages_agentId` ON `assistant_messages` (`agentId`);
CREATE INDEX IF NOT EXISTS `index_assistant_messages_businessId` ON `assistant_messages` (`businessId`);
CREATE INDEX IF NOT EXISTS `index_legacy_quarantine_sourceTable_sourceRowId` ON `legacy_quarantine` (`sourceTable`, `sourceRowId`);
CREATE INDEX IF NOT EXISTS `index_legacy_quarantine_resolution` ON `legacy_quarantine` (`resolution`);

-- Room metadata: allows Room to validate this pre-created database.
CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT);
INSERT OR REPLACE INTO room_master_table (id, identity_hash)
VALUES (42, '9b128c0e5c309045fd60322bf6fff012');
PRAGMA user_version = 3;

-- Application runtime integrity guards (installed by Room onCreate/onOpen).
CREATE TRIGGER IF NOT EXISTS trg_ai_agents_owner_business_insert
BEFORE INSERT ON ai_agents
FOR EACH ROW
WHEN NEW.businessId IS NOT NULL
AND NOT EXISTS (
SELECT 1 FROM businesses
WHERE id = NEW.businessId AND ownerId = NEW.ownerId
)
BEGIN
SELECT RAISE(ABORT, 'AI agent business must belong to its owner');
END;

CREATE TRIGGER IF NOT EXISTS trg_ai_agents_owner_business_update
BEFORE UPDATE OF ownerId, businessId ON ai_agents
FOR EACH ROW
WHEN NEW.businessId IS NOT NULL
AND NOT EXISTS (
SELECT 1 FROM businesses
WHERE id = NEW.businessId AND ownerId = NEW.ownerId
)
BEGIN
SELECT RAISE(ABORT, 'AI agent business must belong to its owner');
END;

CREATE TRIGGER IF NOT EXISTS trg_businesses_owner_immutable
BEFORE UPDATE OF ownerId ON businesses
FOR EACH ROW
WHEN NEW.ownerId IS NOT OLD.ownerId
BEGIN
SELECT RAISE(ABORT, 'Business ownership is immutable');
END;

CREATE TRIGGER IF NOT EXISTS trg_business_tasks_agent_scope_insert
BEFORE INSERT ON business_tasks
FOR EACH ROW
WHEN NEW.assignedAgentId IS NOT NULL
AND EXISTS (
SELECT 1 FROM ai_agents a
WHERE a.id = NEW.assignedAgentId
AND (
(a.businessId IS NOT NULL AND a.businessId IS NOT NEW.businessId)
OR (
a.businessId IS NULL
AND NEW.businessId IS NOT NULL
AND NOT EXISTS (
SELECT 1 FROM businesses b
WHERE b.id = NEW.businessId AND b.ownerId = a.ownerId
)
)
)
)
BEGIN
SELECT RAISE(ABORT, 'Task and assigned agent business scopes do not match');
END;

CREATE TRIGGER IF NOT EXISTS trg_business_tasks_agent_scope_update
BEFORE UPDATE OF businessId, assignedAgentId ON business_tasks
FOR EACH ROW
WHEN NEW.assignedAgentId IS NOT NULL
AND EXISTS (
SELECT 1 FROM ai_agents a
WHERE a.id = NEW.assignedAgentId
AND (
(a.businessId IS NOT NULL AND a.businessId IS NOT NEW.businessId)
OR (
a.businessId IS NULL
AND NEW.businessId IS NOT NULL
AND NOT EXISTS (
SELECT 1 FROM businesses b
WHERE b.id = NEW.businessId AND b.ownerId = a.ownerId
)
)
)
)
BEGIN
SELECT RAISE(ABORT, 'Task and assigned agent business scopes do not match');
END;

CREATE TRIGGER IF NOT EXISTS trg_approval_requests_agent_scope_insert
BEFORE INSERT ON approval_requests
FOR EACH ROW
WHEN EXISTS (
SELECT 1 FROM ai_agents a
WHERE a.id = NEW.agentId
AND (
(a.businessId IS NOT NULL AND a.businessId IS NOT NEW.businessId)
OR (
a.businessId IS NULL
AND NEW.businessId IS NOT NULL
AND NOT EXISTS (
SELECT 1 FROM businesses b
WHERE b.id = NEW.businessId AND b.ownerId = a.ownerId
)
)
)
)
BEGIN
SELECT RAISE(ABORT, 'Approval and agent business scopes do not match');
END;

CREATE TRIGGER IF NOT EXISTS trg_approval_requests_agent_scope_update
BEFORE UPDATE OF businessId, agentId ON approval_requests
FOR EACH ROW
WHEN EXISTS (
SELECT 1 FROM ai_agents a
WHERE a.id = NEW.agentId
AND (
(a.businessId IS NOT NULL AND a.businessId IS NOT NEW.businessId)
OR (
a.businessId IS NULL
AND NEW.businessId IS NOT NULL
AND NOT EXISTS (
SELECT 1 FROM businesses b
WHERE b.id = NEW.businessId AND b.ownerId = a.ownerId
)
)
)
)
BEGIN
SELECT RAISE(ABORT, 'Approval and agent business scopes do not match');
END;

CREATE TRIGGER IF NOT EXISTS trg_assistant_messages_agent_scope_insert
BEFORE INSERT ON assistant_messages
FOR EACH ROW
WHEN NEW.agentId IS NOT NULL
AND EXISTS (
SELECT 1 FROM ai_agents a
WHERE a.id = NEW.agentId
AND (
(a.businessId IS NOT NULL AND a.businessId IS NOT NEW.businessId)
OR (
a.businessId IS NULL
AND NEW.businessId IS NOT NULL
AND NOT EXISTS (
SELECT 1 FROM businesses b
WHERE b.id = NEW.businessId AND b.ownerId = a.ownerId
)
)
)
)
BEGIN
SELECT RAISE(ABORT, 'Assistant message and agent business scopes do not match');
END;

CREATE TRIGGER IF NOT EXISTS trg_assistant_messages_agent_scope_update
BEFORE UPDATE OF businessId, agentId ON assistant_messages
FOR EACH ROW
WHEN NEW.agentId IS NOT NULL
AND EXISTS (
SELECT 1 FROM ai_agents a
WHERE a.id = NEW.agentId
AND (
(a.businessId IS NOT NULL AND a.businessId IS NOT NEW.businessId)
OR (
a.businessId IS NULL
AND NEW.businessId IS NOT NULL
AND NOT EXISTS (
SELECT 1 FROM businesses b
WHERE b.id = NEW.businessId AND b.ownerId = a.ownerId
)
)
)
)
BEGIN
SELECT RAISE(ABORT, 'Assistant message and agent business scopes do not match');
END;

CREATE TRIGGER IF NOT EXISTS trg_businesses_supported_currency_insert
BEFORE INSERT ON businesses
FOR EACH ROW
WHEN NEW.currency NOT IN ('USD', 'EGP', 'AED', 'SAR', 'EUR', 'GBP', 'KWD', 'JPY')
BEGIN
SELECT RAISE(ABORT, 'Business currency must have an explicitly supported minor-unit definition');
END;

CREATE TRIGGER IF NOT EXISTS trg_businesses_supported_currency_update
BEFORE UPDATE OF currency ON businesses
FOR EACH ROW
WHEN NEW.currency IS NOT OLD.currency
AND NEW.currency NOT IN ('USD', 'EGP', 'AED', 'SAR', 'EUR', 'GBP', 'KWD', 'JPY')
BEGIN
SELECT RAISE(ABORT, 'Business currency must have an explicitly supported minor-unit definition');
END;

CREATE TRIGGER IF NOT EXISTS trg_financial_records_value_insert
BEFORE INSERT ON financial_records
FOR EACH ROW
WHEN NEW.amountCents <= 0
OR NEW.amountCents > 9999999999999
OR NEW.entryType NOT IN ('REVENUE', 'EXPENSE', 'INVOICE')
OR NEW.currency NOT IN ('USD', 'EGP', 'AED', 'SAR', 'EUR', 'GBP', 'KWD', 'JPY')
BEGIN
SELECT RAISE(ABORT, 'Financial record amount or entry type is invalid');
END;

CREATE TRIGGER IF NOT EXISTS trg_businesses_currency_update
BEFORE UPDATE OF currency ON businesses
FOR EACH ROW
WHEN EXISTS (
SELECT 1 FROM financial_records f
WHERE f.businessId = OLD.id AND f.currency IS NOT NEW.currency
)
BEGIN
SELECT RAISE(ABORT, 'Business currency cannot change while ledger rows use another currency');
END;

CREATE TRIGGER IF NOT EXISTS trg_financial_records_append_only_update
BEFORE UPDATE ON financial_records
FOR EACH ROW
BEGIN
SELECT RAISE(ABORT, 'Financial records are append-only');
END;

CREATE TRIGGER IF NOT EXISTS trg_financial_records_append_only_delete
BEFORE DELETE ON financial_records
FOR EACH ROW
BEGIN
SELECT RAISE(ABORT, 'Financial records are append-only');
END;

CREATE TRIGGER IF NOT EXISTS trg_audit_events_append_only_update
BEFORE UPDATE ON audit_events
FOR EACH ROW
BEGIN
SELECT RAISE(ABORT, 'Audit events are append-only');
END;

CREATE TRIGGER IF NOT EXISTS trg_audit_events_append_only_delete
BEFORE DELETE ON audit_events
FOR EACH ROW
BEGIN
SELECT RAISE(ABORT, 'Audit events are append-only');
END;

CREATE TRIGGER IF NOT EXISTS trg_financial_records_currency_insert
BEFORE INSERT ON financial_records
FOR EACH ROW
WHEN NOT EXISTS (
SELECT 1 FROM businesses b
WHERE b.id = NEW.businessId AND b.currency = NEW.currency
)
BEGIN
SELECT RAISE(ABORT, 'Financial record currency must match its business');
END;

CREATE TRIGGER IF NOT EXISTS trg_financial_records_currency_update
BEFORE UPDATE OF businessId, currency ON financial_records
FOR EACH ROW
WHEN NOT EXISTS (
SELECT 1 FROM businesses b
WHERE b.id = NEW.businessId AND b.currency = NEW.currency
)
BEGIN
SELECT RAISE(ABORT, 'Financial record currency must match its business');
END;

CREATE TRIGGER IF NOT EXISTS trg_automation_logs_rule_scope_insert
BEFORE INSERT ON automation_logs
FOR EACH ROW
WHEN EXISTS (
SELECT 1 FROM automation_rules r
WHERE r.id = NEW.ruleId
AND r.businessId IS NOT NEW.businessId
)
BEGIN
SELECT RAISE(ABORT, 'Automation log business must match its rule');
END;

CREATE TRIGGER IF NOT EXISTS trg_automation_logs_rule_scope_update
BEFORE UPDATE OF businessId, ruleId ON automation_logs
FOR EACH ROW
WHEN EXISTS (
SELECT 1 FROM automation_rules r
WHERE r.id = NEW.ruleId
AND r.businessId IS NOT NEW.businessId
)
BEGIN
SELECT RAISE(ABORT, 'Automation log business must match its rule');
END;

CREATE TRIGGER IF NOT EXISTS trg_automation_rules_preserve_logs_delete
BEFORE DELETE ON automation_rules
FOR EACH ROW
WHEN EXISTS (
SELECT 1 FROM automation_logs WHERE ruleId = OLD.id
)
BEGIN
SELECT RAISE(ABORT, 'Automation rules with execution history cannot be deleted');
END;

CREATE TRIGGER IF NOT EXISTS trg_automation_logs_append_only_update
BEFORE UPDATE ON automation_logs
FOR EACH ROW
BEGIN
SELECT RAISE(ABORT, 'Automation logs are append-only');
END;

CREATE TRIGGER IF NOT EXISTS trg_automation_logs_append_only_delete
BEFORE DELETE ON automation_logs
FOR EACH ROW
BEGIN
SELECT RAISE(ABORT, 'Automation logs are append-only');
END;

CREATE TRIGGER IF NOT EXISTS trg_automation_logs_idempotency_insert
BEFORE INSERT ON automation_logs
FOR EACH ROW
WHEN TRIM(NEW.idempotencyKey) = ''
OR EXISTS (
SELECT 1 FROM automation_logs
WHERE idempotencyKey = NEW.idempotencyKey
)
BEGIN
SELECT RAISE(ABORT, 'Automation idempotency key must be nonblank and unique');
END;

CREATE TRIGGER IF NOT EXISTS trg_automation_logs_idempotency_update
BEFORE UPDATE OF idempotencyKey ON automation_logs
FOR EACH ROW
WHEN TRIM(NEW.idempotencyKey) = ''
OR EXISTS (
SELECT 1 FROM automation_logs
WHERE idempotencyKey = NEW.idempotencyKey AND id != OLD.id
)
BEGIN
SELECT RAISE(ABORT, 'Automation idempotency key must be nonblank and unique');
END;

COMMIT;

-- Run these checks after installation. Both must pass.
PRAGMA foreign_key_check;
PRAGMA integrity_check;
