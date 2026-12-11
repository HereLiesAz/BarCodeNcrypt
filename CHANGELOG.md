# Changelog

All notable changes are recorded here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## [Unreleased]

### Changed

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
