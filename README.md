# BarCodeNcrypt

Two people share a barcode. The barcode is the key. Text encrypted with it travels through any
chat app as an ordinary-looking string, and opens only for someone who scans the same barcode.

It runs on Android and on the desktop (for development). It has no account, no server and no
network access.

## How it works

1. **Agree on a barcode out of band.** Anything scannable: a book, a receipt, a printed code. Add
   an optional password for more strength; the barcode alone is a shared label, not a strong
   secret (see [limits](docs/crypto/protocol.md#9-what-this-does-not-guarantee)).
2. **Add the other person as a contact** and scan the barcode (or type its value) to save it as a
   key for them.
3. **Compose.** Pick the contact, type the message, optionally set an expiry (1 hour, 1 day,
   7 days) and a number of opens (once, 3, 10). The result is a `~BCE1~...` token. Copy it into
   any chat.
4. **Open.** Paste a token into the app. A stored key that fits opens it. Messages that were
   opened can be shown again until their limits run out; after that nothing is left to show.

On Android the app can also act on text in other apps: select text and choose
"Encrypt / decrypt with BarCodeNcrypt" from the selection menu, share text to the app, or enable
the optional action-bar keyboard. None of these needs a permission beyond the camera, and none
reads anything the person did not hand over. Details in [`docs/android.md`](docs/android.md).

Messages are encrypted with a Double Ratchet keyed from the barcode and password, so each message
has its own key and replies give forward secrecy after the first exchange. TTL and open counts are
enforced by the receiving app and are advisory: they bind an honest client.

## What is stored

Contacts, keys, ratchet state and opened messages stay on the device, in a local database whose
sensitive columns are sealed with AES-256-GCM under a key held in the Android Keystore (a key file
on desktop). Nothing is backed up or transferred. A local lock (a password, optional) gates the
app. There is no migration from the legacy app; it started over.

## Build and run

Requirements: JDK 21 and, for Android, the Android SDK (compile SDK 37.1).

~~~sh
# Desktop, with Compose Hot Reload (edit a composable, see it change)
./gradlew :shared:hotRunDesktop

# Android debug build
./gradlew :app:assembleDebug

# Tests: JVM unit tests for :app and the shared crypto, data and UI tests on desktop
./gradlew :app:testDebugUnitTest :shared:desktopTest

# Lint
./gradlew :app:lintDebug

# Release APK and bundle (signed with the debug key unless signing values are set)
./gradlew :app:assembleRelease :app:bundleRelease
~~~

`hotRunDesktop` is the Compose Hot Reload task for the `desktop` target (`hotRun` plus the target
name). On desktop the scanner is a text box: type or paste the barcode value.

CI runs the same commands on every pull request; see [`.github/workflows/ci.yml`](.github/workflows/ci.yml).
Releases are built by central workflows, see [`docs/release.md`](docs/release.md).

## Layout

~~~text
shared/   Kotlin Multiplatform module (Android + desktop): crypto, wire format, Room data layer,
          the Acts (Conveyance) and shared Compose UI, the text seam
app/      thin Android shell: manifest, camera scanner, selection menu, share target, keyboard
docs/     documentation, indexed in docs/INDEX.md
tasks/    the redesign plan, its review, and lessons learned
scripts/  repository checks (documentation links)
~~~

## UI dependencies

`shared` depends on two libraries with similar names, both resolved from JitPack. They are different projects:

- **Conveyance SDK** (`conveyance-core`, `conveyance-compose`, package `com.hereliesaz.conveyance`): the Acts model the app is built on.
- **convey** (`com.github.HereLiesAz.convey:convey`, package `compose.conveyance`): the Compose Multiplatform UI library. It is on the classpath but no screen uses it yet. Its `conveyance-core` pin (0.5.6) is raised to ours (0.5.8) by Gradle. `ConveyDependencyTests` checks that both resolve side by side with no duplicate classes.

Versions are in [`gradle/libs.versions.toml`](gradle/libs.versions.toml).

## Documentation

- [`docs/INDEX.md`](docs/INDEX.md): index
- [`docs/crypto/protocol.md`](docs/crypto/protocol.md): wire format, key derivation, ratchet, limits
- [`docs/data/storage.md`](docs/data/storage.md): the persistence layer
- [`docs/acts.md`](docs/acts.md): the Acts model and the text seam
- [`docs/android.md`](docs/android.md): the Android app, manifest, entry points
- [`docs/release.md`](docs/release.md) and [`docs/play.md`](docs/play.md): releasing and the Play listing
- [`TODO.md`](TODO.md): what is still open

## Privacy

No data is collected or shared and the app declares no network permission. The camera reads
barcodes on the device; frames are not stored. The terms are in
[`docs/TERMS_OF_SERVICE.md`](docs/TERMS_OF_SERVICE.md).
