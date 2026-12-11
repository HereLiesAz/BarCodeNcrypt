# Release process: Play Store

The runbook for producing a signed `.aab` and pushing it through the Play Console. How the build
is put together is in [`android.md`](android.md).

## 1. Generate the upload keystore (one-time, kept out of the repo)

~~~sh
keytool -genkey -v \
  -keystore barcodencrypt-upload.jks \
  -alias barcodencrypt-upload \
  -keyalg RSA -keysize 4096 \
  -validity 10000 \
  -storetype JKS
~~~

Keep `barcodencrypt-upload.jks` in a password manager or hardware key, not in the repo.
`*.jks`, `*.keystore` and `keystore.properties` are in `.gitignore`.

## 2. Local signed builds

Put a `keystore.properties` next to `settings.gradle.kts` (git-ignored):

~~~properties
storeFile=/absolute/path/to/barcodencrypt-upload.jks
storePassword=...
keyAlias=barcodencrypt-upload
keyPassword=...
~~~

Then:

~~~sh
./gradlew :app:bundleRelease
# app/build/outputs/bundle/release/app-release.aab
~~~

`app/build.gradle.kts` also reads `KEYSTORE_PATH`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` and
`KEY_PASSWORD` from the environment, and `local.properties`. With none of them the release build
is signed with the debug key and Play will reject it.

## 3. Version

`version.properties` holds the version. Nothing changes it during a build. Before a release:

~~~sh
./gradlew bumpVersionBuild    # versionCode + 1; commit version.properties
~~~

Edit `versionMajor`, `versionMinor` and `versionPatch` by hand for a new `versionName`.

## 4. Release workflows

The workflows requested in `.github/workflow-request.yml` run centrally in `HereLiesAz/workflows`
and build this repository with the Gradle wrapper (module `app`, `bundleRelease` and
`assembleRelease`). Signing arrives through the environment variables above. No Firebase or
Google services file is needed.

## 5. Play Console: first submission

These cannot be automated; do them once per app.

1. **Create app.** Bundle ID `com.hereliesaz.barcodencrypt`.
2. **Data safety form.** The app collects and shares nothing:
   - No data collected, no data shared.
   - Contacts (names the user types), barcodes, ratchet state and opened messages are stored on
     device only, sealed with a key held in the Android Keystore.
   - The camera is used to read barcodes; frames are processed on device with the bundled ML Kit
     model and never stored or sent.
   - No account, no analytics, no ads. The app declares no network permission.
3. **Permissions.** Only `CAMERA`. No accessibility service, autofill, overlay or foreground
   service declarations are needed.
4. **Content rating.** Fill the questionnaire; the app has no user-generated content shown to
   other users.
5. **Target audience.** Adults.
6. **Privacy policy URL.** Required. It must say: local-only storage, the camera is used only to
   read a barcode, nothing is collected or shared.
7. **Store listing assets.** A 512 px icon (export the launcher icon), a 1024x500 feature graphic,
   at least two phone screenshots (note `FLAG_SECURE` blocks screenshots on the device; use a
   debug build or the emulator's capture), a short description (80 characters) and a full one.

## 6. Rollout

1. **Internal testing** with one to three testers on two devices. Verify:
   - First run: onboarding, optional lock.
   - Add a contact, scan a barcode (grant, deny and allow-later paths), type one instead.
   - Encrypt on one device, open on the other with the same barcode.
   - Restart the app: contacts and keys remain; a key made with a password asks for it once.
   - Lock and unlock; the app locks when it leaves the screen.
2. **Closed testing**, then **open testing**, then **production** once crash rates are healthy.
