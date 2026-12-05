# Encrypted Local Backup & Restore — Design and Safety Requirements

## Status

Design specification only. This document does not add export/import UI, change Android backup rules, or alter the Room schema. Implementation must be a separate reviewed change after these requirements and tests are satisfied.

## Security boundary

BizChefs One is local-first. Backup is a user-initiated portable transfer, not cloud sync, background upload, remote support access, or account recovery.

Keep the existing Android Auto Backup/device-transfer allow-lists unchanged:
- Only `datastore/ui_preferences.preferences_pb` is eligible.
- Room SQLite files, the owner-vault DataStore, Keystore material, and SharedPreferences remain excluded.
- Never add the database or vault file to Android backup rules to enable export.

The archive must restore on another Android device and therefore must not rely on a source-device Android Keystore key.

## Archive format

Use a versioned envelope with a fixed magic identifier, format version, explicit KDF/cipher identifiers and parameters, random per-export salt and nonce, and authenticated encryption (AES-256-GCM) over the complete payload. Authenticate the header as associated data. Bound all header and manifest lengths.

Payload should contain a consistent SQLite database snapshot and minimum non-secret metadata: source app/database version, export timestamp, payload length, and format metadata. Do not include PIN verifier/salt, lockout state, Keystore-wrapped secrets, raw vault preferences, or UI preferences without a clear requirement.

Capture committed WAL contents using a SQLite-consistent snapshot/backup mechanism. Never copy only the main DB file while WAL writes may be outstanding.

## Passphrase

Require a user-entered export passphrase and confirmation. Derive the key with a memory-hard KDF (prefer Argon2id through a maintained, reviewed Android library). If unavailable or unsuitable, use reviewed PBKDF2-HMAC-SHA256 parameters with a documented and calibrated work factor and random salt.

Store only KDF identifier, salt, and bounded parameters in the archive header. Never log, persist, cache, or include the passphrase or derived key in analytics, audit details, crash reports, saved state, or preferences. Do not reuse the vault PIN.

## Export sequence

1. Require an unlocked owner session and explicit user action.
2. Explain that the archive contains business, financial, operational, and audit data.
3. Obtain destination via Android Storage Access Framework Create Document; no broad storage permission.
4. Create a consistent SQLite snapshot including committed WAL content.
5. Validate snapshot with `PRAGMA integrity_check` and `PRAGMA foreign_key_check`.
6. Build/encrypt in a temporary app-private location, flush and close it, then copy to the SAF destination.
7. Re-open and authenticate the completed output before reporting success.
8. Remove temporary plaintext snapshots and key material in `finally` paths as far as platform permits; document that flash wear-leveling prevents guaranteed physical erasure.
9. Record only non-sensitive success/failure audit metadata. Never record passphrase, archive contents, or file URI.

## Restore sequence

1. Require explicit restore action, owner unlock, re-authentication immediately before commit, and clear confirmation that the current workspace will be replaced.
2. Select via SAF Open Document; no broad storage permission.
3. Enforce maximum archive size, bounded header/manifest lengths, bounded KDF parameters, supported versions, and strict parsing before expensive work.
4. Authenticate the entire archive before trusting or installing its payload. Wrong passphrase, altered header, truncated file, altered ciphertext/tag, unsupported version, or malformed manifest must fail closed.
5. Decrypt to an app-private staging directory, never over the live database.
6. Validate staged DB read-only where possible: SQLite integrity, foreign keys, required tables/columns, Room schema version, and supported migration path. Reject unknown future versions.
7. Run supported Room migrations on the staged copy and re-run all integrity checks.
8. Validate the single-owner vault invariant. Never merge owners or silently reassign records.
9. Close handles and checkpoint/close WAL safely. Use a recoverable atomic-swap protocol and retain rollback files until the restored DB opens and passes post-install checks.
10. Any failure must leave the original live database unchanged. Never fall back to destructive migration or empty-database initialization.
11. Invalidate in-memory session after success and require a secure destination-device unlock setup.

## Device-bound credential decision

Current vault encryption uses Android Keystore and is device-bound. Do not copy Keystore ciphertext to another device. Before shipping restore, implement and review one explicit policy:
- Preferred: restore business data, then guide the owner through setting up a new local PIN/vault on the destination device via a secure credential re-binding flow that does not expose the old verifier or secrets.
- Alternative: a separately reviewed portable credential envelope protected by the export passphrase. This is higher risk and must not be improvised.

Do not ship restore until this decision and destination-device behavior are implemented and tested.

## Required release tests

### Cryptography/archive
- Correct-passphrase round trip; wrong passphrase rejected.
- Single-bit tampering in header, manifest, nonce, ciphertext, or tag rejected.
- Truncated, oversized, malformed, and unsupported-version archives fail safely.
- KDF parameter tampering/resource-exhaustion values rejected before expensive work.
- Repeated exports use different salts and nonces.
- No secrets in logs, audit events, exception messages, or persistent preferences.

### SQLite and recovery
- Snapshot during WAL writes includes all committed rows and no partial transaction.
- Supported v1/v2/v3 databases migrate to v4 without row loss.
- Fresh and restored/migrated schemas match the generated Room schema snapshot.
- Integrity and foreign-key checks pass before and after restore.
- Corrupt/incompatible archive never changes live DB.
- Failure injection at every staging/swap boundary restores original DB and WAL state.
- Repeated/interrupted restore is recoverable and idempotent.
- Financial and audit history remains intact and append-only through normal app operations.

### UX/device portability
- SAF works without broad storage permission.
- Cancellation leaves live DB untouched.
- Restore requires confirmation and re-authentication.
- Cross-device restore does not depend on source Keystore keys.
- No cloud endpoints, background uploads, payments, or messaging integrations are introduced.

## Release gate

Do not enable this feature until archive format and credential portability are reviewed; cryptographic implementation/dependencies are reviewed; automated tests pass on supported Android API levels; restore is exercised on a second device; failure injection proves recovery; and user-facing warnings are reviewed.
