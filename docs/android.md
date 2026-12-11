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
    scanner/
      ScanLogic.kt            ScanPlan, ScanDebounce: pure decisions, JVM-tested
      CameraPermissionHost.kt the RequestPermission launcher behind a small interface
      CameraScanner.kt        BarcodeScanner port: one suspend call, one result
      CameraScreen.kt         preview, rationale and denied screens, the frame analyzer
  src/main/res/               black theme (no splash flash), adaptive + monochrome icon, strings
  src/test/kotlin/...         ScanLogicTest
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
| Activities | one, `MainActivity`, the launcher | No services, receivers, providers or overlays of our own |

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

## Persistence

See [`data/storage.md`](data/storage.md). `createAndroidDataLayer` builds the Room database
(`barcodencrypt.db`), the Keystore-wrapped data key, and the sealed `lock.sealed` and
`settings.sealed` files in `filesDir`. Key passwords are never written; they are held in memory by
`RoomContactBook` and the compose screen asks for them again when absent.

## Versioning

`version.properties` is the source: `versionName` is `versionMajor.versionMinor.versionPatch`,
`versionCode` is `versionBuild`. No build task changes it. To move the version code on:

~~~
./gradlew bumpVersionBuild     # edits version.properties; commit the change
./gradlew :app:bundleRelease -PversionBuild=42   # one-off override, file untouched
~~~

## Release builds

~~~
./gradlew :app:assembleRelease     # app/build/outputs/apk/release/
./gradlew :app:bundleRelease       # app/build/outputs/bundle/release/app-release.aab
~~~

Signing values are read, first found wins, from the environment (`KEYSTORE_PATH`,
`KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`), then `keystore.properties` (`storeFile`,
`storePassword`, `keyAlias`, `keyPassword`), then `local.properties`. If any of the four is missing
the release build is signed with the debug key, so it builds without secrets (CI does this) and
Play rejects it. R8 and resource shrinking are on for release.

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

The camera path (CameraX binding, ML Kit, the permission prompt, torch) needs a device or emulator
with a camera and is not exercised by CI. It is kept thin: the decisions are in `ScanLogic.kt` and
tested; the rest only wires them to the platform.
