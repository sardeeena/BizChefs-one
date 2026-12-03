# BizChefs One — Security Architecture & Trust Boundaries

## 1. Local Vault vs. Cloud Identity Distinction
BizChefs One currently operates in **Local Vault Mode**. A locally stored PIN protects access to the application on the physical device, **not** server-grade identity authentication across external services. Cloud authentication (e.g., Firebase Auth / OAuth) is not enabled.

## 2. Owner PIN Protection & Keystore Sealing
- **KDF:** `PBKDF2WithHmacSHA256` (`PinKeyDerivator.ALGO_PBKDF2_V2`), `120,000` default iterations, 256-bit output, unique 16-byte `SecureRandom` salt per workspace, constant-time comparison (`MessageDigest.isEqual`), `CharArray` zeroing after use.
- **Backward Compatibility:** Existing v1 vaults (`SHA-256` + salt) verify transparently on unlock and automatically upgrade in-place to `PBKDF2-HMAC-SHA256-v2`.
- **AndroidKeyStore Encryption:** `AndroidKeystoreCryptoBox` seals PBKDF2 verifier JSON, owner email, and brute-force lockout metadata with 256-bit `AES/GCM/NoPadding` (`128`-bit tag, randomized IV) before persistence to `bizchefs_owner_vault`.
- **Throttling & Anti-Restart Brute Force:** After 3 failed attempts, progressive lockouts (`15s`, `30s`, `60s`, `300s`, `900s`) are encrypted and persisted using both wall-clock epoch and `SystemClock.elapsedRealtime()`.
- **Session Lifecycle:** `isUnlocked` is strictly in-memory (`MutableStateFlow(false)`). Process restarts never inherit an unlocked session. `MainActivity` locks on background (`onStop`, configurable) and `BizChefsApp` locks after configurable inactivity (`1m`, `5m`, `15m`).

## 3. Company Isolation & Authorization Guard
- `AuthorizationGuard` enforces:
  - Unlocked owner session check on every repository mutation and data-flow subscription (`emptyList()` emitted while locked).
  - Ownership verification (`business.ownerId == session.ownerId`) and active status verification.
  - Business AI agent boundary (`agent.businessId == targetBusinessId`), stripping `CROSS_BUSINESS_READ` from business-scoped agents.
  - Execution-time re-verification of agent `ACTIVE` status and required `AgentPermission`.
  - Append-only audit trail (`OnConflictStrategy.ABORT`, no delete/update DAO methods) with `scrubForAudit()` redacting sensitive key/value patterns.

## 4. Atomic Approvals & Automation Reliability
- `ApprovalRequestDao.resolveIfPending` performs conditional atomic `UPDATE ... WHERE id = :id AND status = 'PENDING'` inside `db.withTransaction`.
- Approvals verify `actionId` uniqueness, expiration (`expiresAt`), `payloadHash` (`SHA-256`), agent permission/status, and supported executor before state transition.
- Automation rules run behind per-rule `Mutex`, idempotency keys, bounded retries (`maxRetries`), explicit `AutomationOutcome` (`QUEUED`, `EXECUTED`, `FAILED`, `SKIPPED`), and never fabricate external outreach success.
