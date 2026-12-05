# Room v4 ownership migration — implementation contract

**Status:** implemented in the current Room v4 codebase (`identityHash = c7a5e62b95967b5c0ac4da2f40833a81`): Room v4 entities, conservative `MIGRATION_3_4`, rebuilt `channel_configs`, owner-qualified repository/DAO paths (`@VisibleForTesting` on legacy test-only DAO helpers), owner-qualified automation idempotency, 42 SQLite triggers, committed `4.json`, and SQLite-validated `database/fresh_install_v4.sql` are all present and covered by local JVM/Robolectric tests. Remote GitHub Actions CI and emulator instrumented tests (`connectedDebugAndroidTest`) await runner execution.  
**Previous baseline:** Room v3, 14 entities (`3.json`).  
**Product constraint:** BizChefs One remains a single-active-owner local vault. This migration does not add multi-owner UI, cloud sync, or shared workspaces.

## 1. Goals and non-goals

Room v4 gives every owner-owned record durable provenance. Repository filters must use the persisted `ownerId`, not infer ownership from a nullable `businessId`, actor string, conversation key, or currently unlocked session.

The migration must preserve every v3 row. A row whose owner cannot be proven remains stored with `ownerId = NULL`, is hidden from owner-facing flows, and cannot be mutated by normal repository operations. Do not assign ambiguous rows to the current PIN owner.

No production data cleanup, reset, or deletion is part of this work.

## 2. Schema changes

Add nullable `ownerId TEXT` to the following existing tables. Nullable is solely for preserving legacy rows that cannot be attributed; every new repository write must supply the active owner and database triggers must reject new unowned rows.

| Table | Owner derivation for existing v3 rows |
|---|---|
| `business_tasks` | From `businesses.ownerId` when business exists; otherwise from `ai_agents.ownerId` only when assigned agent exists and its scope is consistent. If neither proves owner, keep NULL. If both exist but disagree, keep NULL and record a quarantine snapshot. |
| `notifications` | From existing non-null `businessId` joined to `businesses`; null-business notifications remain NULL. |
| `audit_events` | From `businessId`'s business owner; otherwise from an exact `actorId` match to an owner workspace or AI agent. System/unknown actors without a parent remain NULL. |
| `automation_rules` | From non-null `businessId` joined to `businesses`; null-business rules remain NULL. |
| `automation_logs` | From the referenced rule's owner only when the log business and rule business are consistent and any business FK resolves to that same owner. Otherwise NULL. |
| `assistant_messages` | From agent and/or business only when every present relation resolves and both imply the same owner. Messages with neither reliable parent or conflicting parents remain NULL. |
| `legacy_quarantine` | Keep NULL unless a separate, structured source-row relationship proves the owner. Never parse the free-form raw payload to guess ownership. |

Add owner indexes for each table. Automation logs also have a non-unique lookup index on (`ownerId`, `idempotencyKey`); runtime triggers reject new duplicate keys within the same owner while preserving historical duplicate log rows. The index must remain non-unique because a migration must never discard or reject existing duplicate history. Add SQLite insert/update guards so:
- A non-null ownerId references an existing `owner_workspaces.ownerId`.
- Business-bound rows have the same ownerId as the referenced business.
- Agent-bound rows have the same ownerId as the referenced agent.
- Automation logs match the referenced rule's owner and business scope.
- Assistant message agent/business references agree with ownerId and each other.
- New rows in owner-owned tables cannot be inserted with ownerId NULL.
- Once assigned, ownerId cannot be changed to another owner.
- Historical NULL-owner rows remain intact and inaccessible; ordinary updates cannot use them as an adoption mechanism.

### Channel configuration

Rebuild `channel_configs` because v3's `channelName` primary key and REPLACE upsert can overwrite another configuration. Use a stable row `id` primary key, nullable legacy `ownerId`, `channelName`, and a unique composite index on (`ownerId`, `channelName`). SQLite permits multiple NULL values in a unique index, while active owner writes always have a non-null ownerId. Preserve each old v3 row with a deterministic legacy id and NULL ownerId. New rows use an owner-qualified deterministic id or generated UUID; reads and writes always include ownerId. Do not automatically adopt the legacy row.

## 3. Migration behavior

- Add `MIGRATION_3_4`; retain the existing v1→v2 and v2→v3 chain. Room will execute v1→v2→v3→v4 and v2→v3→v4 for older installs.
- Use a transaction-safe rebuild only for `channel_configs`; add nullable owner columns and indexes for the other tables.
- Backfill with SQL joins against authoritative parent rows. Never use the current session/PIN owner as a fallback.
- For conflicting parent attribution, preserve the complete pre-migration row in `legacy_quarantine` before leaving the original row with NULL ownerId. Preserve the original ID and every source field.
- Preserve timestamps, statuses, payload hashes, action IDs, idempotency keys, conversation keys, and financial minor-unit values exactly.
- Do not modify the financial ledger, approval status, or historical enum values in this migration.
- Run `PRAGMA foreign_key_check` and `PRAGMA integrity_check` before migration completion; any failure must throw and roll back the transaction.
- Register v4 in Room's migration list; do not add destructive fallback.

## 4. Repository and DAO contract

Every owner-owned flow filters by `ownerId = activeSession.ownerId`. Approval reads/updates must join through an agent owned by the active owner and validate optional business scope; financial and member reads must join through an active-owner business. Every insert sets ownerId from the unlocked session after verifying all supplied business/agent/rule relations. Every update/delete includes ownerId in its SQL predicate or uses an owner-qualified parent join. Do not trust a caller-provided ownerId.

In particular, replace the current v3 workarounds with owner-scoped access for:
- personal tasks and notifications;
- owner-level audit events;
- owner-level automation rules and logs, including idempotency lookup;
- channel configurations;
- assistant conversations and prepared actions;
- quarantine records only when a reliable ownerId exists.

Keep ownerless historical rows hidden. New personal/unassigned tasks and owner-level notifications/automation are supported only when they are written with an explicit active ownerId. Do not re-enable access to legacy null-owner rows merely because a row is present; it must have verified owner attribution.

## 5. Required tests before merge

1. Fresh Room v4 database: schema validation, all expected indexes, trigger installation, foreign-key check and integrity check.
2. Migration from v3 with: business-bound rows, agent-only personal tasks, owner-level audit events, null-business notifications/rules/logs, assistant messages with one/two/no parents, conflicting parents, channel config rows, and quarantine rows.
3. Migration from v2 and v1 through the complete registered chain.
4. Multiple historical owner workspace rows: each attributable row receives only its proven parent owner; ambiguous rows remain NULL.
5. No ambiguous row is assigned to the active vault owner; every original ID/payload/value is preserved.
6. New inserts with NULL ownerId fail for all owner-owned records; foreign owner and mismatched parent inserts/updates fail at SQLite level.
7. Cross-owner reads, updates, deletes, approval action reuse, automation idempotency reuse, conversation access/clear, and channel config CRUD are isolated.
8. Reopen database repeatedly; triggers remain installed; ownerId immutability and append-only ledger/audit/log invariants remain effective.
9. Simulate migration failure and verify transaction rollback leaves the original v3 database readable and unchanged.
10. KSP-generated v4 JSON is committed from the actual build output. `scripts/generate_fresh_install_v4.py` derives `database/fresh_install_v4.sql` from that schema plus the exact runtime trigger definitions and validates it against SQLite. Never hand-author the Room identity hash.

## 6. Release verification status

Local verification completed against Room v4:
- generated KSP schema (`4.json`) matches Room's runtime schema;
- `database/fresh_install_v4.sql` generates cleanly and passes SQLite `foreign_key_check` + `integrity_check`;
- v1->v4, v2->v4, and v3->v4 migration tests pass locally;
- JVM/Robolectric unit, security, authorization, and UI tests pass locally;
- repository/DAO review confirms every production owner-owned path is owner-scoped.

Remaining before Play release:
- green remote GitHub Actions CI run and emulator instrumented SQLite tests (`connectedDebugAndroidTest`).