# Redesign plan

Source: `tasks/audit-2026-12-11.md`. Status: **awaiting approval**.

## Decisions

- iOS: deferred. Targets: Android + desktop.
- Toolchain: bump Conveyance first, then consume the release (JitPack).
- Auth: Firebase and Google sign-in removed. Local lock only.
- Single build, Play-first. No accessibility service, no `SYSTEM_ALERT_WINDOW`, no foreground service. Entry points: text-selection menu (`ACTION_PROCESS_TEXT`), share target, optional IME. APK is the same build.
- Wire format: new v1 of a redesigned format. No v6 decoder. No data migration. Fresh DB schema (`exportSchema=true`).

## Phases

- [ ] 0. Conveyance: attach repo, bump Kotlin/CMP/AGP/Gradle, release, tag. (Needs write access.)
- [ ] 1. Skeleton: `shared` KMP module (android, desktop) + thin `androidApp`. Pins from Conveyance. Hot Reload on desktop.
- [ ] 2. Crypto core (commonMain): real ratchet keyed per session, serialized state, enforced `openCountMax`, salted KDF for the lock. Property and regression tests first.
- [ ] 3. Format: define the new envelope, versioned, with tests.
- [x] 4. Data: Room KMP with the bundled SQLite driver, application-level AES-GCM sealing of sensitive columns (no SQLCipher), exported schema, no Firebase. See `docs/data/storage.md`.
- [x] 5. Acts: model the 27-item inventory as Conveyance `Act`/`Gate`/`Outcome`. UI renders from Acts.
- [x] 6. Text seam: `TextTarget` interface and `TextActions`/`TextActs` in `commonMain`; `:app`: PROCESS_TEXT, share, IME (the only Android text paths). See `docs/android.md`. Device testing still to do.
- [x] 7. Legacy `:app` removed: no accessibility service, autofill service, `OverlayService`, `SYSTEM_ALERT_WINDOW`, foreground service, Firebase, Hilt or SQLCipher. `:app` is a thin shell over `:shared` (`docs/android.md`). Persistence wired (`RoomContactBook`, sealed lock and settings). Play listing text and data-safety form are still to be filled in the console.
- [x] 8. Scanner/add-key flow: `CameraScanner` (CameraX + bundled ML Kit), one result, lifecycle-bound, permission and denied states. Device testing still to do.
- [ ] 9. Docs reset (README, CHANGELOG, TODO to match code). CI: build AAB + APK, tests, lint.

## Review

(empty)
