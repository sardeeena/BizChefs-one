# BizChefs One — Database Schema & Migration Reference (Room v4)

- **Database Name:** `bizchefs_one_vault.db`
- **Room Version:** `4`
- **Identity Hash (verified v4 KSP schema):** `c7a5e62b95967b5c0ac4da2f40833a81`
- **Schema Export Path:** `app/schemas/com.example.data.local.BizChefsDatabase/4.json`
- **Foreign Key Enforcement:** `PRAGMA foreign_keys = ON` enforced in `RoomDatabase.Callback.onOpen` (outside migration transactions)
- **Destructive Migrations:** Forbidden (`fallbackToDestructiveMigration` is NOT used). Upgrade paths `1 -> 2 -> 3 -> 4`, `2 -> 3 -> 4`, and `3 -> 4` are implemented non-destructively in `BizChefsDatabase.MIGRATION_1_2`, `BizChefsDatabase.MIGRATION_2_3`, and `BizChefsDatabase.MIGRATION_3_4`.

---

## 1. Entity & Relationship Summary

| Table | Primary Key | Foreign Keys & Delete Policy | Indexes |
|---|---|---|---|
| `owner_workspaces` | `ownerId` | Root owner workspace anchor | PK on `ownerId` |
| `businesses` | `id` | `ownerId` -> `owner_workspaces(ownerId)` (`ON DELETE RESTRICT`, `ON UPDATE CASCADE`) | `(ownerId)`, `(ownerId, name)` |
| `business_members` | `id` | `businessId` -> `businesses(id)` (`ON DELETE RESTRICT`, `ON UPDATE CASCADE`) | `(businessId)` |
| `ai_agents` | `id` | `ownerId` -> `owner_workspaces(ownerId)` (`RESTRICT`), `businessId` -> `businesses(id)` (`RESTRICT`) | `(ownerId)`, `(businessId)` |
| `business_tasks` | `id` | `businessId` -> `businesses(id)` (`RESTRICT`), `assignedAgentId` -> `ai_agents(id)` (`SET NULL`) | `(ownerId)`, `(businessId, status)`, `(assignedAgentId)` |
| `approval_requests` | `id` | `businessId` -> `businesses(id)` (`RESTRICT`), `agentId` -> `ai_agents(id)` (`RESTRICT`) | `(businessId, status)`, `(agentId)`, `UNIQUE(actionId)` |
| `financial_records` | `id` | `businessId` -> `businesses(id)` (`RESTRICT`) | `(businessId, recordedAt)`, `(businessId, currency)` |
| `notifications` | `id` | `businessId` -> `businesses(id)` (`SET NULL`) | `(ownerId)`, `(businessId, isRead, createdAt)` |
| `audit_events` | `id` | `businessId` -> `businesses(id)` (`RESTRICT`) | `(ownerId)`, `(businessId, timestamp)`, `(actorId, timestamp)` |
| `automation_rules` | `id` | `businessId` -> `businesses(id)` (`RESTRICT`) | `(ownerId)`, `(businessId, enabled)` |
| `automation_logs` | `id` | `ruleId` -> `automation_rules(id)` (`CASCADE`), `businessId` -> `businesses(id)` (`RESTRICT`) | `(ownerId)`, `(ruleId, timestamp)`, `(businessId)`, `(ownerId, idempotencyKey)` |
| `channel_configs` | `id` | Owner-scoped provider handoff configuration (`ownerId` nullable only for preserved v3 legacy rows) | `(ownerId)`, `UNIQUE(ownerId, channelName)` |
| `assistant_messages` | `id` | `agentId` -> `ai_agents(id)` (`SET NULL`), `businessId` -> `businesses(id)` (`SET NULL`) | `(ownerId)`, `(conversationKey, createdAt)`, `(agentId)`, `(businessId)` |
| `legacy_quarantine` | `id` | Immutable migration quarantine/repair log (`ownerId` nullable for ambiguous legacy conflict snapshots) | `(ownerId)`, `(sourceTable, sourceRowId)`, `(resolution)` |

---

## 2. Supported Upgrade Paths

- **Fresh install:** Room creates the v4 schema directly from the 14 current entities (`identityHash = c7a5e62b95967b5c0ac4da2f40833a81`), and `INTEGRITY_CALLBACK` installs all 42 runtime triggers.
- **v3 -> v4 installation (`MIGRATION_3_4`):**
  - Adds nullable `ownerId TEXT` + owner index to `business_tasks`, `notifications`, `audit_events`, `automation_rules`, `automation_logs`, `assistant_messages`, and `legacy_quarantine`.
  - Rebuilds `channel_configs` with surrogate primary key `id`, nullable `ownerId`, `index_channel_configs_ownerId`, and `UNIQUE(ownerId, channelName)`, preserving any v3 rows under deterministic `legacy_channel_<hex>` IDs with `ownerId = NULL` (never auto-adopted).
  - Replaces `index_automation_logs_idempotencyKey` with non-unique composite `index_automation_logs_ownerId_idempotencyKey` (preserving historical duplicate log rows while runtime triggers enforce owner-scoped uniqueness for new inserts).
  - Quarantines conflicting parent ownership/scope rows into `legacy_quarantine` before leaving ambiguous rows unattributed (`ownerId = NULL`) and hidden from owner-scoped reads.
  - Backfills `ownerId` conservatively only where authoritative relational parents prove agreement.
  - Verifies `PRAGMA foreign_key_check` and `PRAGMA integrity_check` before commit.
- **Previously released v2 (`MIGRATION_2_3` -> `MIGRATION_3_4`):** `MIGRATION_2_3` creates `legacy_quarantine` and its base indexes without modifying existing v2 tables, followed by `MIGRATION_3_4`.
- **v1 installation (`MIGRATION_1_2` -> `MIGRATION_2_3` -> `MIGRATION_3_4`):** `MIGRATION_1_2` performs non-destructive legacy repair/quarantine and invalidates unverified pending approvals; Room then runs `MIGRATION_2_3` (preserving `legacy_quarantine` via `CREATE TABLE IF NOT EXISTS`) and `MIGRATION_3_4`.

The exact Room KSP-generated v4 schema is committed at `app/schemas/com.example.data.local.BizChefsDatabase/4.json` (14 entities; identity hash above). Never hand-author or manually edit the identity hash or schema JSON.

---

## 3. Human-Readable SQLite DDL Reference (Room v4)

The DDL below matches `app/schemas/com.example.data.local.BizChefsDatabase/4.json` and `database/fresh_install_v4.sql`. The generated Room snapshot remains authoritative.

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
    `ownerId` TEXT,
    PRIMARY KEY(`id`),
    FOREIGN KEY(`businessId`) REFERENCES `businesses`(`id`) ON UPDATE CASCADE ON DELETE RESTRICT,
    FOREIGN KEY(`assignedAgentId`) REFERENCES `ai_agents`(`id`) ON UPDATE CASCADE ON DELETE SET NULL
);
CREATE INDEX IF NOT EXISTS `index_business_tasks_ownerId` ON `business_tasks` (`ownerId`);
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
    `ownerId` TEXT,
    PRIMARY KEY(`id`),
    FOREIGN KEY(`businessId`) REFERENCES `businesses`(`id`) ON UPDATE CASCADE ON DELETE SET NULL
);
CREATE INDEX IF NOT EXISTS `index_notifications_ownerId` ON `notifications` (`ownerId`);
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
    `ownerId` TEXT,
    PRIMARY KEY(`id`),
    FOREIGN KEY(`businessId`) REFERENCES `businesses`(`id`) ON UPDATE CASCADE ON DELETE RESTRICT
);
CREATE INDEX IF NOT EXISTS `index_audit_events_ownerId` ON `audit_events` (`ownerId`);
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
    `ownerId` TEXT,
    PRIMARY KEY(`id`),
    FOREIGN KEY(`businessId`) REFERENCES `businesses`(`id`) ON UPDATE CASCADE ON DELETE RESTRICT
);
CREATE INDEX IF NOT EXISTS `index_automation_rules_ownerId` ON `automation_rules` (`ownerId`);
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
    `ownerId` TEXT,
    PRIMARY KEY(`id`),
    FOREIGN KEY(`ruleId`) REFERENCES `automation_rules`(`id`) ON UPDATE CASCADE ON DELETE CASCADE,
    FOREIGN KEY(`businessId`) REFERENCES `businesses`(`id`) ON UPDATE CASCADE ON DELETE RESTRICT
);
CREATE INDEX IF NOT EXISTS `index_automation_logs_ownerId` ON `automation_logs` (`ownerId`);
CREATE INDEX IF NOT EXISTS `index_automation_logs_ruleId_timestamp` ON `automation_logs` (`ruleId`, `timestamp`);
CREATE INDEX IF NOT EXISTS `index_automation_logs_businessId` ON `automation_logs` (`businessId`);
CREATE INDEX IF NOT EXISTS `index_automation_logs_ownerId_idempotencyKey` ON `automation_logs` (`ownerId`, `idempotencyKey`);

CREATE TABLE IF NOT EXISTS `channel_configs` (
    `id` TEXT NOT NULL,
    `ownerId` TEXT,
    `channelName` TEXT NOT NULL,
    `configuredAccount` TEXT NOT NULL,
    `connected` INTEGER NOT NULL,
    `updatedAt` INTEGER NOT NULL,
    PRIMARY KEY(`id`)
);
CREATE INDEX IF NOT EXISTS `index_channel_configs_ownerId` ON `channel_configs` (`ownerId`);
CREATE UNIQUE INDEX IF NOT EXISTS `index_channel_configs_ownerId_channelName` ON `channel_configs` (`ownerId`, `channelName`);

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
    `ownerId` TEXT,
    PRIMARY KEY(`id`),
    FOREIGN KEY(`agentId`) REFERENCES `ai_agents`(`id`) ON UPDATE CASCADE ON DELETE SET NULL,
    FOREIGN KEY(`businessId`) REFERENCES `businesses`(`id`) ON UPDATE CASCADE ON DELETE SET NULL
);
CREATE INDEX IF NOT EXISTS `index_assistant_messages_ownerId` ON `assistant_messages` (`ownerId`);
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
    `ownerId` TEXT,
    PRIMARY KEY(`id`)
);
CREATE INDEX IF NOT EXISTS `index_legacy_quarantine_ownerId` ON `legacy_quarantine` (`ownerId`);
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
   - **Quarantined (`resolution = 'QUARANTINED'`):** Orphaned rows that cannot satisfy strict `RESTRICT` FKs without fabricating parents are preserved verbatim in `legacy_quarantine` with original row ID, missing parent table/ID, reason, and raw field payload.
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
- Regenerate & SQLite-validate fresh-install script: `python3 scripts/generate_fresh_install_v4.py`
- CI emulator instrumented suite (requires emulator/KVM in GitHub Actions): `gradle :app:connectedDebugAndroidTest`

## 7. Complete Fresh-Install SQL Artifact

The complete SQL artifact for a **new/empty Room v4 database** is maintained at `database/fresh_install_v4.sql`. It is generated by `scripts/generate_fresh_install_v4.py` from `app/schemas/com.example.data.local.BizChefsDatabase/4.json` and `BizChefsDatabase.INTEGRITY_CALLBACK`, and includes all 14 tables, 33 indexes, Room identity metadata (`c7a5e62b95967b5c0ac4da2f40833a81`), and all 42 runtime integrity triggers.

- Use this script only when creating a new, empty database.
- Never run it over an existing vault or use it as an upgrade mechanism.
- Existing installations must upgrade through the app's non-destructive Room migrations (`1 -> 2 -> 3 -> 4`).
- After running it, `PRAGMA foreign_key_check` must return no rows and `PRAGMA integrity_check` must return `ok`.
- When the Room schema version changes, regenerate the Room snapshot with KSP and generate a new versioned fresh-install SQL artifact without hand-editing the JSON or identity hash.
