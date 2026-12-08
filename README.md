# BizChefs One

**Package / Application ID:** `com.bizchefs.one`  
**Tagline:** *Your AI. Your Phone. Your Entire World.*  
**Platform:** Native Android (`minSdk 24` · `targetSdk 36` · Kotlin · Jetpack Compose · Material 3 · Room SQLite)

BizChefs One is a local-first, single-owner personal and multi-business AI operating system built for zero-budget personal deployment on Android, with optional free-tier Supabase cloud AI and sync.

---

## Core Architecture

- **Encrypted Owner Vault:** PBKDF2-HMAC-SHA256 + hardware-backed `AndroidKeyStore` AES-256-GCM sealing (`VaultPreferences`), in-memory unlock state, background lock, inactivity timeout, and persistent reboot-safe brute-force throttling.
- **Multi-Business Isolation & Governance:** Strict owner + per-business tenant isolation (`BizChefsDatabase` v4 with 14 entities, 33 indexes, 42 SQLite triggers, non-destructive migrations `1→2→3→4`). Financial ledger and security audit trails are append-only.
- **Two-Level AI Orchestration:**
  - *Personal AI Operator* (Owner scope across businesses) & scoped *Business AI Employees* (`AgentRole`, granular `AgentPermission`, Owner approval gates).
  - Supports local operator execution out of the box plus optional **Free-Tier Supabase Edge Function (`gemini-2.5-flash`)** via `HybridAiRepository` with daily free-tier cap protection (`50/day`) and zero-trust local permission verification.
- **Encrypted Backup & Recovery (`.bco`):** Storage Access Framework (`CreateDocument`/`OpenDocument`) portable `BCO_ENC1` archives (PBKDF2 210k + AES-256-GCM with AAD over header metadata) supporting both active-workspace restore and clean-install restore with destination-device PIN re-binding.
- **Telegram Bot API & Native Communication Handoffs:** Sealed Bot token storage (`ChannelSecretStore`), real HTTPS `/getMe`, `/sendMessage`, `/getUpdates` transport (`TelegramBotClient`), Unified Communication Inbox (`UnifiedInboxStore`), and honest `PREPARED` native app handoffs for WhatsApp, SMS, Phone, and Email.
- **Offline-First Cloud Sync Outbox:** Owner-scoped encrypted outbox queue (`CloudSyncCoordinator`) with idempotency keys and non-overwriting `INSERT_ONLY` protection for financial records and audit logs, paired with ready-to-deploy Supabase RLS SQL migrations.
- **Full Light / Dark Theme & Bilingual English / Arabic RTL:** Complete RTL layout directionality and `<plurals>` Arabic grammar support.

---

## Repository Highlights

| Area | Path |
|---|---|
| Android App | `/app/src/main/java/com/example/` |
| Room v4 Schema & Contract | `/app/schemas/`, `/docs/ROOM_V4_MIGRATION_CONTRACT.md` |
| Encrypted Backup Engine & UI | `/app/src/main/java/com/example/data/backup/`, `BackupScreen.kt` |
| Hybrid Edge AI & Supabase Artifacts | `EdgeAiBackend.kt`, `/supabase/migrations/001_bizchefs_one_schema.sql`, `/supabase/functions/gemini-assistant/index.ts` |
| Telegram Bot API & Unified Inbox | `TelegramBotClient.kt`, `ChannelSecretStore.kt`, `UnifiedInboxStore.kt` |
| Offline-First Sync Outbox | `CloudSyncCoordinator.kt` |
| Permanent Signed Release CI & Keystore Script | `/.github/workflows/release-apk.yml`, `/scripts/generate_release_keystore.sh` |
| Mobile Deployment & Security Docs | `/docs/DEPLOYMENT_AND_SIGNING.md`, `/docs/SECURITY_ARCHITECTURE.md` |

---

## Verification & Building

```bash
python3 scripts/generate_fresh_install_v4.py
gradle :app:assembleDebug :app:testDebugUnitTest :app:lintDebug --console=plain
```

> **Note on External Accounts:** Live Supabase Cloud AI/Sync, Telegram Bot API calls, and signed Release APK workflows require owner-provisioned credentials in-app (for Telegram/Supabase) or in GitHub Actions Secrets (`RELEASE_KEYSTORE_BASE64`, `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_PASSWORD`).
