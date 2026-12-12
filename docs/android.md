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
    BarcodeApplication.kt     holds the container for the life of the process; locks on screen off
    AppContainer.kt           composition root: crypto, data layer, scanner, AppModel (no DI framework)
    MainActivity.kt           hosts shared App(); FLAG_SECURE; edge to edge; reports leaving to the session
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
| `SYSTEM_ALERT_WINDOW` | declared; granted by the person on the "Display over other apps" system page | Draws decoded text over other apps. Opt-in (Settings, On-screen decrypting). See that section |
| `POST_NOTIFICATIONS` | declared; asked for from Settings when the notification source is turned on | The notification source posts its own notification |
| `allowBackup` | `false` | See Backup below |
| `usesCleartextTraffic` | `false` | No network |
| Activities | `MainActivity` (launcher), `ProcessTextActivity` (text-selection menu), `ShareActivity` (share target) | The only ways in. Exported because the system and other apps start them; they carry no data in and return only text |
| Activity | `OverlayActivity`, not exported | A see-through screen that shows the app's unlock screen when locked, then the decoded panels. Only the app starts it |
| Service | `BarcodeInputMethodService`, bound by the system only (`BIND_INPUT_METHOD`) | The optional action-bar keyboard. Not a typing keyboard; the person enables it themselves |
| Service | `AssistService` and `AssistSessionService`, bound by the system only (`BIND_VOICE_INTERACTION`) | The digital-assistant slot, used to receive the screen's text. No audio |
| Service | `NotificationWatcher`, bound by the system only (`BIND_NOTIFICATION_LISTENER_SERVICE`) | Notification access, opt-in |
| Receivers, providers | none declared. The screen-off receiver is registered in code | |

The permission list is closed and checked in CI by `scripts/check-manifest-permissions.py` (with
its own unit tests): `CAMERA`, `SYSTEM_ALERT_WINDOW`, `POST_NOTIFICATIONS`, and the app's own
signature permission AndroidX adds. `INTERNET` or any other permission fails the build.

Permissions the app does not and must not request: contacts (contacts are names the user types),
accessibility (no `AccessibilityService`, no accessibility API, no autofill service), foreground
service, microphone, network.

Play data safety: no data collected, shared or sent; the camera frames are processed on device and
never stored. There is one build; the APK and the bundle are the same app.

### Window

`MainActivity` sets `FLAG_SECURE` before the window is created: no screenshots, screen recording
or recents thumbnail of messages. It draws edge to edge and pads by `WindowInsets.safeDrawing`.
When system animations are removed (animator scale 0) it passes `reducedMotion = true` to `App`;
otherwise the person's own setting applies.

When the activity stops (and it is not a configuration change) the scan in progress is cancelled
and the session is told (`hostStopped`). With the unlock timeout Off (the default) the last host to
stop scrubs memory and puts the lock screen back at once, which drops every key password held in
memory. With a timeout set, see "Unlock timeout" below.

### About line

Settings ends with a read-only line such as `BarCodeNcrypt 0.10.0 (17)`: the version name and the
version code (both from `version.properties`, through `BuildConfig`), so a tester can tell which
build they run.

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
overlay (`SYSTEM_ALERT_WINDOW`, a foreground service). The accessibility service is gone and is not
coming back. Decrypting on screen returns by other means, each its own opt-in, described under
[On-screen decrypting](#on-screen-decrypting). Text in other apps is also reached in three ways, all started by the person, all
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

Honest limitation: the keyboard cannot unlock the app and never asks for a password. By default
(unlock timeout Off) leaving the app locks it, so with a lock set the keyboard works only while the
app happens to be unlocked and in front; the selection menu is then the better path. With the
opt-in unlock timeout (Settings, "Stay unlocked after leaving") the app stays unlocked for 1, 5 or
15 minutes after you leave it, and the keyboard works inside that window. Without a lock it works
at any time, and key passwords entered once stay in memory for the process. When locked, the panel
says how to unlock and that the timeout setting exists.

Play: an input method service is an ordinary, user-enabled component. This one has no network and holds
nothing about the fields it is attached to. Android shows its own
"this input method may collect the text you type" notice when it is enabled; the listing should say
the app reads text only when a button is pressed and sends nothing anywhere.

## On-screen decrypting

No accessibility service, autofill service or accessibility API is used. Three sources read text
the system hands to the app by its own, sanctioned channel; one shared planner in `:shared`
(`overlay/`) turns that text into panels; the platform code only draws them. Each source is its own
opt-in in Settings, "On-screen decrypting", and shows off, permission missing, or ready.

| Source | How the text arrives | What it needs | What it will not see |
| --- | --- | --- | --- |
| Assistant | The person starts the assistant; the system gives `AssistSession.onHandleAssist` the screen's `AssistStructure` | BarCodeNcrypt chosen as the "Digital assistant app" (`Settings.ACTION_VOICE_INPUT_SETTINGS`) | Windows the app marks `FLAG_SECURE`, nodes it blocks from assist, password fields (never read). Nothing is shown in those |
| Overlay window | Not a source of text: it draws the decoded panels over the app being read, at the token's bounds | "Display over other apps" (`Settings.ACTION_MANAGE_OVERLAY_PERMISSION`) | |
| Notification access | `NotificationWatcher.onNotificationPosted` | The listener grant (`Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS`) and `POST_NOTIFICATIONS` | Nothing outside notifications |

How a token is found. `ScreenTokens` sorts the nodes into reading order, finds each token with
`TokenFinder`, and when a token runs to the end of its node joins the following nodes that hold only
token characters (a token wrapped across views), uniting their bounds. Bounds come from the
assist structure (`AssistGeometry`: parent position, minus the parent's scroll offset; invisible
nodes skipped). A token inside prose is placed at its whole node, since the structure has no glyph
positions. Everything that cannot hold a token is dropped as soon as the structure is read
(`ScreenTokens.relevant`); only up to 20 tokens are opened per screen.

Open limits. A token whose header carries an open count is never opened automatically, by any
source. The overlay shows "Tap to open"; the notification says the same and its tap opens the app's
Open screen where the person presses Open. A token without an open limit is opened as soon as it is
shown (expiry-only messages included).

Where the panels are drawn, chosen by `OverlayPresenter`:

- App unlocked, overlay source on and permission held: the overlay window (`OverlayHost`),
  `TYPE_APPLICATION_OVERLAY`, `FLAG_SECURE`, full screen and transparent; it hears Back; a tap on
  empty space closes it; it is taken down the moment the plan is dropped. No service owns it: it is
  added to the window manager by the process and lives for the plan's lifetime only, so no
  foreground service and no foreground-service type is declared.
- Otherwise (locked, or no overlay permission): `OverlayActivity`, a see-through activity with
  `FLAG_SECURE`. When the app is locked it shows the app's own unlock screen first; the screen text
  read before the unlock waits in memory (already cut down to token candidates) until the unlock
  finishes. Closing it scrubs and locks like leaving any screen.

The assistant session draws nothing itself (its window is left empty and hidden); this was chosen
over drawing inside the session window because the session window's origin and insets are not under
the app's control, a window the app owns can be measured against the screen, and the lock screen
needs an activity anyway.

Encrypting. The overlay layer has an "Encrypt a message" quick action that opens the app's Compose
screen, from where the token is copied. Writing into other apps' fields still happens only through
the keyboard action bar and the selection menu above. Nothing writes into another app on its own.

Where plaintext exists. In memory only, in `OverlayState` (the plan) for as long as the overlay is up;
in a notification of ours (for the notification source) until it times out (2 minutes), is dismissed,
or the app locks, the screen goes off or the app is left. It is never written to disk or logged
(`ScreenNode`, `OverlayPlan` and friends keep their text out of `toString`). The clipboard rule is
the usual one (marked sensitive, cleared after 30 seconds, best effort). `FLAG_SECURE` keeps the
overlay out of screenshots and screen recordings. Locking, screen off, leaving into an unlock window
and the window passing all drop the plan: `OverlayState.plan` checks `SessionState.phase` on every
read, and `AppModel.scrubPlaintext` dismisses it.

The notification source is the only one that puts decoded text outside the app's own windows: in a
system notification. It is private on the lock screen (public version "Encrypted message", channel
visibility private), but anyone who can see an unlocked phone sees it, and the system keeps it until
it is cleared. The other app's own notification is untouched and still carries the ciphertext.

Threat tradeoffs. The assistant hands the app the whole screen's text for a moment: the app keeps
only what could hold a token and says so. The overlay permission lets the app draw over other apps;
the app draws only while a plan is up. Notification access lets the app read every notification's
text; only text containing the token prefix is processed and nothing is retained. A notification
listener, an overlay window and an assistant each need the person's choice on a system page, and
revoking it there stops the source (the Settings line then reads "permission missing").

Play policy. These permissions are sensitive: `SYSTEM_ALERT_WINDOW` and notification access are
subject to Play's permission and device-and-network-abuse policies, and the assistant slot to the
user-data policy. Declarations are drafted in [`play.md`](play.md). Approval is not guaranteed and
nothing here claims compliance that has not been verified by Google.

Not verified on a device: see [`../TODO.md`](../TODO.md).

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

Leaving the screen (the last started `SecureHostActivity` to stop, not a rotation) runs
`AppModel.scrub()` when the unlock timeout is Off or there is no lock:
key passwords, the compose draft and its sealed output, the open screen's input and opened text,
every text target (the selection menu's and the keyboard's own), the contacts' undo snapshots (they
hold barcode values and passwords) and key drafts. Then the lock is put back when there is one.
The keyboard (`BarcodeInputMethodService`) has its own `TextActions` from `AppModel.newTextActions()`,
so it cannot detach the selection menu's target, and it does not show an opened message while the
app is locked. Barcode values of stored keys stay in memory for the life of the process (they are
needed to open any message); the lock gates their use, it does not erase them.

## Unlock timeout

An opt-in setting, Settings, "Stay unlocked after leaving": Off (the default), 1, 5 or 15 minutes.
The rules live in `SessionState` (plain Kotlin, tested on the JVM in `UnlockTimeoutTests`); the
Android classes only report events to it.

~~~text
Off (default)  last host stops   -> scrub everything, lock at once
timeout set    last host stops   -> scrub plaintext now; keep "unlocked" and the key passwords;
                                    open a window of N minutes from this moment
               host starts       -> window cancelled, still unlocked
               deadline reached  -> full scrub (key passwords too) and lock
always, at once: Lock now, screen off, changing or removing the lock, storage reset, unreadable
                 storage; and a process that dies is locked when it starts again
~~~

- **What is scrubbed at leaving, what is kept.** At leaving, with a timeout set: drafts, the compose
  text and its output, the opened and revealed text, every text target (selection menu and
  keyboard), the undo snapshots of deleted contacts and keys, the key and password drafts. Kept
  until the deadline: the "unlocked" state and the in-memory key passwords, so the keyboard and the
  selection menu can still encrypt and decrypt for keys whose password was entered earlier.
  Clipboard auto-clear is unchanged (30 seconds, only if the clip is still ours).
- **The deadline is fixed.** It is measured from the moment the last host stops. Using the keyboard
  or the selection menu inside the window does not extend it: predictable beats clever here.
- **One source of truth.** `SessionState` holds the only deadline. `phase` is evaluated against it on
  every read, and the full lock (scrub, key passwords, `Locked`) happens at that read if the
  deadline has passed, so no code path (the app, the selection menu, the share target, the keyboard,
  a timer that was late) can see `Ready` after it. A scheduled timer is only a prompt so the lock
  happens even if nobody reads.
- **Not bypassable.** The clock is monotonic (`SystemClock.elapsedRealtime` on Android, which keeps
  counting in deep sleep and ignores the wall clock; the platform's monotonic time source
  elsewhere), so setting the date or time changes nothing. A clock reading earlier than the start
  fails closed (locked). Rotation does not count as leaving. Several entry points are counted:
  only the last one to stop opens the window, and any start cancels it, so share-to-app or app to
  selection menu cannot open a window while one is in front. Every arm and cancel bumps a
  generation; a timer that was queued before a cancel, a lock or an unlock does nothing when it
  fires, so it cannot lock a newer unlock early or restart an old window.
- **Never persisted.** The deadline and the unlocked state live only in memory. Only the person's
  choice is stored (in the sealed settings; an unknown or missing value reads as Off, never as a
  longer window). A killed process starts locked.
- **Screen off** is a broadcast that cannot be declared in the manifest, so `BarcodeApplication`
  registers a receiver for `ACTION_SCREEN_OFF` for the life of the process (not exported; no new
  permission) and calls `session.screenOff()`. Android never calls `onTerminate` on a device; the
  receiver goes away with the process, and `onTerminate` unregisters it where it is called.
- **Changing the lock** always locks, in the foreground or with a window open: the person types
  the new password to get back in, and anything held under the old one (key passwords, an open
  window) is dropped.

### Threat tradeoff

During an open window the phone is unlocked as far as this app goes: anyone who can bring the app
to the front (or reach the keyboard or selection menu) in that window can read messages for keys
whose password is held, encrypt as the person, and use any key without a password, with no prompt.
Key passwords sit in this process's memory for the whole window instead of vanishing the moment the
app leaves. An attacker who can read the process's memory (a rooted or compromised device) gets
them for longer. Plaintext on screen is gone as soon as the app leaves; only passwords and the
unlocked flag outlive that.

Why this is acceptable, opt-in: the device's own screen lock still stands between a stranger and
the app (and the screen-off rule re-locks the moment the phone is put down), the window is bounded,
and the only alternative that makes the keyboard usable is to have no lock at all.

Why 15 minutes is the cap: it is long enough to cover a conversation (read, reply, read) and short
enough that a forgotten phone does not stay open for an afternoon. There is no "until restart" or
"forever" choice and no free-form value; a larger number would need a new decision recorded here.

Off is the default and stays the default: nothing changes for anyone who does not turn it on, and
anyone who wants the strongest behaviour keeps it. Nothing new is requested from Android.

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

The unlock window's rules are tested on the JVM with a fake monotonic clock and timer; what is not
exercised is the Android wiring: that `onStart` and `onStop` arrive in the order assumed across
two of the app's activities, that the screen-off broadcast reaches the registered receiver and
locks before the keyboard is used, that `elapsedRealtime` behaves across deep sleep, and that the
queued timer runs on the main looper while the app is in the background. They need a device.

The three text entry points are thin over `:shared` and their decisions are tested (`TextTests`,
`TextUiTests`, `ImeFieldPolicyTest`), but the Android classes themselves are only compiled and
linted: `ProcessTextActivity`, `ShareActivity`, `BarcodeInputMethodService` and
`InputConnectionTarget` need a device to prove the system really starts them with the extras
assumed, that `getTextBeforeCursor` and `setSelection` behave as assumed in other apps' editors,
that `EXTRA_PROCESS_TEXT` replaces the selection in the common editors, and how the keyboard looks.


The camera path (CameraX binding, ML Kit, the permission prompt, torch) needs a device or emulator
with a camera and is not exercised by CI. It is kept thin: the decisions are in `ScanLogic.kt` and
tested; the rest only wires them to the platform.

The on-screen decrypting classes (`OverlayHost`, `OverlayActivity`, `OverlayPresenter`,
`AssistSession`, `AssistReader`, `NotificationWatcher`, `NotificationPoster`, `AndroidSources`) are
only compiled and linted. What is tested: the planner, the open-limit rule, locking and scrubbing,
the settings Acts and section (`OverlayTests`, `OverlayUiTests`), the assist geometry
(`AssistGeometryTest`) and the manifest permission list. Everything that needs the system to bind a
service, grant a role or draw a window is listed in [`../TODO.md`](../TODO.md).
