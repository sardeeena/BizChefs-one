# BizChefs One — Security Architecture & Trust Boundaries

## 1. Local Vault vs. Cloud Identity Distinction
- **Local Vault (`VaultPreferences`):** Protects device access with PBKDF2-HMAC-SHA256 (`120,000` iterations, 16-byte CSPRNG salt) + `AndroidKeyStore` AES-256-GCM sealing.
- **Cloud Identity (`SupabaseAuthClient`):** Authenticates optionally against Supabase GoTrue (`/auth/v1/signup`, `/auth/v1/token`) with AES-GCM sealed access/refresh tokens, mutex-serialized auto-refresh within 90s of expiry, and fail-closed session invalidation (`reauthRequired = true`) if HTTP 400/401/403 signals token revocation. Both local vault and cloud mode remain strictly owner-isolated; when no Supabase endpoint is configured, BizChefs One runs 100% offline.

## 2. Owner PIN Protection, Lockout & Session Lifecycle
- Legacy v1 vaults upgrade transparently to `PBKDF2-HMAC-SHA256-v2` while scrubbing legacy keys.
- Unsealing failures fail closed (`UnlockOutcome.VaultIntegrityError`).
- Progressive brute-force lockouts (`15s` -> `900s`) use wall-clock + monotonic `SystemClock.elapsedRealtime()` rebasing across reboots.
- `isUnlocked` lives solely in memory; restarts always boot locked; `MainActivity` locks on background transitions (`onStop`) and `BizChefsApp` enforces configurable inactivity auto-lock (`1m`, `5m`, `15m`).

## 3. Repository Authorization, Room v4 Integrity & Postgres RLS
- `AuthorizationGuard` enforces unlocked session checks, `business.ownerId == session.ownerId` ownership, business-scoped AI isolation, explicit `OWNER`/`OPERATOR` audit provenance, execution-time permission & suspension verification, and `scrubForAudit()` secret redaction.
- Room v4 (`identityHash = c7a5e62b95967b5c0ac4da2f40833a81`) preserves non-destructive `1→2→3→4` migrations, append-only SQLite triggers on `financial_records`, `audit_events`, and `automation_logs`, and quarantine preservation in `legacy_quarantine`.
- Supabase SQL migrations (`001_bizchefs_one_schema.sql`, `002_hardening_sync_and_telegram.sql`) mirror tenant isolation via owner-only RLS policies, cross-table business/agent ownership triggers, immutable `owner_id` guards, append-only triggers blocking updates/deletes on ledger/audit/automation-log rows, and atomic RPC quota accounting (`consume_ai_daily_quota`).

## 4. Bidirectional Sync, Edge AI & Approval Gates
- **Bidirectional Offline Sync (`CloudSyncCoordinator` + `SyncWorker`):** Outbound changes sort in parent-before-child topological order (`businesses` -> `business_members` -> `ai_agents` -> `business_tasks` -> `approval_requests` -> `financial_records` -> ...), strip non-UUID local `ownerId` so Postgres `DEFAULT auth.uid()` stamps canonical identity, automatically refresh expiring JWTs on HTTP 401, and protect append-only tables (`INSERT_ONLY`). Inbound pulls run inside a Room transaction, respect `PENDING`/`FAILED` outbox rows, never overwrite `financial_records` or `audit_events`, and verify `PRAGMA foreign_key_check` & `PRAGMA integrity_check`.
- **Gemini 2.5 Flash Native Function Calling (`gemini-assistant` + `HybridAiRepository`):** Server holds `GEMINI_API_KEY` exclusively; only `gemini-2.5-flash` is permitted (no paid fallback); tool calls (`create_task`, `summarize_business`, `list_approvals`) are validated server-side and again client-side against agent suspension, business isolation, permission sets, and `requireOwnerApproval`.
- **Approval Integrity:** `ApprovalRequestDao.resolveIfPending` and `assistant_messages.actionResolved` use atomic transactional claims with SHA-256 `payloadHash` matching to block replay attacks.

## 5. Portable `.bco` Backups, Cloud Vault, Telegram & Release Hardening
- **Portable `.bco` Backups (`EncryptedBackupManager` + `CloudBackupStorageClient`):** Encrypts logical SQLite snapshots (never Keystore keys/PINs) with PBKDF2 210k + random 256-bit DEK wrapped in AES-256-GCM with header AAD. `CloudBackupStorageClient` validates exact `BCO_ENC1` magic header before upload and after download, storing only ciphertext in `encrypted-backups/<auth.uid()>/<file>.bco`.
- **Telegram (`telegram-webhook`, `telegram-dispatch`, `TelegramBotClient`):** Webhook verifies `X-Telegram-Bot-Api-Secret-Token` with constant-time XOR comparison, restricts chats via `authorized_telegram_chats`, and deduplicates both `update_id` and `(chat_id, message_id)`. Client supports Server Edge Dispatch mode (bot token remains off-device) as well as hardware-sealed direct mode with local chat allowlist & duplicate filtering.
- **Release Pipeline (`release-apk.yml`):** Enforces R8 minification + resource shrinking, permanent keystore secrets, `apksigner` non-debug/non-ephemeral verification, 16 KB `zipalign`, and private Draft Release distribution.
