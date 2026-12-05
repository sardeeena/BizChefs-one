# BizChefs One — Security Architecture & Trust Boundaries

## 1. Local Vault vs. Cloud Identity Distinction
- BizChefs One currently operates strictly in **Local Vault Mode** (`VaultPreferences`).
- A locally stored PIN protects access to the workspace on the physical device; it is **not** server-grade multi-user authentication or remote identity federation. Cloud identity (e.g., OAuth2 / Firebase Auth) is not configured in this build.
- Because the app is single-device local-first, a local attacker with full root access to device storage who defeats the Android Keystore or manipulates SQLite could inspect or modify local tables; runtime controls mitigate logic bypasses and detect payload tampering at execution time.

## 2. Owner PIN Protection & Keystore Sealing
- **KDF:** `PBKDF2WithHmacSHA256` (`PinKeyDerivator.ALGO_PBKDF2_V2`), `120,000` default iterations, 256-bit derived key, unique 16-byte `SecureRandom` salt per owner workspace, constant-time comparison (`MessageDigest.isEqual`), and `CharArray` zeroing in `finally` blocks.
- **Backward Compatibility:** Legacy v1 vaults (`SHA-256` + salt) verify transparently on valid unlock and immediately upgrade in-place to `PBKDF2-HMAC-SHA256-v2` while scrubbing plaintext legacy keys.
- **AndroidKeyStore Encryption:** `AndroidKeystoreCryptoBox` encrypts the PBKDF2 verifier JSON, owner email, and brute-force lockout metadata using `AES/GCM/NoPadding` (256-bit non-exportable hardware-backed key where supported, 128-bit authentication tag, randomized IV).
- **Fail-Closed Vault Integrity:** If stored `pin_verifier_sealed` or `lockout_sealed` ciphertext fails Keystore unsealing or strict JSON parsing (`LockoutState.fromJsonOrNull`), `VaultPreferences.unlockWithPin` fails closed with `UnlockOutcome.VaultIntegrityError` instead of resetting lockout penalties or accepting fallback access.
- **Brute-Force Throttling:** After 3 invalid attempts, progressive lockouts (`15s`, `30s`, `60s`, `300s`, `900s`) are encrypted and persisted in `bizchefs_owner_vault` using both wall-clock epoch and monotonic `SystemClock.elapsedRealtime()`. Lockouts survive process restarts; if a device reboot resets monotonic time during an active penalty, the full remaining penalty is conservatively rebased to the new boot so a wall-clock jump cannot bypass it.
- **In-Memory Session Lifecycle:** `isUnlocked` lives solely in memory (`MutableStateFlow(false)`). App restarts always boot locked; `MainActivity` locks on background transitions (`onStop`, respecting one-shot system intent handoff suppression), and `BizChefsApp` locks after inactivity timeout (`1m`, `5m`, `15m`).

## 3. Repository Authorization, Flow Gating & Company Isolation
- `AuthorizationGuard` enforces:
  - Unlocked owner session check on every repository write and flow (`emptyList()` emitted across all workspace flows when locked).
  - Tenant ownership (`business.ownerId == session.ownerId`) and active status verification (`allowInactive = false` on new writes; deactivated businesses retain preserved ledger and audit history accessible to their owner).
  - Business AI agent boundary (`agent.businessId == targetBusinessId`), stripping `CROSS_BUSINESS_READ` from business-scoped agents and scoping `approvalsFlow`, `tasksFlow`, `auditEventsFlow`, and `observeConversation` against owned businesses and owned agents.
  - Explicit actor-role audit provenance (`UserRole.OPERATOR` when `actorId` is an agent, `UserRole.OWNER` when `actorId` matches the unlocked owner) enforced in both repository writes and Room `trg_audit_events_owner_guard_insert` triggers.
  - Execution-time re-verification of agent `ACTIVE` status, business active status, and required `AgentPermission`.
  - Append-only audit trail (`AuditEventDao` with `OnConflictStrategy.ABORT`, no update/delete methods) and `scrubForAudit()` redacting PIN, token, password, and verifier patterns.

## 4. Approval Integrity, Assistant Action Verification, Comms Sanitization & Release Hardening
- **Atomic State Transition:** `ApprovalRequestDao.resolveIfPending` executes `UPDATE approval_requests SET ... WHERE id = :id AND status = 'PENDING'` inside `db.withTransaction`.
- **Anti-Tamper & Legacy Blocking:** Approvals validate `actionId` uniqueness, expiration (`expiresAt`), non-blank SHA-256 `payloadHash`, active agent permissions, and supported local executor before transition. Migrated v1 `PENDING` approvals (`legacy_act_*` / `legacy_unhashed_*`) are marked `EXPIRED` during `MIGRATION_1_2` with a `LEGACY_PENDING_APPROVAL_EXPIRED` audit entry and are permanently rejected by `resolveApproval`.
- **Assistant Prepared Tool Integrity:** `executePreparedAssistantAction` and `declinePreparedAssistantAction` load the authoritative `assistant_messages` row from Room, reject missing `actionId`/`payloadHash` or caller/DB payload mismatches, and atomically claim `actionResolved = 0 -> 1` inside a database transaction.
- **Migration Data Preservation:** `MIGRATION_1_2` / `MIGRATION_2_3` / `MIGRATION_3_4` never toggle `PRAGMA foreign_keys` inside transactions, validate `PRAGMA foreign_key_check` + `PRAGMA integrity_check`, quarantine unrepairable orphan rows and ownership conflicts verbatim in `legacy_quarantine`, and preserve unattributable legacy records with `ownerId = NULL` (hidden from owner queries).
- **Automation Reliability:** Rules serialize behind per-rule `Mutex`, enforce non-blank owner-scoped `idempotencyKey` uniqueness using owner-scoped hashed `actionId` keys and `org.json.JSONObject` payloads, support bounded `maxRetries` atomically with `lastRunAt` and `AutomationLog` persistence, and record honest `FAILED` outcomes for unimplemented external transports.
- **External Communication Handoff Sanitization:** `CommunicationRegistry` constructs handoff intents via `Uri.fromParts(...)` and `Uri.Builder.appendQueryParameter(...)`, strips `\r`, `\n`, control characters, `?`, `&`, and `#` from phone/handle/subject segments, and verifies `PackageManager` resolvability against `AndroidManifest.xml` `<queries>` declarations.
- **Release Hardening:** `buildTypes.release` enables `isMinifyEnabled = true` and `isShrinkResources = true` backed by explicit R8 rules for Room, ViewModels, Kotlin Serialization, DataStore, and crypto/domain models.
