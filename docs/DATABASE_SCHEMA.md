# BizChefs One — Fresh-Installation Database Schema (Room v2)

- **Database Name:** `bizchefs_one_vault.db`
- **Room Version:** `2`
- **Identity Hash (`2.json`):** `2c8b0e3f2ba57bc3a879eb87aee184d8`
- **Schema Export Path:** `app/schemas/com.example.data.local.BizChefsDatabase/2.json`
- **Foreign Key Enforcement:** `PRAGMA foreign_keys = ON` enforced on `RoomDatabase.Callback.onOpen`
- **Destructive Migrations:** Forbidden (`fallbackToDestructiveMigration` is NOT used). Upgrade path `1 -> 2` is implemented non-destructively in `BizChefsDatabase.MIGRATION_1_2`.

---

## 1. Entity & Relationship Summary

| Table | Primary Key | Foreign Keys & Delete Policy | Indexes |
|---|---|---|---|
| `owner_workspaces` | `ownerId` | Root owner workspace anchor | PK on `ownerId` |
| `businesses` | `id` | `ownerId` -> `owner_workspaces(ownerId)` (`ON DELETE RESTRICT`, `ON UPDATE CASCADE`) | `(ownerId)`, `(ownerId, name)` |
| `business_members` | `id` | `businessId` -> `businesses(id)` (`ON DELETE RESTRICT`, `ON UPDATE CASCADE`) | `(businessId)` |
| `ai_agents` | `id` | `ownerId` -> `owner_workspaces(ownerId)` (`RESTRICT`), `businessId` -> `businesses(id)` (`RESTRICT`) | `(ownerId)`, `(businessId)` |
| `business_tasks` | `id` | `businessId` -> `businesses(id)` (`RESTRICT`), `assignedAgentId` -> `ai_agents(id)` (`SET NULL`) | `(businessId, status)`, `(assignedAgentId)` |
| `approval_requests` | `id` | `businessId` -> `businesses(id)` (`RESTRICT`), `agentId` -> `ai_agents(id)` (`RESTRICT`) | `(businessId, status)`, `(agentId)`, `UNIQUE(actionId)` |
| `financial_records` | `id` | `businessId` -> `businesses(id)` (`RESTRICT`) | `(businessId, recordedAt)`, `(businessId, currency)` |
| `notifications` | `id` | `businessId` -> `businesses(id)` (`SET NULL`) | `(businessId, isRead, createdAt)` |
| `audit_events` | `id` | `businessId` -> `businesses(id)` (`RESTRICT`) | `(businessId, timestamp)`, `(actorId, timestamp)` |
| `automation_rules` | `id` | `businessId` -> `businesses(id)` (`RESTRICT`) | `(businessId, enabled)` |
| `automation_logs` | `id` | `ruleId` -> `automation_rules(id)` (`CASCADE`), `businessId` -> `businesses(id)` (`RESTRICT`) | `(ruleId, timestamp)`, `(businessId)`, `(idempotencyKey)` |
| `channel_configs` | `channelName` | None (provider handoff configuration) | PK on `channelName` |
| `assistant_messages` | `id` | `agentId` -> `ai_agents(id)` (`SET NULL`), `businessId` -> `businesses(id)` (`SET NULL`) | `(conversationKey, createdAt)`, `(agentId)`, `(businessId)` |

---

## 2. Exact SQLite DDL (1:1 Match with `2.json`)

```sql
CREATE TABLE IF NOT EXISTS `owner_workspaces` (
    `ownerId` TEXT NOT NULL,
    `ownerName` TEXT NOT NULL,
    `createdAt` INTEGER NOT NULL,
    `updatedAt` INTEGER NOT NULL,
    PRIMARY KEY(`ownerId`)
);

CREATE TABLE IF NOT EXISTS `businesses` (
    `id` TEXT NOT NULL,
    `ownerId` TEXT NOT NULL,
    `name` TEXT NOT NULL,
    `industry` TEXT NOT NULL,
    `currency` TEXT NOT NULL,
    `description` TEXT NOT NULL,
    `active` INTEGER NOT NULL,
    `createdAt` INTEGER NOT NULL,
    PRIMARY KEY(`id`),
    FOREIGN KEY(`ownerId`) REFERENCES `owner_workspaces`(`ownerId`) ON UPDATE CASCADE ON DELETE RESTRICT
);
CREATE INDEX IF NOT EXISTS `index_businesses_ownerId` ON `businesses` (`ownerId`);
CREATE INDEX IF NOT EXISTS `index_businesses_ownerId_name` ON `businesses` (`ownerId`, `name`);

CREATE TABLE IF NOT EXISTS `business_members` (
    `id` TEXT NOT NULL,
    `businessId` TEXT NOT NULL,
    `fullName` TEXT NOT NULL,
    `email` TEXT NOT NULL,
    `role` TEXT NOT NULL,
    `canApproveAgentActions` INTEGER NOT NULL,
    `addedAt` INTEGER NOT NULL,
    PRIMARY KEY(`id`),
    FOREIGN KEY(`businessId`) REFERENCES `businesses`(`id`) ON UPDATE CASCADE ON DELETE RESTRICT
);
CREATE INDEX IF NOT EXISTS `index_business_members_businessId` ON `business_members` (`businessId`);

CREATE TABLE IF NOT EXISTS `ai_agents` (
    `id` TEXT NOT NULL,
    `ownerId` TEXT NOT NULL,
    `businessId` TEXT,
    `name` TEXT NOT NULL,
    `role` TEXT NOT NULL,
    `responsibilities` TEXT NOT NULL,
    `permissionsCsv` TEXT NOT NULL,
    `requireOwnerApproval` INTEGER NOT NULL,
    `status` TEXT NOT NULL,
    `lastActiveAt` INTEGER,
    `createdAt` INTEGER NOT NULL,
    PRIMARY KEY(`id`),
    FOREIGN KEY(`ownerId`) REFERENCES `owner_workspaces`(`ownerId`) ON UPDATE CASCADE ON DELETE RESTRICT,
    FOREIGN KEY(`businessId`) REFERENCES `businesses`(`id`) ON UPDATE CASCADE ON DELETE RESTRICT
);
CREATE INDEX IF NOT EXISTS `index_ai_agents_ownerId` ON `ai_agents` (`ownerId`);
CREATE INDEX IF NOT EXISTS `index_ai_agents_businessId` ON `ai_agents` (`businessId`);

CREATE TABLE IF NOT EXISTS `business_tasks` (
    `id` TEXT NOT NULL,
    `businessId` TEXT,
    `assignedAgentId` TEXT,
    `title` TEXT NOT NULL,
    `notes` TEXT NOT NULL,
    `status` TEXT NOT NULL,
    `priority` TEXT NOT NULL,
    `dueAt` INTEGER NOT NULL,
    `createdAt` INTEGER NOT NULL,
    PRIMARY KEY(`id`),
    FOREIGN KEY(`businessId`) REFERENCES `businesses`(`id`) ON UPDATE CASCADE ON DELETE RESTRICT,
    FOREIGN KEY(`assignedAgentId`) REFERENCES `ai_agents`(`id`) ON UPDATE CASCADE ON DELETE SET NULL
);
CREATE INDEX IF NOT EXISTS `index_business_tasks_businessId_status` ON `business_tasks` (`businessId`, `status`);
CREATE INDEX IF NOT EXISTS `index_business_tasks_assignedAgentId` ON `business_tasks` (`assignedAgentId`);

CREATE TABLE IF NOT EXISTS `approval_requests` (
    `id` TEXT NOT NULL,
    `businessId` TEXT,
    `agentId` TEXT NOT NULL,
    `agentName` TEXT NOT NULL,
    `actionId` TEXT NOT NULL,
    `actionType` TEXT NOT NULL,
    `summary` TEXT NOT NULL,
    `payloadJson` TEXT NOT NULL,
    `payloadHash` TEXT NOT NULL,
    `status` TEXT NOT NULL,
    `expiresAt` INTEGER NOT NULL,
    `createdAt` INTEGER NOT NULL,
    `resolvedAt` INTEGER,
    `resolvedBy` TEXT,
    `executionOutcome` TEXT,
    PRIMARY KEY(`id`),
    FOREIGN KEY(`businessId`) REFERENCES `businesses`(`id`) ON UPDATE CASCADE ON DELETE RESTRICT,
    FOREIGN KEY(`agentId`) REFERENCES `ai_agents`(`id`) ON UPDATE CASCADE ON DELETE RESTRICT
);
CREATE INDEX IF NOT EXISTS `index_approval_requests_businessId_status` ON `approval_requests` (`businessId`, `status`);
CREATE INDEX IF NOT EXISTS `index_approval_requests_agentId` ON `approval_requests` (`agentId`);
CREATE UNIQUE INDEX IF NOT EXISTS `index_approval_requests_actionId` ON `approval_requests` (`actionId`);

CREATE TABLE IF NOT EXISTS `financial_records` (
    `id` TEXT NOT NULL,
    `businessId` TEXT NOT NULL,
    `entryType` TEXT NOT NULL,
    `title` TEXT NOT NULL,
    `amountCents` INTEGER NOT NULL,
    `currency` TEXT NOT NULL,
    `verifiedSource` TEXT NOT NULL,
    `recordedAt` INTEGER NOT NULL,
    PRIMARY KEY(`id`),
    FOREIGN KEY(`businessId`) REFERENCES `businesses`(`id`) ON UPDATE CASCADE ON DELETE RESTRICT
);
CREATE INDEX IF NOT EXISTS `index_financial_records_businessId_recordedAt` ON `financial_records` (`businessId`, `recordedAt`);
CREATE INDEX IF NOT EXISTS `index_financial_records_businessId_currency` ON `financial_records` (`businessId`, `currency`);

CREATE TABLE IF NOT EXISTS `notifications` (
    `id` TEXT NOT NULL,
    `businessId` TEXT,
    `title` TEXT NOT NULL,
    `body` TEXT NOT NULL,
    `severity` TEXT NOT NULL,
    `isRead` INTEGER NOT NULL,
    `createdAt` INTEGER NOT NULL,
    PRIMARY KEY(`id`),
    FOREIGN KEY(`businessId`) REFERENCES `businesses`(`id`) ON UPDATE CASCADE ON DELETE SET NULL
);
CREATE INDEX IF NOT EXISTS `index_notifications_businessId_isRead_createdAt` ON `notifications` (`businessId`, `isRead`, `createdAt`);

CREATE TABLE IF NOT EXISTS `audit_events` (
    `id` TEXT NOT NULL,
    `actorId` TEXT NOT NULL,
    `actorRole` TEXT NOT NULL,
    `businessId` TEXT,
    `action` TEXT NOT NULL,
    `outcome` TEXT NOT NULL,
    `details` TEXT NOT NULL,
    `timestamp` INTEGER NOT NULL,
    PRIMARY KEY(`id`),
    FOREIGN KEY(`businessId`) REFERENCES `businesses`(`id`) ON UPDATE CASCADE ON DELETE RESTRICT
);
CREATE INDEX IF NOT EXISTS `index_audit_events_businessId_timestamp` ON `audit_events` (`businessId`, `timestamp`);
CREATE INDEX IF NOT EXISTS `index_audit_events_actorId_timestamp` ON `audit_events` (`actorId`, `timestamp`);

CREATE TABLE IF NOT EXISTS `automation_rules` (
    `id` TEXT NOT NULL,
    `businessId` TEXT,
    `name` TEXT NOT NULL,
    `trigger` TEXT NOT NULL,
    `conditionText` TEXT NOT NULL,
    `action` TEXT NOT NULL,
    `requireApproval` INTEGER NOT NULL,
    `enabled` INTEGER NOT NULL,
    `maxRetries` INTEGER NOT NULL,
    `lastRunAt` INTEGER,
    `createdAt` INTEGER NOT NULL,
    PRIMARY KEY(`id`),
    FOREIGN KEY(`businessId`) REFERENCES `businesses`(`id`) ON UPDATE CASCADE ON DELETE RESTRICT
);
CREATE INDEX IF NOT EXISTS `index_automation_rules_businessId_enabled` ON `automation_rules` (`businessId`, `enabled`);

CREATE TABLE IF NOT EXISTS `automation_logs` (
    `id` TEXT NOT NULL,
    `ruleId` TEXT NOT NULL,
    `ruleName` TEXT NOT NULL,
    `businessId` TEXT,
    `idempotencyKey` TEXT NOT NULL,
    `outcome` TEXT NOT NULL,
    `attemptCount` INTEGER NOT NULL,
    `succeeded` INTEGER NOT NULL,
    `message` TEXT NOT NULL,
    `timestamp` INTEGER NOT NULL,
    PRIMARY KEY(`id`),
    FOREIGN KEY(`ruleId`) REFERENCES `automation_rules`(`id`) ON UPDATE CASCADE ON DELETE CASCADE,
    FOREIGN KEY(`businessId`) REFERENCES `businesses`(`id`) ON UPDATE CASCADE ON DELETE RESTRICT
);
CREATE INDEX IF NOT EXISTS `index_automation_logs_ruleId_timestamp` ON `automation_logs` (`ruleId`, `timestamp`);
CREATE INDEX IF NOT EXISTS `index_automation_logs_businessId` ON `automation_logs` (`businessId`);
CREATE INDEX IF NOT EXISTS `index_automation_logs_idempotencyKey` ON `automation_logs` (`idempotencyKey`);

CREATE TABLE IF NOT EXISTS `channel_configs` (
    `channelName` TEXT NOT NULL,
    `configuredAccount` TEXT NOT NULL,
    `connected` INTEGER NOT NULL,
    `updatedAt` INTEGER NOT NULL,
    PRIMARY KEY(`channelName`)
);

CREATE TABLE IF NOT EXISTS `assistant_messages` (
    `id` TEXT NOT NULL,
    `conversationKey` TEXT NOT NULL,
    `sender` TEXT NOT NULL,
    `agentId` TEXT,
    `agentName` TEXT NOT NULL,
    `businessId` TEXT,
    `text` TEXT NOT NULL,
    `kind` TEXT NOT NULL,
    `actionId` TEXT,
    `proposedToolName` TEXT,
    `proposedToolPayload` TEXT,
    `payloadHash` TEXT,
    `approvalId` TEXT,
    `actionResolved` INTEGER NOT NULL,
    `createdAt` INTEGER NOT NULL,
    PRIMARY KEY(`id`),
    FOREIGN KEY(`agentId`) REFERENCES `ai_agents`(`id`) ON UPDATE CASCADE ON DELETE SET NULL,
    FOREIGN KEY(`businessId`) REFERENCES `businesses`(`id`) ON UPDATE CASCADE ON DELETE SET NULL
);
CREATE INDEX IF NOT EXISTS `index_assistant_messages_conversationKey_createdAt` ON `assistant_messages` (`conversationKey`, `createdAt`);
CREATE INDEX IF NOT EXISTS `index_assistant_messages_agentId` ON `assistant_messages` (`agentId`);
CREATE INDEX IF NOT EXISTS `index_assistant_messages_businessId` ON `assistant_messages` (`businessId`);
```

## 3. Financial Minor-Unit Representation
`financial_records.amountCents` stores exact integer minor units parsed via `java.math.BigDecimal` (`SupportedCurrency.parseExactMinorUnits`):
- 2 decimal currencies (`USD`, `EGP`, `AED`, `SAR`, `EUR`, `GBP`): `10.50` -> `1050`
- 3 decimal currencies (`KWD`): `10.500` -> `10500`
- 0 decimal currencies (`JPY`): `1050` -> `1050`
- Each `FinancialRecord` currency must match the parent `Business.currency` ISO-4217 code.

## 4. DataStore Separation & Backup Exclusions
- `datastore/bizchefs_owner_vault.preferences_pb` (AndroidKeyStore AES-GCM sealed PBKDF2 PIN verifier, email, lockout state) and `database/*` are **excluded** from Android cloud backup and device-to-device transfer in `backup_rules.xml` and `data_extraction_rules.xml`.
- `datastore/ui_preferences.preferences_pb` stores strictly non-sensitive UI settings (`language`, `ttsEnabled`, `selectedBusinessId`, `inactivityTimeoutMs`, `lockOnBackground`).
