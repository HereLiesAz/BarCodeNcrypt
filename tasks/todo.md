# Redesign plan

Source: `tasks/audit-2026-12-11.md`. Status: phases 0 to 9 done in code and docs; device
verification and the Play listing are open (see Review).

## Decisions

- iOS: deferred. Targets: Android + desktop.
- Toolchain: bump Conveyance first, then consume the release (JitPack).
- Auth: Firebase and Google sign-in removed. Local lock only.
- Single build, Play-first. No accessibility service, no `SYSTEM_ALERT_WINDOW`, no foreground service. Entry points: text-selection menu (`ACTION_PROCESS_TEXT`), share target, optional IME. APK is the same build.
- Wire format: new v1 of a redesigned format. No v6 decoder. No data migration. Fresh DB schema (`exportSchema=true`).

## Phases

- [x] 0. Conveyance bumped and released; 0.5.8 is consumed from JitPack.
- [x] 1. Skeleton: `shared` KMP module (android, desktop) and a thin Android app. Hot Reload plugin on desktop. (#35)
- [x] 2. Crypto core (commonMain): Double Ratchet keyed per session, serialised state, enforced `openCountMax`, salted Argon2id lock. (#36)
- [x] 3. Format: `~BCE1~` envelope, versioned header, with tests. (#36)
- [x] 4. Data: Room KMP with the bundled SQLite driver, application-level AES-GCM sealing of sensitive columns (no SQLCipher), exported schema, no Firebase. See `docs/data/storage.md`. (#39)
- [x] 5. Acts: the 27-item inventory as Conveyance `Act`/`Gate`/`Outcome`. UI renders from Acts. (#38)
- [x] 6. Text seam: `TextTarget`, `TextActions`/`TextActs` in `commonMain`; `:app`: PROCESS_TEXT, share, IME. (#41)
- [x] 7. Legacy `:app` removed; `:app` is a thin shell over `:shared`; persistence wired. (#40)
- [x] 8. Camera scanner: CameraX and bundled ML Kit, one result, lifecycle-bound, permission and denied states. (#40)
- [x] 9. Docs reset (README, CHANGELOG, TODO, protocol spec, Play prep), CI finish with the documentation link check.

## Review

What shipped, by phase, is in the list above; each pull request carries its own tests. The pieces:

- **Crypto**: Double Ratchet over a pre-shared key (Argon2id, HKDF-SHA256, X25519, AES-256-GCM),
  `~BCE1~` token with an authenticated header, skip window of 1000, TTL and open-count limits with
  a tombstone, serialised state, `SecureChannel` as the single entry point. Specified in
  `docs/crypto/protocol.md`.
- **Data**: Room KMP, four tables, sealed columns, Keystore-wrapped data key on Android, key file
  on desktop, sealed lock and settings files.
- **On-screen decrypting** (no accessibility): `overlay/` planner, state and sources in `:shared`
  (tested on the JVM, settings section audited by Conscience); overlay window, assistant session
  and notification listener in `:app` (compiled and linted only, device unverified, see TODO.md);
  manifest permission allow-list checked in CI.
- **UI**: every operation is an Act; Conscience audits run in the desktop UI tests.
- **Android**: manifest has `CAMERA` only and removes `INTERNET`; backup is off; `FLAG_SECURE`;
  three text entry points.
- **CI**: debug build, unit and desktop tests, lint, release APK and bundle, merged-manifest
  permission check, schema artifacts, documentation link check.

Unverified, and stated as such in the docs:

- Nothing in `:app` that needs a device has been run on one: camera, permission prompt, torch,
  selection menu, share target, keyboard. CI compiles and lints them.
- `hotRunDesktop` has not been run in this environment.
- No release has been built with real signing values, and nothing has been uploaded to Play.
- `conveyance-auditor` is not run (it calls an LLM).
- The offline-guessing weakness of a barcode-only key is a property of the design, documented, and
  not mitigated beyond Argon2 cost.

Found while writing the docs (code, not changed here): the Argon2 test named for RFC 9106 does not
check the RFC digest; the TTL check on a first open runs before the token is authenticated, so a
tampered token can read as Expired.

### Unlock timeout (opt-in)

`SessionState` owns one unlock window: `hostStarted`/`hostStopped` (counted, so two entry points
cannot race), a deadline on a `MonotonicClock`, `phase` that enforces the deadline on every read, a
`DeadlineTimer` that only prompts, and a generation that retires stale timers. Leaving with a
timeout scrubs plaintext (`AppModel.scrubPlaintext`) and keeps the key passwords until the deadline;
Off, no lock, screen off, lock now, a lock change and unreadable storage lock at once. Tested on the
JVM with a fake clock and timer (`UnlockTimeoutTests`) plus a settings UI test with the Conscience
audit. Not run on a device: activity order across entry points, the screen-off receiver, deep sleep,
the keyboard inside the window. Changing the lock always locks (the first version kept the session
in the foreground; that was reversed on review).

### 0.10.0 release

Version 0.10.0 (code 17) with an About line in Settings (`AppInfo`, from `BuildConfig` on Android,
`dev` on desktop). Verified only by CI (`AppInfoTest`, a settings UI test with the Conscience audit);
not run on a device. First release through the central workflows.
