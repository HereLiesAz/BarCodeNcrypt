# Open items

What is not done or not verified. Everything else is in the code and `docs/`.

## Verification that needs a device

- Camera scanner: CameraX binding, ML Kit, the permission prompt, torch (`docs/android.md`).
- Selection menu (`ACTION_PROCESS_TEXT`) in common editors: that the extras arrive and that the
  returned text replaces the selection.
- Share target and keyboard: `getTextBeforeCursor` and `setSelection` in other apps' editors, and
  how the keyboard panel looks.
- Unlock timeout on a device: activity start and stop order across entry points, the screen-off
  receiver, `elapsedRealtime` across deep sleep, the timer in the background, the keyboard working
  inside the window (`docs/android.md`).
- Compose Hot Reload task name `hotRunDesktop`: written from the plugin's convention, not run here.

## Design limitations

- No attempt limiter on the unlock screen beyond the Argon2 cost.
- A barcode alone is guessable offline; a password is optional (`docs/crypto/protocol.md`). Decide
  whether to require one.
- Tests named for RFC 9106 do not check the RFC Argon2 digest (`PasswordLockTest`).

## Conveyance

- Conscience reports a false dead end for a gate that resolves on the place beneath a stacked
  place; the contact screen test works around it. Worth reporting upstream.
- Conveyance Places audit gap: the audit frame counts occluded places' gates but not their
  elements.

## Release (manual)

See [`docs/play.md`](docs/play.md): privacy policy URL, 512 px icon, feature graphic, screenshots,
Play Console forms, upload keystore and signing secrets for the central workflows, internal
testing track first.

## Repository

- A central workflow profile for this repository (the one local workflow is `ci.yml`).
