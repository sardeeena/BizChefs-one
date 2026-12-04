# BizChefs One — Runtime Database Integrity Guards

## Purpose

Room's generated v3 schema uses single-column foreign keys. Those keys prove that referenced rows exist, but by themselves they do not prove that related records belong to the same owner or business scope. The runtime guards in `BizChefsDatabase.INTEGRITY_CALLBACK` close the most important gaps without rebuilding tables or rewriting user data.

## Installation lifecycle

- The callback installs guards on both fresh database creation and every database open.
- Guard installation uses `CREATE TRIGGER IF NOT EXISTS`, so it is repeatable and safe for existing v3 databases. The previous conditional business-owner trigger is explicitly dropped before the new immutable-owner trigger is installed, so already-opened v3 databases receive the stronger rule on their next open.
- Foreign-key enforcement remains enabled with `PRAGMA foreign_keys = ON` in `onOpen`, outside Room migration transactions.
- No Room entity, column, index, identity hash, or schema version is changed by these triggers. The Room schema remains v3.
- Do not remove the callback or bypass it in production database builders.

## Enforced invariants

| Table | Invariant |
|---|---|
| `businesses` | `ownerId` is immutable after creation. The app has no business-transfer workflow; blocking ownership changes prevents all attached business data from being silently transferred to another owner, including when no agent rows exist. Currency values must be one of the explicitly supported codes (`USD`, `EGP`, `AED`, `SAR`, `EUR`, `GBP`, `KWD`, `JPY`), with validation on insert and currency change. |
| `ai_agents` | A business-scoped agent's `businessId` must reference a business whose `ownerId` equals the agent's `ownerId`. Owner-level agents with `businessId = NULL` remain valid. |
| `business_tasks` | A business-scoped assigned agent must belong to the same business as the task. An owner-level agent (`businessId = NULL`) may still be assigned to a task in any business owned by that same owner, but not another owner's business. |
| `approval_requests` | A business-scoped agent must match the approval's business. Owner-level agents remain usable for business approvals belonging to their owner. |
| `assistant_messages` | A business-scoped agent must match the message's business. Owner-level agent conversations may carry the active business context only for a business belonging to that agent's owner. |
| `financial_records` | The record currency must be supported and exactly match the parent business currency. New rows require a positive amount no greater than `9,999,999,999,999` minor units and an allowed entry type (`REVENUE`, `EXPENSE`, `INVOICE`). Ledger rows are append-only; updates and deletes are rejected. A business currency cannot be changed while existing ledger rows use another currency. |
| `audit_events` | Audit rows are append-only; updates and deletes are rejected. |
| `automation_logs` | A log's business must exactly match its automation rule's business, including NULL owner-level scope. Logs are append-only; updates/deletes are rejected, and a rule with logs cannot be deleted, so cascade deletion cannot erase idempotency history. |
| `automation_logs.idempotencyKey` | New keys must be nonblank and globally unique across all automation rules, matching `findLogByIdempotencyKey` semantics. Updates cannot introduce duplicate keys. |

## Historical-data safety

Installing a trigger does not rewrite, delete, or silently repair existing rows. In particular, if an older database already contains duplicate idempotency keys or cross-scope rows, those historical rows remain untouched. New invalid writes are rejected. Before considering any cleanup or stricter table-level unique index, inspect the actual local database data and define an explicit preservation/quarantine policy; never assume test data or discard history.

The migration system remains non-destructive. No destructive fallback, database reset, or schema rebuild is introduced by this guard layer.

## Verification

`DatabaseScopeInvariantTest` covers:
- Rejecting an AI agent linked to another owner's business.
- Rejecting task, approval, and assistant-message links that cross a business-scoped agent boundary.
- Preserving owner-level-agent behavior across the same owner's businesses while rejecting another owner's businesses.
- Rejecting financial records whose currency does not match the business currency.
- Rejecting automation logs whose business does not match their rule.
- Enforcing global idempotency keys across different rules and rejecting blank keys.
- Rejecting automation-log updates/deletes, including rule deletion that would cascade into its log history.
- Rejecting updates/deletes to financial and audit history, and rejecting a currency change that would invalidate existing ledger rows.
- Installing guards on an already-existing database without deleting historical duplicate log rows.

The test also runs SQLite `foreign_key_check` and `integrity_check`.

## Important boundary

These triggers protect writes at the SQLite layer; repository authorization and owner-filtered flows remain required. They do not replace UI/session checks, audit-actor authorization, or the review of broad DAO update queries. Any new DAO, migration, import/restore path, or raw SQL writer must preserve these invariants and be covered by regression tests.
