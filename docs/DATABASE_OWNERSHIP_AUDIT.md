# BizChefs One — Database Ownership Audit and v4 Migration Gate

**Audited baseline:** Room v3, 14 entities.

## Executive result

The product remains a single-owner local vault. Main is still on the merged Room v3 baseline. PR #27 contains a partial Room v4 implementation on a feature branch: owner columns, conservative migration, owner-qualified channel storage, repository write attribution, owner-scoped reads, and SQLite ownership guards have been added. The feature branch is not yet release-certified; remaining tests and generated schema/fresh-install artifacts are mandatory. This does not add multi-owner UI or shared workspaces.

Do not add a second owner workspace to an existing vault without a separately designed migration and product-level ownership model.

## Entity ownership inventory

| Table | Current ownership evidence | Finding |
|---|---|---|
| owner_workspaces | ownerId primary key | Root owner anchor |
| businesses | ownerId FK to workspace | Explicit owner scope |
| business_members | businessId FK | Owner inherited from business |
| ai_agents | ownerId FK; optional businessId | Explicit owner scope; business relationship must match owner |
| business_tasks | optional businessId and assignedAgentId | Global unassigned rows have no durable owner key |
| approval_requests | required agentId and optional businessId | Owner derivable from agent only if relationship consistency is enforced |
| financial_records | required businessId FK | Owner inherited from business |
| notifications | optional businessId | Null-business notifications have no durable owner key |
| audit_events | actorId and optional businessId | System actors need explicit attribution policy |
| automation_rules | optional businessId | Global rules have no durable owner key |
| automation_logs | ruleId and optional businessId | Owner derivable from rule only if rule integrity is enforced |
| channel_configs | channelName primary key | Global singleton configuration, not owner-scoped |
| assistant_messages | optional agentId and businessId | Rows with missing/null relations can lose owner attribution |
| legacy_quarantine | source metadata only | No owner key; access assumes single-owner vault |

## Confirmed access-boundary limitations

- Task, approval, financial, notification, audit, automation, conversation, and quarantine flows include broad DAO observation methods; repository-level filtering is part of their access boundary.
- Room v3 notification and automation mutations now require a business owned by the active owner; null-business records cannot be mutated merely because the vault is unlocked (merged PR #26).
- Global tasks with both `businessId IS NULL` and `assignedAgentId IS NULL` cannot be attributed to an owner from the row itself; PR #26 also hides these tasks and prevents their mutation.
- Notifications with `businessId IS NULL` cannot be reliably attributed after a business relation is cleared unless an owner key or immutable origin relation exists.
- Audit rows with system actors require a defined owner-attribution rule; actor strings alone are not a foreign key.
- Channel configurations remain globally keyed in Room v3. PR #26 disables their repository reads and writes until an owner-scoped v4 table is installed; the v4 migration must preserve the legacy row without assigning it to an owner.

## Safe v4 design requirements — implementation contract

The detailed migration and verification contract is maintained in [`ROOM_V4_MIGRATION_CONTRACT.md`](ROOM_V4_MIGRATION_CONTRACT.md). PR #27 implements part of it on the feature branch; it must remain unmerged until every release gate is verified.



A v4 migration must not guess the owner of an ambiguous historical row. Before implementation:

1. Preserve the product contract: one active owner per local vault. Do not introduce multi-owner workspace UX or imply that the app supports multiple simultaneous owners.
2. Add explicit owner attribution to owner-owned rows anyway, so every record has durable provenance and repository/DAO access checks do not infer ownership from a nullable businessId. Enforce ownerId against referenced business, agent, rule, or approval with composite relationships or equivalent SQLite triggers.
3. Define separate ownership semantics for channel configuration and migration quarantine.
4. Derive ownership only from authoritative, internally consistent parent rows. For ambiguous/missing parents, preserve the complete original payload and place the row in a quarantine/review state; never assign it to the currently unlocked owner by default.
5. Preserve primary keys, timestamps, statuses, payload hashes, idempotency keys, and financial minor-unit values. Never rewrite ledger history merely to fit a new enum.
6. Add owner-scoped indexes and database-level relationship/immutability guards.
7. Test v1→v4, v2→v4, v3→v4, fresh v4 creation, repeated opens, interrupted migration rollback, foreign_key_check, and integrity_check.
8. Generate the v4 Room schema using KSP; never hand-edit generated schema JSON or identity hash.
9. Add cross-owner tests for every DAO read, insert, update, and delete path, including null/global records, conversations, audit attribution, automation idempotency, and notifications.
10. Require PR review and green JVM + emulator/instrumented checks. Do not merge if a historical row is silently dropped, reassigned, or reinterpreted.

## Post-v3 containment status (PR #26, merged)

The following Room v3 fail-closed mitigations are now in `main`:

- Null-business notifications are hidden and cannot be marked read through the owner-scoped mutation.
- Null-business automation rules and logs are hidden; owner-level rules are not executable or mutable through owner-scoped rule operations.
- Personal tasks with no business are visible/mutable only when assigned to an agent explicitly owned by the active owner. Unassigned global tasks remain inaccessible.
- Audit events with unrecognized/system-migration actors are no longer exposed as owner-level history.
- Channel configuration reads and writes are disabled because v3 uses a global `channelName` primary key.
- Cross-owner approval action-ID reuse is rejected after checking the existing approval's agent owner and exact business scope.
- Automation idempotency reuse requires a verifiable business owned by the active owner.

These are containment controls, not a replacement for explicit persisted owner attribution. Legacy records remain stored; no production data was deleted or rewritten by PR #26. Channel configuration and other unowned legacy features remain unavailable pending v4.

## Current migration contract

- `main` remains on Room v3 until PR #27 is complete and merged.
- PR #27 feature branch is Room v4 and remains work in progress.
- Supported migrations are v1→v2→v3 and v2→v3.
- Destructive migration fallback is forbidden.
- Existing v3 database data is not modified by this audit.
- The generated snapshot `app/schemas/com.example.data.local.BizChefsDatabase/3.json` remains authoritative.
- A final fresh-install schema must be regenerated only after the target schema version and migrations are settled.

## Ledger compatibility finding

The v2→v3 migration test fixture contains a historical `INCOME` ledger value. The previous domain mapper treated any unrecognized value as `REVENUE`, which could mislabel historical data. The accompanying code change introduces explicit legacy-only domain values for `INCOME` and unknown historical values. It does not rewrite stored rows and must not be used for new entries.


## Additional quarantine-attribution warning and mitigation

The active PIN vault stores one configured owner identity, but the legacy migration can retain owner workspace rows from older data. The Room schema itself does not enforce that only one `owner_workspaces` row exists. The `legacy_quarantine` table has no ownerId, and its raw payload may contain data originating from another historical owner.

**Mitigation applied after this audit:** `BizChefsRepository.legacyQuarantineFlow` now fails closed and emits an empty list. It no longer calls the unscoped `observeAll()` query after unlock. Existing quarantine rows and payloads remain untouched. The records are intentionally unavailable in the current UI/API until a reviewed migration provides authoritative ownership attribution; ambiguous rows must remain unassigned.

This mitigation closes the direct repository-flow exposure, but it does not certify multi-owner isolation for the rest of the database. The other null/global record limitations above remain subject to the v4 design gate. Do not delete or rewrite quarantine rows as a workaround.
