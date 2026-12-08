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
1. `my-upload-key.jks` — 4096-bit RSA upload keystore (`alias=upload`, `validity=10000` days)
2. `my-upload-key.jks.enc` — AES-256-CBC PBKDF2 offline encrypted recovery backup
3. `release-keystore.b64.txt` — Base64 string for GitHub Actions secret

Store `my-upload-key.jks.enc` in two independent locations (e.g., encrypted USB/Drive + Password Manager), and save the keystore password + backup passphrase in your Password Manager. Delete plaintext `.jks` and `.b64.txt` from temporary shell storage after uploading secrets.

---

## 2. GitHub Repository Secrets & Mobile Release Workflow

On your Android phone (GitHub web/mobile -> **Repository -> Settings -> Secrets and variables -> Actions**), add:

| Secret Name | Value |
|---|---|
| `RELEASE_KEYSTORE_BASE64` | Contents of `release-keystore.b64.txt` |
| `RELEASE_KEYSTORE_PASSWORD` | Keystore password chosen during script |
| `RELEASE_KEY_PASSWORD` | Key password chosen during script |

### Triggering a Signed Release from Android Phone
1. Open the GitHub repository -> **Actions** -> **BizChefs One Signed Release APK**.
2. Tap **Run workflow**.
3. Enter a tag (e.g., `v1.0.2`) and leave **Attach APK to a private Draft GitHub Release** checked.
4. The workflow (`/.github/workflows/release-apk.yml`) enforces:
   - Fails fast if any of the 3 permanent signing secrets are missing.
   - Runs `./gradlew` equivalent (`gradle :app:testDebugUnitTest :app:lintDebug`).
   - Builds R8-minified APK + AAB (`:app:assembleRelease :app:bundleRelease`).
   - Verifies signing cert (`apksigner verify`), 16 KB alignment (`zipalign -c -P 16 -v 4`), SHA-256 checksums (`SHA256SUMS.txt`), and cert fingerprint (`release-metadata.json`).
   - Uploads private 90-day artifacts and attaches APK/checksums to a **Draft Release** (`draft: true`, never public).

---

## 3. GitHub Mobile Pull Request & Merge Workflow

- Feature branches -> Pull Request -> `android-ci.yml` verifies Room v4 schema contract, unit tests, and Android Lint.
- Use GitHub Mobile or web browser to review diffs, verify green CI checks, squash & merge, and run `release-apk.yml` for private APK installation.

---

## 4. Free-Tier Cloud AI & Sync Backend (Optional Supabase Free)

BizChefs One operates **100% locally at $0** out of the box. To optionally activate live cloud AI (`gemini-2.5-flash`) or encrypted sync across devices:

1. Create a **new, dedicated** free Supabase project (never reuse production databases from Awesome Adventure Tours or KemetSpirit).
2. Run `/supabase/migrations/001_bizchefs_one_schema.sql` in the SQL Editor (enables owner-isolated RLS + append-only ledger/audit triggers + private `encrypted-backups` bucket).
3. Deploy `/supabase/functions/gemini-assistant/index.ts` and set your free Google AI Studio key server-side only:
   ```bash
   supabase secrets set GEMINI_API_KEY=<YOUR_AI_STUDIO_KEY>
   supabase functions deploy gemini-assistant
   ```
4. Inside BizChefs One **Settings**:
   - Paste your Edge Function URL (`https://<project>.supabase.co/functions/v1/gemini-assistant`), session JWT, and daily request cap (`50/day`).
   - Optionally configure **Offline-First Sync Outbox** with your Supabase URL, Anon Key, and user JWT.

---

## 5. Security Incident & Compromised Token Checklist

| Credential Compromised | Action |
|---|---|
| **Gemini API Key** | Revoke in Google AI Studio, generate replacement, run `supabase secrets set GEMINI_API_KEY=...` (no APK rebuild needed). |
| **Telegram Bot Token** | Open `@BotFather` -> `/revoke`, paste new token into BizChefs One -> Communications -> **Verify Bot**. |
| **Recovery Backup Passphrase** | Export a fresh `.bco` archive with a new passphrase and delete old copies. |
| **Release Upload Keystore** | Never upload publicly; if compromised, notify distribution/Play enrollment key reset before distributing further APKs. |
