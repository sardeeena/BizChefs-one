# BizChefs One — Zero-Budget Mobile Deployment & Signing Guide

This guide explains how to manage, sign, distribute, and back up **BizChefs One (`com.bizchefs.one`)** strictly from an **Android phone** at **$0 cost** using GitHub Mobile + GitHub Actions.

---

## 1. Permanent Upload Keystore Creation (Never Use Ephemeral Release Keys)

Once an Android release APK is signed with a certificate, Android requires the **same signing key** for every future update (or reinstall fails without wiping app data).

Using **Termux** or **Google Cloud Shell** (free browser terminal on Android):

```bash
chmod +x scripts/generate_release_keystore.sh
./scripts/generate_release_keystore.sh
```

This creates:
1. `keystore-out/my-upload-key.jks` — 4096-bit RSA upload keystore (`alias=upload`, `validity=10000` days)
2. `keystore-out/my-upload-key.jks.enc` — AES-256-CBC PBKDF2 offline encrypted recovery backup
3. `keystore-out/RELEASE_KEYSTORE_BASE64.txt` — Base64 string for GitHub Actions secret

Store `keystore-out/my-upload-key.jks.enc` in two independent locations (e.g., encrypted USB/Drive + Password Manager), and save the keystore password + backup passphrase in your Password Manager. Delete `keystore-out/my-upload-key.jks` and `keystore-out/RELEASE_KEYSTORE_BASE64.txt` from temporary shell storage after uploading secrets.

---

## 2. GitHub Repository Secrets & Mobile Release Workflow

On your Android phone (GitHub web/mobile -> **Repository -> Settings -> Secrets and variables -> Actions**), add:

| Secret Name | Value |
|---|---|
| `RELEASE_KEYSTORE_BASE64` | Contents of `keystore-out/RELEASE_KEYSTORE_BASE64.txt` |
| `RELEASE_KEYSTORE_PASSWORD` | Keystore password chosen during script |
| `RELEASE_KEY_PASSWORD` | Key password chosen during script |

### Triggering a Signed Release from Android Phone
1. Open the GitHub repository -> **Actions** -> **BizChefs One Signed Release APK**.
2. Tap **Run workflow**.
3. Enter the initial tag `v1.0.0` (the workflow default). For every later release, increment `versionCode`, update `versionName`, and use the matching `vX.Y.Z` tag. and leave **Attach APK to a non-public Draft GitHub Release** checked.
4. The workflow (`/.github/workflows/release-apk.yml`) enforces:
   - Fails fast if any of the 3 permanent signing secrets are missing.
   - Runs `./gradlew` equivalent (`gradle :app:testDebugUnitTest :app:lintDebug`).
   - Builds R8-minified APK + AAB (`:app:assembleRelease :app:bundleRelease`).
   - Verifies signing cert (`apksigner verify`), 16 KB alignment (`zipalign -c -P 16 -v 4`), SHA-256 checksums (`SHA256SUMS.txt`), and cert fingerprint (`release-metadata.json`).
   - Does **not** upload production-signed files as general Actions artifacts. It attaches the APK, AAB, ProGuard mapping, checksums, and release metadata to a **Draft Release** (`draft: true`, not publicly published; visible only to repository users with write access). The checksum manifest covers every attached file except itself.

---

## 3. First Owner-Signed Installation — Protect Existing Local Data

The permanent upload key is different from Android's development/debug signing key. Android will reject an APK update when the installed app has a different signing certificate.

Before replacing any existing development/debug installation:

1. Open BizChefs One and export a fresh encrypted `.bco` backup.
2. Verify that the backup file exists and keep its passphrase separately in a password manager.
3. Copy the backup to a safe location outside the app's private storage.
4. Only after verifying the backup, uninstall the old development/debug build if Android refuses the signed APK as an update.
5. Install the permanent owner-signed APK and restore the `.bco` backup.

**Never uninstall the existing app before verifying the backup.** Uninstalling can erase the local Room database and app-private files.

---

## 4. GitHub Mobile Pull Request & Merge Workflow

- Feature branches -> Pull Request -> `android-ci.yml` verifies Room v4 schema contract, unit tests, and Android Lint.
- Use GitHub Mobile or web browser to review diffs, verify green CI checks, squash & merge, and run `release-apk.yml` to attach the signed APK to a non-public Draft Release; only repository users with write access can view and download it.

---

## 5. Free-Tier Cloud Auth, AI, Sync, Backups & Telegram (Optional Supabase Free)

BizChefs One operates **100% locally at $0** out of the box. To optionally activate live cloud features across devices:

1. Create a **new, dedicated** free Supabase project (never reuse production databases from Awesome Adventure Tours or KemetSpirit).
2. Apply the versioned migrations in order: `001_bizchefs_one_schema.sql` through `009_restrict_backup_objects_to_bco.sql`. The live BizChefs One project has migrations 001–009 recorded. Migrations 005–009 reconcile owner/business integrity triggers, explicitly scope legacy RLS policies to `authenticated`, cap the invoker-rights daily quota at 50 requests, tighten least-privilege grants for append-only and Telegram deduplication tables, and restrict all encrypted-backup object operations to owner-scoped `.bco` files. Never edit or re-run an already-applied migration; use a new forward-only migration for later changes.
3. Configure server-only secrets & deploy the 3 Edge Functions (`verify_jwt = true` for `gemini-assistant` and `telegram-dispatch`; `verify_jwt = false` for `telegram-webhook`, which verifies `X-Telegram-Bot-Api-Secret-Token` in constant time):
   ```bash
   supabase secrets set \
     GEMINI_API_KEY=<YOUR_AI_STUDIO_KEY> \
     TELEGRAM_BOT_TOKEN=<OPTIONAL_BOTFATHER_TOKEN> \
     TELEGRAM_WEBHOOK_SECRET=<RANDOM_32_CHAR_SECRET> \
     TELEGRAM_OWNER_UID=<YOUR_SUPABASE_USER_UUID>

   supabase functions deploy gemini-assistant
   supabase functions deploy telegram-dispatch
   supabase functions deploy telegram-webhook --no-verify-jwt
   ```
4. Register Telegram Webhook (so inbound messages reach `telegram-webhook` with constant-time secret verification):
   ```bash
   curl -X POST "https://api.telegram.org/bot<BOT_TOKEN>/setWebhook" \
     -H "Content-Type: application/json" \
     -d '{"url":"https://<PROJECT>.supabase.co/functions/v1/telegram-webhook","secret_token":"<TELEGRAM_WEBHOOK_SECRET>"}'
   ```
   And insert your personal Telegram `chat_id` into `authorized_telegram_chats` for your `owner_id`.
5. Inside BizChefs One **Settings**, **Backup**, and **Communications**:
   - **Supabase Cloud Account (Settings):** Enter Supabase URL, Anon Key, Email & Password to create/sign in. Access tokens rotate automatically via `refresh_token` and power **Bidirectional Sync** (`SyncWorker`), **Cloud AI**, **Cloud `.bco` Backup Vault**, and **Server Edge Telegram**.
   - **Cloud AI Backend (Settings):** Enter `https://<project>.supabase.co/functions/v1/gemini-assistant` (Bearer JWT fills automatically from your Supabase Auth session; daily free cap protects `50/day`).
   - **Communications -> Telegram:** Toggle **Use Server Edge Dispatch** with `https://<project>.supabase.co/functions/v1/telegram-dispatch` and enter your comma-separated **Authorized Chat IDs** so your Bot Token stays completely off the phone.
   - **Encrypted Backup (`.bco`):** Export locally via SAF or upload client-encrypted `BCO_ENC1` archives to `encrypted-backups` for multi-device recovery.

---

## 5. Security Incident & Compromised Token Checklist

| Credential Compromised | Action |
|---|---|
| **Gemini API Key** | Revoke in Google AI Studio, generate replacement, run `supabase secrets set GEMINI_API_KEY=...` (no APK rebuild needed). |
| **Telegram Bot Token** | Open `@BotFather` -> `/revoke`, paste new token into BizChefs One -> Communications -> **Verify Bot**. |
| **Recovery Backup Passphrase** | Export a fresh `.bco` archive with a new passphrase and delete old copies. |
| **Release Upload Keystore** | Never upload publicly; if compromised, notify distribution/Play enrollment key reset before distributing further APKs. |
