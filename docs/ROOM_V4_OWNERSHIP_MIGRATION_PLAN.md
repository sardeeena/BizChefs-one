# Room v4 — Explicit Ownership Attribution Migration Plan

**Status:** Design gate only. No schema or application behavior changes are made by this document.
**Baseline:** Room v3, 14 entities, single-owner local vault.
**Safety rule:** Never assign an ambiguous historical row to the currently unlocked owner merely because that owner is active.

## 1. Why v4 is required

The PIN vault stores one active owner identity, but the v3 database can retain multiple historical `owner_workspaces` rows. Several tables also allow `businessId = NULL` and do not carry an owner key. Their current repository flows treat null-business rows as visible to whichever owner unlocks the vault. That is not sufficient evidence of ownership.

Confirmed affected v3 flows and tables:

| Table | Current null/global behavior | Ownership evidence available in v3 | v4 action |
|---|---|---|---|
| `business_tasks` | A task with null business and null assigned agent is visible to any unlocked owner | Business parent and/or assigned agent, if present | Add nullable `ownerId`; backfill only when parent evidence agrees; explicit owner on all new tasks |
| `notifications` | Null-business notifications are visible to any unlocked owner | Business parent only | Add nullable `ownerId`; business-scoped rows can be backfilled; null-business history remains unassigned |
| `audit_events` | Owner, operator, `unknown`, and migration actor rows may be visible when business is null | Business parent, owner actor ID, or operator agent ID | Add nullable `ownerId`; assign only when independent evidence agrees; unknown/system-only rows remain unassigned |
| `automation_rules` | Null-business rules are visible to any unlocked owner | Business parent only | Add nullable `ownerId`; global historical rules remain unassigned |
| `automation_logs` | Null-business logs are visible to any unlocked owner | Parent rule and optional business | Add nullable `ownerId`; derive from rule and business only when consistent |
| `channel_configs` | All channel configurations are visible to any unlocked owner | No owner/business parent | Add nullable `ownerId`; existing rows remain unassigned; new rows require current owner |
| `assistant_messages` | Messages are filtered by agent/business, but legacy null/mismatched relations remain ambiguous | Agent and/or business parent | Add nullable `ownerId`; derive only from consistent parents; new rows require current owner |
| `legacy_quarantine` | Already hidden fail-closed in repository flow | Source table/row metadata may not resolve to a surviving authoritative parent | Add nullable `ownerId` only if useful; default existing rows to NULL and keep hidden until verified |

The current quarantine mitigation remains in force. This plan does not relax it.

## 2. Product boundary

BizChefs One remains a **single-owner local vault**. This migration is not a multi-user or shared-device feature. The explicit owner keys are required to preserve historical provenance and ensure that old records cannot leak into a newly initialized vault on a device/database that contains legacy rows.

Do not add owner switching, multi-owner UI, cloud sync, or shared-vault behavior as part of v4.

## 3. Proposed schema changes

Add nullable `ownerId TEXT` with a foreign key to `owner_workspaces(ownerId)` and an owner index to:

- `business_tasks`
- `notifications`
- `audit_events`
- `automation_rules`
- `automation_logs`
- `channel_configs`
- `assistant_messages`
- `legacy_quarantine` (optional; include only if migration/review workflows need explicit attribution)

Nullable is intentional for legacy rows that cannot be attributed safely. New application-created rows must always write a non-null owner ID; runtime triggers must reject new null-owner writes for the owner-scoped operational tables.

Tables whose owner is already explicit or unambiguously inherited from a required parent do not need redundant owner columns in v4: `owner_workspaces`, `businesses`, `ai_agents`, `business_members`, and `financial_records`. `approval_requests` has a required agent parent; its owner must be derived and validated against the agent and optional business in queries/triggers rather than guessed from the session.

Before coding, verify the exact exported Room v3 column definitions and index names. Do not hand-edit the generated schema JSON or identity hash.

## 4. Conservative v3 → v4 backfill rules

Perform all backfills inside Room's migration transaction. Backfill is attribution-only: do not rewrite primary keys, payloads, timestamps, statuses, financial values, idempotency keys, or conversation keys.

### Tasks
- If a business exists and an assigned agent exists, both must resolve to the same owner; otherwise leave `ownerId = NULL`.
- If only a business exists, use its owner.
- If only an assigned agent exists, use its owner.
- If both are null, leave the historical row unassigned.
- Do not change `businessId` or `assignedAgentId` as a shortcut.

### Notifications
- If `businessId` resolves to a business, use that business owner.
- If `businessId` is null, leave the historical row unassigned.

### Audit events
- A business parent may provide an owner.
- An `OWNER` actor may provide an owner only when `actorId` exactly matches an existing `owner_workspaces.ownerId`.
- An `OPERATOR` actor may provide an owner only when `actorId` resolves to an existing agent.
- If available evidence disagrees, leave the row unassigned.
- `unknown`, `system_migration_1_2`, and other non-parent actor strings alone never prove ownership.

### Automation rules and logs
- A business-scoped rule can inherit its business owner.
- A null-business historical rule remains unassigned; never promote it to the active owner.
- A log may inherit from its rule only when its optional business reference is consistent with the rule's owner and scope.
- Preserve every idempotency key and existing log; never delete/rewrite logs to make a migration pass.

### Channel configurations
- No owner can be inferred from the v3 row. Existing rows remain unassigned.
- New configurations must be written with the current session owner ID and only that owner's configurations may be read.

### Assistant messages
- Resolve owner from the agent and business when present.
- If both exist, they must be consistent: a business-scoped agent must match the message business; a personal agent may refer to a business owned by the same owner.
- Missing agent, missing business where required, or conflicting evidence leaves the row unassigned.
- Preserve all raw message content and prepared-action hashes.

### Legacy quarantine
- Existing rows remain unassigned unless a surviving, authoritative source relation proves ownership.
- Do not expose or automatically resolve ambiguous rows. Keep the current empty fail-closed flow until a separate reviewed repair workflow exists.

## 5. Runtime invariants after migration

1. Every new task, notification, audit event, automation rule, automation log, channel config, and assistant message carries the active `ownerId`.
2. Owner ID is immutable after insert.
3. If a row has a business parent, the row owner must equal the business owner.
4. If a row has an agent parent, the row owner must equal the agent owner.
5. If a row has a rule parent, the log owner must equal the rule owner.
6. For rows with multiple parents, all parent-derived owners and business scopes must agree.
7. Reads, updates, and deletes include `ownerId = :activeOwnerId`; do not use `businessId IS NULL OR ...` as an ownership test.
8. Repository APIs must verify owner and parent scope before mutation and verify affected-row counts.
9. No DAO flow may expose unassigned legacy rows to an unlocked owner.
10. Existing append-only audit/financial/automation-log protections and idempotency constraints remain in force.

## 6. Migration and test gate

- Keep `MIGRATION_1_2` and `MIGRATION_2_3` unchanged.
- Add `MIGRATION_3_4`; Room must chain v1→v2→v3→v4 and v2→v3→v4.
- No destructive fallback.
- Export v4 schema through KSP; commit the exact generated JSON.
- Create a new `database/fresh_install_v4.sql` from the generated v4 schema plus the complete runtime trigger set. Keep `fresh_install_v3.sql` unchanged for historical reference.
- Validate new SQL only against a new empty database; never run it against an existing vault.

Required tests:
- Fresh v4 creation and Room identity validation.
- v1→v4, v2→v4, and v3→v4 migrations.
- Multiple historical owners with business-scoped rows attributed only from their own parent.
- Null-business/null-agent tasks, notifications, rules, logs, channel configs, unknown/system audit rows, and ambiguous assistant messages remain unassigned and invisible.
- Conflicting parent owners remain unassigned and unchanged.
- New owner-scoped global records are visible only to their exact owner.
- Cross-owner read/insert/update/delete tests for every affected DAO.
- Trigger tests on Android SQLite, not only Robolectric.
- Repeated open, interrupted migration rollback, `PRAGMA foreign_key_check`, and `PRAGMA integrity_check`.
- Verify legacy quarantine remains fail-closed and historical ledger values/idempotency keys remain byte-for-byte unchanged.

## 7. Rollout order

1. Implement entity and migration changes on a dedicated branch.
2. Add owner-scoped repository/DAO APIs and update every create/update path atomically.
3. Add migration fixtures and cross-owner tests before changing UI flows.
4. Generate and review the KSP v4 schema.
5. Generate and independently validate the complete fresh-install v4 SQL.
6. Run full JVM/security/database/lint and Android emulator CI.
7. Review the full diff for any destructive SQL or guessed owner assignment.
8. Merge only after every required check is green and the migration review is complete.

**Do not implement a partial v4 that adds columns but leaves broad DAO reads or ownerless write paths in place. Do not ship v4 until the generated schema, SQL artifact, migration fixtures, and runtime guards all agree.**
