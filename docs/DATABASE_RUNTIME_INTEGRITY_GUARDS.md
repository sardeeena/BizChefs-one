# BizChefs One — Runtime Database Integrity Guards

## Purpose

Room's generated v4 schema uses single-column foreign keys. Those keys prove that referenced parent rows exist, but by themselves they do not prove that related records share the same owner, scope, or immutability rules—especially on tables where `ownerId` remains nullable solely to preserve unattributable historical v1–v3 records. The runtime guards in `BizChefsDatabase.INTEGRITY_CALLBACK` enforce 42 SQLite triggers without discarding historical rows.

## Installation lifecycle

- The callback installs all 42 triggers on both fresh database creation and every database open.
- Guard installation uses `CREATE TRIGGER IF NOT EXISTS`, so it is repeatable and safe for existing databases. Legacy conditional triggers (`trg_businesses_owner_change_scope_guard`, prior `trg_automation_logs_idempotency_*`) are explicitly dropped before installing the stricter owner-immutability and owner-scoped idempotency triggers.
- Foreign-key enforcement remains enabled with `PRAGMA foreign_keys = ON` in `onOpen`, outside Room migration transactions.
- `BizChefsDatabase.INTEGRITY_CALLBACK` is also parsed verbatim by `scripts/generate_fresh_install_v4.py` to generate `database/fresh_install_v4.sql`.
- Do not remove the callback or bypass it in production database builders.

## Enforced invariants

| Table | Invariant |
|---|---|
| `businesses` | `ownerId` is immutable after creation (`trg_businesses_owner_immutable`). Currency values must be one of `USD`, `EGP`, `AED`, `SAR`, `EUR`, `GBP`, `KWD`, `JPY`. |
| `ai_agents` | A business-scoped agent's `businessId` must reference a business whose `ownerId` equals the agent's `ownerId`. Owner-level agents (`businessId = NULL`) remain valid. |
| `business_tasks` | Assigned agent business scope must match task business/owner (`trg_business_tasks_agent_scope_*`). New/updated rows require non-null valid `ownerId` matching business/agent parents; `ownerId` is immutable (`trg_business_tasks_owner_guard_*`). |
| `approval_requests` | A business-scoped agent must match the approval's business, and personal agents cannot approve another owner's business actions. |
| `assistant_messages` | Business/agent scopes must agree, and `ownerId` must be non-null, valid, immutable, and agree with referenced agent/business parents (`trg_assistant_messages_owner_guard_*`). |
| `financial_records` | Record currency must be supported and match parent business currency; amounts must be `1..9,999,999,999,999` minor units and entry type `REVENUE`/`EXPENSE`/`INVOICE`. Ledger rows are append-only (`UPDATE`/`DELETE` rejected); business currency cannot change while ledger rows use another currency. |
| `notifications` | New/updated rows require valid non-null `ownerId` matching any referenced business, and `ownerId` is immutable (`trg_notifications_owner_guard_*`). |
| `audit_events` | Audit rows are append-only (`UPDATE`/`DELETE` rejected). New rows require valid non-null `ownerId` matching any referenced business, plus exact `OWNER` (`actorId == ownerId`) or `OPERATOR` (owned agent within matching scope) provenance (`trg_audit_events_owner_guard_*`). |
| `automation_rules` | New/updated rows require valid non-null `ownerId` matching any referenced business, and `ownerId` is immutable (`trg_automation_rules_owner_guard_*`). |
| `automation_logs` | Log `businessId` must match `automation_rules.businessId`, `ownerId` must match the rule/business and remain immutable, logs are append-only, and rules with execution history cannot be deleted (`trg_automation_rules_preserve_logs_delete`). |
| `automation_logs.idempotencyKey` | New keys must be nonblank and unique within `ownerId` (`trg_automation_logs_idempotency_*`). |
| `channel_configs` | New/updated rows require valid non-null `ownerId` and immutable ownership (`trg_channel_configs_owner_guard_*`). |
| `legacy_quarantine` | Any non-null `ownerId` must reference an existing `owner_workspaces.ownerId`, and `ownerId` is immutable once set (`trg_legacy_quarantine_owner_*`). |

## Historical-data safety

Installing triggers does not rewrite, delete, or silently repair existing rows. Historical ambiguous rows with `ownerId = NULL` or duplicate historical keys remain preserved untouched on disk while remaining hidden from owner-scoped repository queries. New invalid writes are rejected.

The migration system remains non-destructive. No destructive fallback, database reset, or schema rebuild is introduced by this guard layer.

## Verification

`DatabaseScopeInvariantTest` and `DatabaseMigrationAndIntegrityTest` cover cross-owner isolation, owner immutability, append-only ledger/audit/log preservation, currency enforcement, owner-scoped idempotency, blank key rejection, and repeated database opens, alongside `PRAGMA foreign_key_check` and `PRAGMA integrity_check`.

## Important boundary

These triggers protect writes at the SQLite layer; repository authorization and owner-filtered flows remain required. They do not replace UI/session checks, audit-actor authorization, or the review of broad DAO update queries. Any new DAO, migration, import/restore path, or raw SQL writer must preserve these invariants and be covered by regression tests.
