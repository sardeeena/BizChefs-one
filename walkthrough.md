# BizChefs One — Security & Verification Walkthrough

# Security Summary

- **Supabase Auth & Session Lifecycle:** GoTrue email/password authentication, hardware AES-GCM sealed refresh token storage, mutex-serialized automatic JWT rotation (`SupabaseAuthClient`), and fail-closed revocation clearing tokens on HTTP 400/401/403.
- **PostgreSQL, RLS & Invoker Quota Hardening:** Hardened Supabase SQL migrations `001` through `004`:
  - `001_bizchefs_one_schema.sql` & `002_hardening_sync_and_telegram.sql`: owner-only RLS policies, cross-table parent ownership validation triggers, immutable `owner_id` checks, append-only ledger/audit triggers, and `.bco`-restricted Storage policies.
  - `003_security_performance_hardening.sql`: pins `SET search_path = public, pg_temp` on trigger functions (`prevent_append_only_mutation`, `enforce_owner_and_business_integrity`), adds `automation_logs` rule-scope checks and missing ownership triggers (`automation_rules`, `automation_logs`, `notifications`, `channel_configs`), creates FK/query indexes, revokes `anon`/`PUBLIC` privileges, and upgrades all 14 RLS policies + `storage.objects` policies to initPlan `(select auth.uid())` + `TO authenticated`.
  - `004_quota_rpc_invoker_hardening.sql`: converts `consume_ai_daily_quota(integer)` to `SECURITY INVOKER` with `SET search_path = public, pg_temp`, grants scoped `SELECT, INSERT, UPDATE` (no `DELETE`) on `ai_daily_usage` to `authenticated` under RLS, and adds `enforce_ai_daily_usage_monotonic()` `BEFORE INSERT OR UPDATE` trigger blocking non-UTC date spoofing or quota count resets via REST.
- **Edge AI & Telegram Webhook/Dispatch Contracts:**
  - `gemini-assistant`: native Gemini `3.5-flash-lite` tool calling (`no-store` cache headers, server-only `GEMINI_API_KEY`) with `sanitizeNullableId` enforcement on nullable `scopeBusinessId` prior to `audit_events` writes.
  - `telegram-dispatch`: off-device `TELEGRAM_BOT_TOKEN` with `parseTelegramJson()` safe non-JSON 502 error handling and `Cache-Control: no-store`.
  - `telegram-webhook`: constant-time `X-Telegram-Bot-Api-Secret-Token` validation against `TELEGRAM_OWNER_UID`, `Number.isSafeInteger` checks on `update_id` / `message_id`, `authorized_telegram_chats` allowlist enforcement, replay deduplication, and `Cache-Control: no-store`.
- **Bidirectional Schema-Aligned Sync & Periodic WorkManager:** Aligned all `MainViewModel` and `AssistantViewModel` outbox payloads to `001_bizchefs_one_schema.sql` (`trigger`/`action`, `outcome`/`attempt_count`/`succeeded`/`timestamp`, `body`, `agent_name`/`expires_at`, canonical `channel_${ownerId}_${channel}` with `channel_name`/`connected`, `authorized_telegram_chats`, and spawned tasks/approvals/notifications). Expanded `CloudSyncCoordinator` pull to paginate (`limit=500`, deterministic `TABLE_ORDER_CLAUSE`, up to 20 pages) across all 11 synced tables while protecting unpushed local edits, `UNIQUE(ownerId, channelName)`, owner-scoped idempotency keys, and SQLite FK/integrity checks; added 6-hour network-constrained `SyncScheduler.schedulePeriodic` + `cancelPeriodic`.
- **UI Diagnostics & Copy Accuracy:** Removed stale Firebase references from English/Arabic resources and `AiOrchestrator`, and wired `SupportScreen` diagnostics to dynamically reflect Supabase Auth / Sync / Edge AI status (`SUPABASE LINKED` vs `LOCAL MODE`).
- **Release Signing & Room v4 Preservation:** Preserved Room v4 schema version `4` and identity hash `c7a5e62b95967b5c0ac4da2f40833a81`, permanent release signing verification in `release-apk.yml`, and `BCO_ENC1` encrypted cloud backup verification.

## PoC Verification

- **Outbox Schema Contract, 11-Table Paginated Pull, Periodic Worker & Diagnostics PoC (`CloudContractAndSyncHardeningTest`):**
  - Verifies outbound JSON payloads from `MainViewModel` across `businesses`, `business_members`, `ai_agents`, `business_tasks`, `financial_records`, `automation_rules`, `automation_logs`, `channel_configs`, `notifications`, `approval_requests`, and `authorized_telegram_chats` strictly match `001_bizchefs_one_schema.sql` columns with zero `ownerId`/`owner_id` leaks.
  - Verifies paginated pull beyond 500 rows (`offset=0` + `offset=500`) across all 11 tables with SQLite integrity checks and `(ownerId, channelName)` deduplication.
  - Verifies `WorkManager` periodic sync scheduling/cancellation and `SupportScreen` linked cloud diagnostics + zero stale Firebase strings.
- **Supabase Auth & Bidirectional Sync PoC (`SupabaseAuthAndSyncTest`):**
  - Verifies email/password sign-in/sign-up, automatic token rotation when nearing expiry, fail-closed revocation on HTTP 401 refresh error, parent-before-child push ordering, JWT 401 retry recovery, and bidirectional pull protecting local `PENDING` edits & append-only financial/audit rows.
- **Telegram Security PoC (`TelegramSecurityTest`):**
  - Verifies unauthorized/spoofed `chat_id` messages are rejected, duplicate `update_id` and `(chat_id, message_id)` replays are dropped, and Edge Dispatch mode executes `/getMe`, `/sendMessage`, and inbox sync via Supabase JWT without any Bot token on the device.
- **Gemini Edge AI Function Calling & JWT Refresh PoC (`EdgeAiRepositoryTest`):**
  - Verifies `args`-nested Gemini tool call payloads trigger local permission + company isolation + approval queue checks, rejects non-HTTPS URLs, handles HTTP 429 quota limits cleanly, and recovers cleanly from expired JWT HTTP 401.
- **Encrypted Cloud Backup & Room v4 Migrations (`EncryptedBackupManagerTest`, `SchemaAndMigrationTest`, `MigrationVerificationTest`, `SecurityHardeningTest`, `ReleaseHardeningTest`):**
  - Executed `python3 scripts/generate_fresh_install_v4.py` and full Android build, unit/Robolectric test suite, and Android Lint (`gradle :app:assembleDebug :app:testDebugUnitTest :app:lintDebug --console=plain`).
