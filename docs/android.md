# Android app

`:app` is a thin Android shell over `:shared`. Everything the person sees and every rule of the
app lives in `:shared`; `:app` adds what only an Android application can: the manifest, the
launcher activity, the composition root, the camera scanner and the release build.

## Module layout

~~~
app/
  build.gradle.kts            versioning, release signing, dependencies
  proguard-rules.pro          R8 rules (libraries ship their own; little is needed here)
  src/main/AndroidManifest.xml
  src/main/kotlin/com/hereliesaz/barcodencrypt/
    BarcodeApplication.kt     holds the container for the life of the process
    AppContainer.kt           composition root: crypto, data layer, scanner, AppModel (no DI framework)
    MainActivity.kt           hosts shared App(); FLAG_SECURE; edge to edge; locks on leaving
    AndroidClipboard.kt       Clipboard port; clip marked sensitive on Android 13+
    text/
      SecureHostActivity.kt   FLAG_SECURE, edge to edge, locks on leaving (base of the two below)
      ProcessTextActivity.kt  the text-selection menu entry (ACTION_PROCESS_TEXT)
      ShareActivity.kt        the share target (ACTION_SEND text/plain)
      BarcodeInputMethodService.kt  the optional action-bar keyboard
      InputConnectionTarget.kt      a field's InputConnection as a shared TextTarget
      ImeFieldPolicy.kt       which fields the keyboard refuses: pure, JVM-tested
    scanner/
      ScanLogic.kt            ScanPlan, ScanDebounce: pure decisions, JVM-tested
      CameraPermissionHost.kt the RequestPermission launcher behind a small interface
      CameraScanner.kt        BarcodeScanner port: one suspend call, one result
      CameraScreen.kt         preview, rationale and denied screens, the frame analyzer
  src/main/res/               black theme (no splash flash), adaptive + monochrome icon, strings
  src/test/kotlin/...         ScanLogicTest, ImeFieldPolicyTest
~~~

`:shared` exposes Compose (`api`) because `CameraScanner.Surface()` is a composable that `:app`
implements. `AppModel` is built once per process by `AppContainer`, so rotating the device keeps
its state; the activity attaches and detaches the permission host.

## Manifest and Play

| Item | Value | Why |
| --- | --- | --- |
| `CAMERA` | declared; asked at the moment of scanning | Reading a barcode is the point of the app |
| `uses-feature` camera, autofocus | `required="false"` | Without a camera the value can be typed or pasted |
| `INTERNET`, `ACCESS_NETWORK_STATE` | removed with `tools:node="remove"` | The app has no network code. ML Kit and its transport library declare them for telemetry and model download; the bundled model needs neither. CI fails if `INTERNET` appears in the merged manifest |
| `allowBackup` | `false` | See Backup below |
| `usesCleartextTraffic` | `false` | No network |
| Activities | `MainActivity` (launcher), `ProcessTextActivity` (text-selection menu), `ShareActivity` (share target) | The only ways in. Exported because the system and other apps start them; they carry no data in and return only text |
| Service | `BarcodeInputMethodService`, bound by the system only (`BIND_INPUT_METHOD`) | The optional action-bar keyboard. Not a typing keyboard; the person enables it themselves |
| Receivers, providers | none | |

Permissions the app does not and must not request: contacts (contacts are names the user types),
accessibility, autofill, overlay (`SYSTEM_ALERT_WINDOW`), foreground service, notifications,
network.

Play data safety: no data collected, shared or sent; the camera frames are processed on device and
never stored. There is one build; the APK and the bundle are the same app.

### Window

`MainActivity` sets `FLAG_SECURE` before the window is created: no screenshots, screen recording
or recents thumbnail of messages. It draws edge to edge and pads by `WindowInsets.safeDrawing`.
When system animations are removed (animator scale 0) it passes `reducedMotion = true` to `App`;
otherwise the person's own setting applies.

When the activity stops (and it is not a configuration change) the scan in progress is cancelled
and `session.lockNow()` runs. That puts the lock screen back (if a lock is set) and drops every
key password held in memory.

## Backup

Nothing is backed up or transferred. The database holds sealed columns whose key is wrapped by the
Android Keystore and cannot leave the device, so a restored database would be unreadable, and the
wrapped key, the sealed lock and the settings must not travel. `allowBackup="false"`, plus
`data_extraction_rules.xml` (Android 12+) and `backup_rules.xml` (Android 11 and older) exclude the
`root`, `file`, `database`, `sharedpref` and `external` domains.

## Scanner

`CameraScanner` implements `BarcodeScanner`:

- `scan()` suspends until there is one result. The first accepted read completes it; nothing can
  complete it twice.
- The preview, camera binding and analyzer exist only while the preview composable is on screen.
  The use cases are bound to the lifecycle owner. When the scan ends, is cancelled, fails, or the
  app is stopped, the composable leaves and its `onDispose` switches the torch off, clears the
  analyzer, unbinds the camera and closes the ML Kit detector and the analysis executor.
- Every `ImageProxy` is closed on every path, so the camera cannot stall.
- `ScanDebounce` needs the same value on two consecutive frames (within one second) before it
  counts, and then never accepts another.
- Permission: `ScanPlan.beforeScan` chooses between the preview, an explanation, and the system
  prompt. The prompt is `ActivityResultContracts.RequestPermission`, registered by
  `ActivityCameraPermissionHost`. A refusal shows a screen offering "Enter manually" (the shared
  `ManualEntryScanner`) or cancel. No camera, or a camera that will not open, offers the same.
  If the window is destroyed during the prompt, the scan ends as cancelled.
- ML Kit is `com.google.mlkit:barcode-scanning`, the bundled-model artifact. No Play services
  download happens at run time.

Results map to the shared `ScanResult` (`Scanned`, `Cancelled`, `PermissionDenied`, `Unavailable`).

## Text entry points

The legacy app encrypted and decrypted in other apps with an accessibility service and a drawn-over
overlay (`SYSTEM_ALERT_WINDOW`, a foreground service). That is gone and is not coming back: there
is no accessibility service, no overlay, no foreground service, and the permission list is still
`CAMERA` alone. Text in other apps is reached in three ways, all started by the person, all
through the same code in `:shared` (`TextTarget`, `TextActions`, `TextActs`; see
[`acts.md`](acts.md)).

Why not accessibility: Play restricts the accessibility API to apps that help people with
disabilities, and an encrypt-anything tool that reads every screen is neither; it would also be the
most privileged thing on the phone for a feature the three paths below do with no extra permission.
Each path below sees only the text the person chose to hand over.

### 1. Text-selection menu: "Encrypt / decrypt with BarCodeNcrypt"

Select text in any app that supports it (most do), open the selection menu (often under the three
dots), choose the entry. There is one entry, because the selection menu is crowded and the content
can decide:

~~~text
selected text holds a ~BCE1~ token  ->  Decrypt: the message is shown (copy, or put in place)
anything else, field is editable    ->  Encrypt: pick a contact, press Encrypt; the token replaces
                                        the selection and the screen closes (focus returns)
anything else, selection read-only  ->  Encrypt: the token is shown with Copy (nothing can be written)
~~~

`ProcessTextPlan.decide(text, readOnly)` makes that choice (`EXTRA_PROCESS_TEXT_READONLY` is the
flag). The text is handed over as a `StagedTextTarget`; on an encrypt the staged result goes back as
`EXTRA_PROCESS_TEXT` with `RESULT_OK` and the activity finishes. Decrypting does not write
anything unless the person presses "Put in place" (editable fields only). If the app is locked the
shared unlock screen is shown first. The activity is exported, so any app can start it with any
text: it therefore never decrypts by itself. A token in the text only puts the screen in Decrypt
mode; the open, which is counted against the sender's limit and unseals plaintext, happens when the
person presses Decrypt (the `text.decrypt` Act). The activity is out of
recents, has no history entry, and is `FLAG_SECURE`. When it leaves the screen the app locks again.

Play: no permission, no data leaves the device, the text is used only for the action chosen and is
dropped when the screen closes.

### 2. Share target

Share text to "BarCodeNcrypt". A shared token opens the app's Open screen with the token filled in;
anything else opens Compose with the text filled in (`ShareRouting.decide`). Nothing is opened
until the person presses Open, so an open is never counted by accident. It uses the app's own
screens (`App(model, start = ...)`), runs in the sharer's task (Back returns there), and has the
same lock, secure window and lock-on-leaving as the launcher.

Play: a standard `ACTION_SEND` `text/plain` filter. Nothing is read except the text sent.

### 3. Optional keyboard: "BarCodeNcrypt actions (not a typing keyboard)"

Enable it in system settings (Languages and input, On-screen keyboard), then, when the field you
want is focused, switch to it from the keyboard switcher. Its label says it is not a typing
keyboard, and so does the panel. The panel has: the contact to encrypt for (tap to change when
there are several), Encrypt, Decrypt, Undo (after an encrypt), Copy (after a decrypt), Open app, and
Switch keyboard (`switchToPreviousInputMethod`, falling back to the system picker below Android 9).

- Encrypt reads the field's selection, else all of its text, and replaces it with the token. Undo
  puts the original text back while the field still holds the token.
- Decrypt reads the selection, else the token found in the text, and shows the message in the
  panel. It never writes plaintext into the field; Copy is the person's choice.
- Nothing is read from a field until a button is pressed, and nothing about a field is stored.
  Password fields (text, visible, web and numeric passwords) are refused and their text is never
  read; a field with no text input is refused; an incognito field (`IME_FLAG_NO_PERSONALIZED_LEARNING`)
  is served and the contact picked is forgotten when it loses focus (`ImeFieldPolicy`).
- It runs in the app's process with the app's lock. When the app is locked, first run is not
  finished, or a key's password is not held, the panel says so and offers "Open app". It never asks
  for a password.
- A field larger than 50,000 characters either side of the selection is reported unreadable rather
  than cut.

Honest limitation: leaving the app locks it (that is the rule for every entry point), and the
keyboard cannot unlock it. With a lock set the keyboard therefore works only in a stretch where the
app is unlocked; for most people with a lock the selection menu is the better path. Without a lock
it works at any time, and key passwords entered once stay in memory for the process.

Play: an input method service is an ordinary, user-enabled component. This one has no network and holds
nothing about the fields it is attached to. Android shows its own
"this input method may collect the text you type" notice when it is enabled; the listing should say
the app reads text only when a button is pressed and sends nothing anywhere.

## Persistence

See [`data/storage.md`](data/storage.md). `createAndroidDataLayer` builds the Room database
(`barcodencrypt.db`), the Keystore-wrapped data key, and the sealed `lock.sealed` and
`settings.sealed` files in `filesDir`. Key passwords are never written; they are held in memory by
`RoomContactBook` and the compose screen asks for them again when absent.

## Versioning

`version.properties` is the source: `versionName` is `versionMajor.versionMinor.versionPatch`,
`versionCode` is `versionBuild`. No build task changes it. To move the version code on:

~~~
./gradlew bumpVersionBuild     # edits version.properties in place; commit the change
./gradlew :app:bundleRelease -PversionBuild=42   # one-off override, file untouched
~~~

A missing `version.properties`, a value that is not a whole number, or a `-PversionBuild` below the
file's `versionBuild` fails the build: the override can raise the version code, never lower it.

## Clipboard

`AndroidClipboard` marks every clip sensitive (`ClipDescription.EXTRA_IS_SENSITIVE` on Android 13
and newer; before that the same `android.content.extra.IS_SENSITIVE` key that keyboards and
password managers already honour). Decrypted text copied from a message (`copySensitive`) is
cleared 30 seconds later, and when the person locks the app on purpose (Settings, Lock now). It is
cleared only if it is still ours: each such copy carries a label unique to it and the clipboard is
wiped only when its current clip still has that label (readable from the background, unlike the
text), so something copied since is left alone. Leaving the app does not clear it, because copying
a message in order to paste it elsewhere is the point of leaving; the timer does.

Limits, stated plainly: the timer runs in the app's process, so if the system kills the process
first the clip stays until something replaces it; keyboards and other apps with a clipboard history
may keep their own copy, which the app cannot reach; and any app with focus can read the clipboard
while the clip is there. The sealed token (ciphertext) is also marked sensitive but is not cleared.

## Which screens can scan

Any activity that draws the shared `App` can reach a scan (share a text, open Contacts, open a key).
Each of them extends `SecureHostActivity`, which registers the camera permission host and attaches
it to the scanner while the activity is started, so the prompt always belongs to the activity on
screen. `ProcessTextActivity` draws `TextApp`, which has no scan. When no host is attached a scan
returns Unavailable rather than hanging.

## Memory and locking

Leaving the screen (any `SecureHostActivity.onStop`, not a rotation) runs `AppModel.scrub()`:
key passwords, the compose draft and its sealed output, the open screen's input and opened text,
every text target (the selection menu's and the keyboard's own), the contacts' undo snapshots (they
hold barcode values and passwords) and key drafts. Then the lock is put back when there is one.
The keyboard (`BarcodeInputMethodService`) has its own `TextActions` from `AppModel.newTextActions()`,
so it cannot detach the selection menu's target, and it does not show an opened message while the
app is locked. Barcode values of stored keys stay in memory for the life of the process (they are
needed to open any message); the lock gates their use, it does not erase them.

## Release builds

~~~
./gradlew :app:assembleRelease     # app/build/outputs/apk/release/
./gradlew :app:bundleRelease       # app/build/outputs/bundle/release/app-release.aab
~~~

Signing values are read, first found wins, from the environment (`KEYSTORE_PATH`,
`KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`), then `keystore.properties` (`storeFile`,
`storePassword`, `keyAlias`, `keyPassword`), then `local.properties`. If any of the four is missing
the release build is signed with the debug key, so it builds without secrets (`ci.yml` does this
as a compile check) and Play rejects it. R8 and resource shrinking are on for release.

**Release workflows must require signing.** Pass `-Prelease.requireSigning=true` (or set the
environment variable `CI_RELEASE=true`) and `assembleRelease` / `bundleRelease` fail, through the
`verifyReleaseSigning` task, when the four values are not all present, instead of quietly producing
a debug-signed artifact:

~~~
./gradlew :app:bundleRelease -Prelease.requireSigning=true
~~~

The central `android-github-release` and `android-play-release` workflows should add that flag (or
the variable) to their Gradle invocation. Without it they get the fallback.

The central workflows in `HereLiesAz/workflows` (`android-github-release`, `android-play-release`;
requested in `.github/workflow-request.yml`) check this repository out and build it with the Gradle
wrapper, using the module name `app` and the tasks above. Their signing values arrive as the
environment variables listed here.

## CI

`.github/workflows/ci.yml` runs on every push to `master`, `feat/**`, `fix/**` and on pull
requests: `:app:assembleDebug`, `:app:testDebugUnitTest :shared:desktopTest`, `:app:lintDebug` (no
baseline), then `:app:assembleRelease :app:bundleRelease` and a check of the merged manifest's
permissions.

## What is not verified by tests

The three text entry points are thin over `:shared` and their decisions are tested (`TextTests`,
`TextUiTests`, `ImeFieldPolicyTest`), but the Android classes themselves are only compiled and
linted: `ProcessTextActivity`, `ShareActivity`, `BarcodeInputMethodService` and
`InputConnectionTarget` need a device to prove the system really starts them with the extras
assumed, that `getTextBeforeCursor` and `setSelection` behave as assumed in other apps' editors,
that `EXTRA_PROCESS_TEXT` replaces the selection in the common editors, and how the keyboard looks.


The camera path (CameraX binding, ML Kit, the permission prompt, torch) needs a device or emulator
with a camera and is not exercised by CI. It is kept thin: the decisions are in `ScanLogic.kt` and
tested; the rest only wires them to the platform.
