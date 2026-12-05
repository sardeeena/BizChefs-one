# BizChefs One — Database Ownership Audit and v4 Status

**Current codebase baseline:** Room v4 (`identityHash = c7a5e62b95967b5c0ac4da2f40833a81`), 14 entities, 33 indexes, 42 runtime integrity triggers.

## Executive result

The product remains a single-owner local vault. Room v4 is now the active database schema in the codebase: explicit `ownerId` columns and indexes, conservative `MIGRATION_3_4` backfill/quarantine, owner-qualified `channel_configs`, owner-scoped repository/DAO paths, owner-scoped automation idempotency, and SQLite ownership immutability triggers are active and locally verified via JVM/Robolectric tests, KSP schema export (`4.json`), and SQLite-validated `database/fresh_install_v4.sql`. Remote GitHub Actions CI and emulator instrumented tests (`connectedDebugAndroidTest`) still require remote runner execution. This does not add multi-owner UI or shared workspaces.

Do not add a second owner workspace to an existing vault without a separately designed migration and product-level ownership model.

## Entity ownership inventory

| Table | Room v4 ownership enforcement | Finding |
|---|---|---|
| owner_workspaces | `ownerId` primary key | Root owner anchor |
| businesses | `ownerId` FK to workspace + immutable trigger | Explicit owner scope |
| business_members | `businessId` FK | Owner inherited from business via SQL joins |
| ai_agents | `ownerId` FK; optional `businessId` + scope triggers | Explicit owner scope; business relationship must match owner |
| business_tasks | Nullable legacy `ownerId`, optional `businessId`/`assignedAgentId` + owner guard trigger | New rows enforce non-null matching `ownerId`; ambiguous historical rows stay `NULL` and hidden |
| approval_requests | Required `agentId` and optional `businessId` + scope triggers | Owner enforced via agent + optional business joins |
| financial_records | Required `businessId` FK + currency/append-only triggers | Owner inherited from business via SQL joins |
| notifications | Nullable legacy `ownerId`, optional `businessId` + owner guard trigger | New rows enforce non-null `ownerId`; legacy unowned null-business rows remain hidden |
| audit_events | Nullable legacy `ownerId`, actorRole guard + append-only trigger | `OWNER`/`OPERATOR` actor attribution validated by SQLite trigger and repository |
| automation_rules | Nullable legacy `ownerId`, optional `businessId` + owner guard trigger | New owner-level and business rules enforce `ownerId` |
| automation_logs | Nullable legacy `ownerId`, `ruleId`, optional `businessId` + idempotency trigger | Owner-scoped `(ownerId, idempotencyKey)` enforcement for new rows |
| channel_configs | Surrogate `id` PK, nullable legacy `ownerId`, `UNIQUE(ownerId, channelName)` | Legacy v3 rows remain `ownerId = NULL` and hidden; active writes require `ownerId` |
| assistant_messages | Nullable legacy `ownerId`, optional `agentId`/`businessId` + scope/owner triggers | All present parents and `ownerId` must agree |
| legacy_quarantine | Nullable legacy `ownerId` + immutability trigger | Only owner-attributed quarantine rows are visible; legacy conflicts remain hidden |

## Current access-boundary status

- All owner-facing repository queries and mutations for tasks, notifications, audit events, automation rules/logs, assistant conversations, channel configurations, and quarantine snapshots use owner-qualified DAO paths.
- Approval requests are scoped in SQL through their agent and optional business parents. Financial records and business members are scoped through their owning business.
- New owner-level tasks, notifications, automation rules/logs, channel configs, and assistant messages carry the active owner's persisted `ownerId`, even when `businessId` is `NULL`. Legacy rows whose owner cannot be proven remain `ownerId = NULL` and hidden.
- Unassigned personal tasks and owner-level automation rules are supported for explicitly owner-attributed v4 rows while historical unowned global rows remain inaccessible.
- Channel configurations are owner-scoped; any migrated v3 global row is retained with `ownerId = NULL` and is never auto-adopted.
- Audit events are attributed only from exact `OWNER` or `OPERATOR` actor roles and consistent parent scope enforced by `trg_audit_events_owner_guard_insert`.
- Unused unscoped DAO helpers were removed; remaining unscoped test fixtures are annotated with `@VisibleForTesting` so production repository code only uses owner-scoped or parent-owner-joined DAO paths.

## Safe v4 design status — implementation contract

The detailed migration and verification contract is maintained in [`ROOM_V4_MIGRATION_CONTRACT.md`](ROOM_V4_MIGRATION_CONTRACT.md).

A v4 migration must not guess the owner of an ambiguous historical row:

1. Preserve the product contract: one active owner per local vault. Do not introduce multi-owner workspace UX or imply that the app supports multiple simultaneous owners.
2. Enforce explicit `ownerId` attribution and immutability on owner-owned rows with SQLite insert/update triggers against `owner_workspaces`, `businesses`, `ai_agents`, and `automation_rules`.
3. Scope `channel_configs` per owner via `(ownerId, channelName)` without adopting legacy null-owner rows.
4. Derive legacy ownership only from authoritative, internally consistent parent rows; preserve conflicting rows verbatim in `legacy_quarantine`.
5. Preserve primary keys, timestamps, statuses, payload hashes, idempotency keys, and financial minor-unit values without rewriting ledger history.
6. Retain `MIGRATION_1_2`, `MIGRATION_2_3`, and `MIGRATION_3_4` with `PRAGMA foreign_key_check` and `PRAGMA integrity_check`; never use `fallbackToDestructiveMigration`.
7. Maintain KSP-generated `4.json` and SQLite-validated `database/fresh_install_v4.sql`; never hand-edit the Room identity hash.

## Current migration & artifact status

- Room schema version `4` is active with `MIGRATION_1_2`, `MIGRATION_2_3`, and `MIGRATION_3_4` registered.
- Destructive migration fallback is forbidden.
- `app/schemas/com.example.data.local.BizChefsDatabase/4.json` is committed from KSP output (`identityHash = c7a5e62b95967b5c0ac4da2f40833a81`).
- `scripts/generate_fresh_install_v4.py` derives and SQLite-validates `database/fresh_install_v4.sql` from `4.json` and `BizChefsDatabase.INTEGRITY_CALLBACK`. The generated SQL is a fresh/empty database script only, never an upgrade path.

## Ledger compatibility finding

The v2->v3 migration test fixture contains a historical `INCOME` ledger value. The domain mapper treats `INCOME` and unknown historical values as explicit legacy-only values without rewriting stored rows and rejects them for new entries.

## Quarantine-attribution mitigation

The active PIN vault stores one configured owner identity, while `legacy_quarantine` preserves ambiguous historical payloads with `ownerId = NULL`. Owner-scoped quarantine reads filter strictly by `ownerId = activeSession.ownerId`, keeping unattributed migration conflict snapshots hidden and never parsing free-form raw payloads to infer an owner.

