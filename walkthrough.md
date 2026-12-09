# BizChefs One — Security & Verification Walkthrough

# Security Summary

- **Supabase Auth & Session Lifecycle:** Implemented real GoTrue email/password auth, hardware AES-GCM sealed refresh token storage, mutex-serialized automatic JWT rotation (`SupabaseAuthClient`), and fail-closed revocation clearing tokens on HTTP 400/401/403.
- **PostgreSQL & RLS Tenant Isolation:** Hardened `001_bizchefs_one_schema.sql` and `002_hardening_sync_and_telegram.sql` with owner-only RLS policies, cross-table parent ownership validation triggers, immutable `owner_id` checks, append-only ledger/audit triggers, `.bco`-restricted Storage policies, and atomic daily quota RPC (`consume_ai_daily_quota`).
- **Gemini Edge AI Function Calling:** Upgraded `gemini-assistant` Edge Function to native Gemini `tools`/`functionDeclarations` strictly pinned to `gemini-2.5-flash` (zero paid fallback, `no-store` cache headers, server-only `GEMINI_API_KEY`), verified locally by `HybridAiRepository` against agent status, company isolation, permissions, and owner approval gates.
- **Bidirectional Offline-First Sync:** Upgraded `CloudSyncCoordinator` + added WorkManager `SyncWorker` (`2.12.0`) with topological parent-before-child push ordering, JWT auto-refresh retry on 401, transactional inbound pull protecting unpushed local edits and append-only ledger/audit history, and SQLite FK/integrity verification.
- **Portable Encrypted Backups (`.bco`):** Preserved passphrase-derived `BCO_ENC1` archives (independent of device Keystore keys), fixed `owner_workspaces` timestamp fallback on restore, added `CloudBackupStorageClient` validating `BCO_ENC1` ciphertext headers prior to uploading to private `encrypted-backups/<uid>/` storage, and guarded SAF launchers when no activity result registry is present.
- **Telegram Webhook & Edge Dispatch Hardening:** Added `telegram-webhook` (constant-time secret token check, `authorized_telegram_chats` allowlist, `(owner_id, update_id)` & `(owner_id, chat_id, message_id)` deduplication), `telegram-dispatch` (off-device `TELEGRAM_BOT_TOKEN`), and client-side chat allowlist & duplicate filtering (`TelegramBotClient.filterAuthorizedUpdates`).
- **Release Signing Guard:** Updated `release-apk.yml` to verify `apksigner` certificates are never debug or ephemeral `CN=CI Only` keys.

## PoC Verification

- **Supabase Auth & Bidirectional Sync PoC (`SupabaseAuthAndSyncTest`):**
  - Verifies email/password sign-in/sign-up, automatic token rotation when nearing expiry, concurrent mutex single-refresh behavior, fail-closed revocation on HTTP 401 refresh error, parent-before-child push ordering (`businesses` -> `business_tasks` -> `financial_records`), JWT 401 retry recovery, and bidirectional pull protecting local `PENDING` edits & append-only financial/audit rows.
- **Telegram Security PoC (`TelegramSecurityTest`):**
  - Verifies unauthorized/spoofed `chat_id` messages are rejected, duplicate `update_id` and `(chat_id, message_id)` replays are dropped, and Edge Dispatch mode executes `/getMe`, `/sendMessage`, and inbox sync via Supabase JWT without any Bot token on the device.
- **Gemini Edge AI Function Calling & JWT Refresh PoC (`EdgeAiRepositoryTest`):**
  - Verifies `args`-nested Gemini tool call payloads trigger local permission + company isolation + approval queue checks, rejects non-HTTPS URLs, handles HTTP 429 quota limits cleanly, and recovers cleanly from expired JWT HTTP 401 via `SupabaseAuthClient.refreshSession()`.
- **Encrypted Cloud Backup Portability PoC (`EncryptedBackupManagerTest`):**
  - Verifies cross-device `BCO_ENC1` export/verify/restore without shared Keystore keys, tampering rejection, and `CloudBackupStorageClient` blocking plaintext uploads while verifying `BCO_ENC1` headers on upload & download.
- **Room v4 Schema & Non-Destructive Migrations (`SchemaAndMigrationTest`, `MigrationVerificationTest`, `SecurityHardeningTest`, `ReleaseHardeningTest`):**
  - Executed `python3 scripts/generate_fresh_install_v4.py` and full JVM/Robolectric test suite + Android Lint (`gradle :app:assembleDebug :app:testDebugUnitTest :app:lintDebug --console=plain`).
