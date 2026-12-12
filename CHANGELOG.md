# Changelog

All notable changes are recorded here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## [Unreleased]

### Added

- On-screen decrypting without an accessibility service, three independent opt-ins under
  Settings, "On-screen decrypting" (Android): the overlay window ("Display over other apps"), the
  digital assistant (the screen's text, once, when the assistant is started) and notification
  access (tokens in other apps' notifications decoded into a private notification of ours). A token
  with an open limit is never opened automatically: it shows "Tap to open". The overlay layer also
  offers an "Encrypt a message" quick action that opens Compose.
- `SYSTEM_ALERT_WINDOW` and `POST_NOTIFICATIONS` permissions, an assistant service
  (`BIND_VOICE_INTERACTION`) and a notification listener (`BIND_NOTIFICATION_LISTENER_SERVICE`),
  all inert until the person turns them on and grants them. No foreground service, no microphone,
  no network.
- CI checks the merged manifest against a closed permission list
  (`scripts/check-manifest-permissions.py`) instead of looking for `INTERNET` alone.

## [0.10.0] - 2026-12-12

First release built and published by the central workflows. Apart from the About line, the app is
unchanged from 0.9.0.

### Added

- An About line at the bottom of Settings, for example `BarCodeNcrypt 0.10.0 (17)`, so a tester can
  tell which build is running. The Android app reads it from its own version name and version code;
  the desktop app shows `BarCodeNcrypt dev`. It is read-only text: no new permission, no network.

### Changed

- Version 0.10.0, version code 17.

## Earlier changes, first listed under Unreleased

### Added

- Opt-in unlock timeout (Settings, "Stay unlocked after leaving": Off, 1, 5 or 15 minutes; Off is
  the default). With a lock set, leaving the app scrubs plaintext at once but keeps the session
  unlocked, and the key passwords in memory, until a fixed deadline measured on a monotonic clock;
  the keyboard and the selection menu work inside that window. Lock now, screen off, changing the
  lock, a storage reset and unreadable storage always lock at once, and a new process is always
  locked. The threat tradeoff is written in `docs/android.md`.

### Changed

- Audit fixes: text actions are single-flight and abort if the field changes; opened messages are
  deleted with their contact and their metadata is authenticated; a stored lock always starts locked
  and unreadable storage gets a typed-confirmation reset; locking scrubs memory; decrypted clipboard
  text auto-clears; the exported selection-menu entry no longer decrypts on its own; release builds
  can require real signing (`-Prelease.requireSigning=true`).

- Rebuilt from the ground up. The app is now a Kotlin Multiplatform module (`:shared`, Android and
  desktop) with a thin Android shell (`:app`). The reasons are in `tasks/audit-2026-12-11.md`.
- Wire format version 1 (`~BCE1~`): a Double Ratchet keyed per session from the barcode and an
  optional password (Argon2id, HKDF-SHA256, X25519, AES-256-GCM), with the header authenticated.
  Time limits and open counts are enforced and an opened message leaves a tombstone. See
  `docs/crypto/protocol.md`.
- Storage is Room KMP with the bundled SQLite driver. Sensitive columns are sealed in the
  application; the data key is wrapped by the Android Keystore. Schema version 1 is exported.
- The interface is built from Conveyance Acts. Monochrome, one hue.
- Text in other apps is reached by the selection menu, the share target and an optional
  action-bar keyboard, all started by the person.
- Barcodes are read with CameraX and the bundled ML Kit model; a value can be typed instead.
- The only permission is `CAMERA`. The manifest removes `INTERNET`; CI fails if it returns.

### Removed

- The accessibility service, the overlay, the foreground service, autofill and the password
  assistant.
- Firebase, Google sign-in, App Check, Hilt, SQLCipher and AzNavRail.
- The v3 to v6 protocols and everything built on them.

### Notes

- There is no data migration from the legacy app. Messages and keys made with it will not open.
- Not yet verified on a device: the camera, the selection menu, the share target and the
  keyboard (see `TODO.md`). No Play release has been made.
