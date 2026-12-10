# BizChefs One

**Package / Application ID:** `com.bizchefs.one`  
**Tagline:** *Your AI. Your Phone. Your Entire World.*  
**Platform:** Native Android (`minSdk 24` · `targetSdk 36` · Kotlin 2.5.0 · Jetpack Compose · Material 3 · Room 2.8.5 · WorkManager 2.12.0)

BizChefs One is an offline-first, single-owner personal and multi-business AI operating system built for $0 deployment on an Android phone, backed locally by Room SQLite v4 + `AndroidKeyStore`, with optional Supabase free-tier Auth, Gemini 3.5 Flash-Lite Edge AI, bidirectional sync, private `.bco` cloud backups, and Telegram webhook/dispatch Edge Functions.

---

## Core Architecture

- **Encrypted Owner Vault:** PBKDF2-HMAC-SHA256 (120k) + hardware-backed `AndroidKeyStore` AES-256-GCM sealing (`VaultPreferences`), in-memory unlock state, background lock, inactivity timeout, and reboot-safe brute-force throttling.
- **Supabase Auth Session & Automatic Refresh:** `SupabaseAuthClient` supports email/password sign-up, sign-in, encrypted refresh-token persistence, mutex-serialized automatic JWT rotation within 90s of expiry, and fail-closed revocation lockout.
- **Multi-Business Isolation & Governance:** Strict owner + per-business tenant isolation (`BizChefsDatabase` v4 with 14 entities, 33 indexes, 42 SQLite triggers, verified non-destructive migrations `1→2→3→4`). Financial ledger (`financial_records`) and audit trails (`audit_events`) are append-only.
- **Two-Level AI Orchestration with Native Function Calling:**
  - *Personal AI Operator* (Owner scope) & scoped *Business AI Employees* (`AgentRole`, granular `AgentPermission`, Owner approval gates).
  - `/supabase/functions/gemini-assistant/index.ts` uses free-tier `gemini-3.5-flash-lite` native Gemini `tools`/`functionDeclarations` (`create_task`, `summarize_business`, `list_approvals`) + Postgres RPC quota enforcement (`consume_ai_daily_quota`). Never embeds `GEMINI_API_KEY` in the APK.
- **Bidirectional Offline-First Sync + WorkManager:** `CloudSyncCoordinator` pushes schema-aligned, topologically ordered parent-before-child mutations (auto-refreshing expired JWTs and retrying once on HTTP 401), pulls remote owner updates with offset pagination across all 11 synced tables inside a verified Room transaction, preserves unpushed local edits & append-only ledger/audit/automation-log rows, and runs automatically via `SyncWorker` (`WorkManager 2.12.0` one-time + 6h periodic sync).
- **Portable Encrypted Backups (`.bco`) & Cloud Vault:** SAF `BCO_ENC1` archives (PBKDF2 210k + AES-256-GCM + GCM AAD) work independently of device Keystore keys, plus `CloudBackupStorageClient` uploads/downloads **only** client-encrypted `.bco` blobs to private owner-scoped `encrypted-backups/<uid>/` storage.
- **Hardened Telegram Webhook & Dispatch:** Supports server-side `TELEGRAM_BOT_TOKEN` via `telegram-webhook` (constant-time `X-Telegram-Bot-Api-Secret-Token` validation against `TELEGRAM_OWNER_UID`, `authorized_telegram_chats` allowlist, duplicate update/message protection) + authenticated `telegram-dispatch`, alongside hardware-sealed direct Bot API mode with local chat allowlist filtering.

## Gemini Free-Tier Privacy

Cloud AI is optional. When enabled, the assistant prompt and configured context are sent to Gemini 3.5 Flash-Lite through the server-side Supabase Edge Function. Google's Gemini API pricing page states that Free-Tier content may be used to improve Google products. Do not send confidential business data, personal or customer records, financial details, passwords, or secrets through Cloud AI. The Settings screen displays this warning in English and Arabic before the endpoint configuration fields. The API key remains server-side and is sent in the `x-goog-api-key` header, not embedded in the APK or URL.

---

## Repository Map

| Area | Path |
|---|---|
| Android App & DI Container | `/app/src/main/java/com/example/`, `AppContainer.kt`, `MainViewModel.kt` |
| Room v4 Schema & Migrations | `/app/schemas/`, `/docs/ROOM_V4_MIGRATION_CONTRACT.md` |
| Supabase Auth, Bidirectional Sync & Worker | `SupabaseAuthClient.kt`, `CloudSyncCoordinator.kt`, `SyncWorker.kt` |
| Portable Backup & Cloud `.bco` Storage | `EncryptedBackupManager.kt`, `CloudBackupStorageClient.kt`, `BackupScreen.kt` |
| Gemini Edge AI & Telegram Clients | `EdgeAiBackend.kt`, `TelegramBotClient.kt`, `ChannelSecretStore.kt`, `UnifiedInboxStore.kt` |
| Supabase SQL Migrations | `/supabase/migrations/001`–`009` (`001_bizchefs_one_schema.sql` .. `009_restrict_backup_objects_to_bco.sql`) |
| Supabase Edge Functions | `/supabase/functions/gemini-assistant/`, `/supabase/functions/telegram-webhook/`, `/supabase/functions/telegram-dispatch/` |
| CI & Permanent Signed Release Workflows | `/.github/workflows/android-ci.yml`, `/.github/workflows/release-apk.yml` |
| Mobile Deployment, Security & Walkthrough | `/docs/DEPLOYMENT_AND_SIGNING.md`, `/docs/SECURITY_ARCHITECTURE.md`, `/walkthrough.md` |

---

## Verification Commands

```bash
python3 scripts/generate_fresh_install_v4.py
gradle :app:assembleDebug :app:testDebugUnitTest :app:lintDebug --console=plain
```
