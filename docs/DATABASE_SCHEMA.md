# BizChefs One — Database Schema & Migration Reference (Room v3)

- **Database Name:** `bizchefs_one_vault.db`
- **Room Version:** `3`
- **Identity Hash (verified v3 build):** `9b128c0e5c309045fd60322bf6fff012`.
- **Schema Export Path:** `app/schemas/com.example.data.local.BizChefsDatabase/3.json`
- **Foreign Key Enforcement:** `PRAGMA foreign_keys = ON` enforced in `RoomDatabase.Callback.onOpen` (outside migration transactions)
- **Destructive Migrations:** Forbidden (`fallbackToDestructiveMigration` is NOT used). Upgrade paths `1 -> 2 -> 3` and `2 -> 3` are implemented non-destructively in `BizChefsDatabase.MIGRATION_1_2` and `BizChefsDatabase.MIGRATION_2_3`.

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
| `legacy_quarantine` | `id` | Immutable migration quarantine/repair log | `(sourceTable, sourceRowId)`, `(resolution)` |

---



## 2. Supported upgrade paths

- **Fresh install:** Room creates the v3 schema from the 14 current entities.
- **Previously released v2 (13 entities):** `MIGRATION_2_3` creates only `legacy_quarantine` and its two indexes. Existing v2 tables and rows are not rebuilt or deleted.
- **v1 installation:** `MIGRATION_1_2` performs the non-destructive legacy repair/quarantine and invalidates unverified pending approvals; Room then runs `MIGRATION_2_3`. The latter uses `CREATE TABLE IF NOT EXISTS` so the quarantine table already created by the v1 migration is preserved.

The Room KSP-generated v3 schema was verified in CI (14 entities; identity hash above). The exact generated v3 snapshot is included in this pull request at `app/schemas/com.example.data.local.BizChefsDatabase/3.json`, alongside the existing historical v1 and v2 snapshots. The three versioned JSON snapshots are the authoritative Room schema exports for fresh-install and migration verification. Never hand-author an identity hash or schema JSON; regenerate snapshots through Room KSP and commit the generated artifacts verbatim.

## 3. Exact SQLite DDL (must be verified against generated `3.json`)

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

CREATE TABLE IF NOT EXISTS `legacy_quarantine` (
    `id` TEXT NOT NULL,
    `sourceTable` TEXT NOT NULL,
    `sourceRowId` TEXT NOT NULL,
    `missingParentTable` TEXT NOT NULL,
    `missingParentId` TEXT,
    `resolution` TEXT NOT NULL,
    `reason` TEXT NOT NULL,
    `rawRowPayload` TEXT NOT NULL,
    `quarantinedAt` INTEGER NOT NULL,
    PRIMARY KEY(`id`)
);
CREATE INDEX IF NOT EXISTS `index_legacy_quarantine_sourceTable_sourceRowId` ON `legacy_quarantine` (`sourceTable`, `sourceRowId`);
CREATE INDEX IF NOT EXISTS `index_legacy_quarantine_resolution` ON `legacy_quarantine` (`resolution`);
```

---

## 4. v1 -> v2 Migration Sequence, Orphan Policy & Verification

1. **Transaction-Safe Execution Order:**
   - `MIGRATION_1_2` runs inside Room's single SQLite migration transaction and **never** attempts to toggle `PRAGMA foreign_keys` inside that transaction (SQLite ignores `PRAGMA foreign_keys = OFF/ON` inside active transactions).
   - Tables are rebuilt in strict parent-before-child topological order (`legacy_quarantine` -> `owner_workspaces` -> `businesses` -> `business_members` -> `ai_agents` -> `business_tasks` -> `approval_requests` -> `financial_records` -> `notifications` -> `audit_events` -> `automation_rules` -> `automation_logs` -> `assistant_messages`).
   - At completion, `MIGRATION_1_2` executes both `PRAGMA foreign_key_check` (must return 0 rows) and `PRAGMA integrity_check` (must return `ok`). If any step throws or validation fails, Room rolls back the entire transaction cleanly leaving the database intact at v1.
2. **Zero Silent Data Loss (`legacy_quarantine`):**
   - **Quarantined (`resolution = 'QUARANTINED'`):** Orphaned rows that cannot satisfy strict `RESTRICT` FKs without fabricating parents (`businesses` with blank `ownerId`, `business_members` missing `businesses`, `ai_agents` missing `owner_workspaces` or referencing missing `businesses`, `business_tasks` referencing missing `businesses`, `approval_requests` missing `businesses`/`ai_agents`, `financial_records` missing `businesses`, `automation_rules` missing `businesses`, `automation_logs` missing `automation_rules`/`businesses`) are preserved verbatim in `legacy_quarantine` with original row ID, missing parent table/ID, reason, and raw field payload.
   - **Never Escalate Scope:** Orphaned business-scoped `ai_agents`, `business_tasks`, and `automation_rules` are **never** converted to global (`businessId = NULL`) Personal Operator scope.
   - **Repaired Nullable Relations (`resolution = 'REPAIRED_SET_NULL'`):** Rows with `ON DELETE SET NULL` FKs (`business_tasks.assignedAgentId`, `notifications.businessId`, `assistant_messages.agentId`/`businessId`) or immutable `audit_events` referencing a deleted/missing `businessId` are cleared to `NULL` while simultaneously recording a `REPAIRED_SET_NULL` snapshot in `legacy_quarantine` (and appending `[Orphaned v1 businessId=...]` to `audit_events.details`).
3. **Legacy Approval Invalidation:**
   - Migrated v1 `approval_requests` with `status = 'PENDING'` lack cryptographic `actionId`/`payloadHash`. `MIGRATION_1_2` marks them `status = 'EXPIRED'`, `expiresAt = createdAt`, `resolvedBy = 'system_migration_1_2'`, `executionOutcome = 'MIGRATION_INVALIDATED_UNVERIFIED_LEGACY'`, preserves historical non-pending statuses with `LEGACY_HISTORICAL_<STATUS>`, and writes a `LEGACY_PENDING_APPROVAL_EXPIRED` record into `audit_events`.
   - `BizChefsRepository.resolveApproval` rejects any `legacy_act_*` / `legacy_unhashed_*` row with `SecurityException` even if status or expiration is later modified.

---

## 5. Financial Minor-Unit Representation & Backup Exclusions
- `financial_records.amountCents` stores exact integer minor units parsed via `java.math.BigDecimal` (`SupportedCurrency.parseExactMinorUnits`): 2 decimals (`USD`, `EGP`, `AED`, `SAR`, `EUR`, `GBP`), 3 decimals (`KWD`), 0 decimals (`JPY`). Each entry must match its parent `Business.currency`.
- `datastore/bizchefs_owner_vault.preferences_pb` and `database/*` are excluded from Android cloud backup and device-to-device transfer in `backup_rules.xml` and `data_extraction_rules.xml`.
- `datastore/ui_preferences.preferences_pb` stores non-sensitive UI settings (`language`, `ttsEnabled`, `selectedBusinessId`, `inactivityTimeoutMs`, `lockOnBackground`).

## 6. Verification Commands
- Compile debug APK & regenerate Room schemas: `gradle :app:assembleDebug`
- Run JVM, Robolectric, Security, Migration & Approval tests: `gradle :app:testDebugUnitTest`
- Run Android Lint: `gradle :app:lintDebug`
- CI emulator instrumented suite (requires emulator/KVM in GitHub Actions): `gradle :app:connectedDebugAndroidTest`
