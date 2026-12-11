# Play Console preparation

Answers and drafts derived from the code as it is. Where a form asks something this page does not
settle, a person decides. The build and signing runbook is [`release.md`](release.md); how the
manifest is put together is in [`android.md`](android.md).

## Facts the answers rest on

From `app/src/main/AndroidManifest.xml` and the code:

- Application id `com.hereliesaz.barcodencrypt`; `minSdk` 26, `targetSdk` 37.
- Permissions: `CAMERA` only. `INTERNET` and `ACCESS_NETWORK_STATE` are removed from the merged
  manifest, and CI fails if `INTERNET` returns. Cleartext traffic is off. There is no network
  code.
- No accessibility service, no overlay (`SYSTEM_ALERT_WINDOW`), no foreground service, no
  autofill service, no contacts access, no notifications, no receivers, no providers.
- `allowBackup="false"`, with extraction and backup rules excluding every domain.
- Components: `MainActivity` (launcher), `ProcessTextActivity` (text-selection menu),
  `ShareActivity` (share target, `text/plain`), `BarcodeInputMethodService` (optional keyboard,
  bound by the system).
- Barcodes are read on the device with the bundled ML Kit model (no download at run time).
- No account, no analytics, no ads, no crash reporter, no third-party SDK that sends data.
- The app window is `FLAG_SECURE`: it cannot be screenshotted by the system. Take store
  screenshots from a debug build or an emulator capture.

## Data safety form

| Question | Answer | Basis |
| --- | --- | --- |
| Does your app collect or share any of the required user data types? | **No** | Nothing leaves the device; no network permission |
| Is all of the user data collected by your app encrypted in transit? | Not applicable (no data collected or transmitted) | |
| Do you provide a way for users to request that their data be deleted? | Not applicable; data is local only and removed by clearing storage or uninstalling | |
| Camera | Not collected: frames are processed on the device to read a barcode and are not stored or sent | Google treats data processed only on the device as not collected |
| Contacts | Not accessed. A "contact" is a name the user types | |
| Messages, files, app activity, location, identifiers, financial, health | Not collected | |
| Security practices: data encrypted at rest | Describe in the free text (see below) if asked; stored values are sealed with AES-256-GCM under a Keystore-held key | `docs/data/storage.md` |
| Plaintext metadata | Contact names, key labels and timestamps are stored unsealed on the device only; say "sensitive values encrypted", not "database encrypted" | `docs/data/storage.md` |
| Clipboard | Decrypted text copied by the person is marked sensitive and cleared after 30 seconds (best effort) | `docs/android.md` |
| Release signing | Release workflows must pass `-Prelease.requireSigning=true` so a debug-signed bundle cannot be produced | `docs/android.md` |
| Independent security review | No | None has been done |

Say in the free text, if there is a field for it: contacts, keys, ratchet state and opened messages
are stored only on the device, sealed with a key held in the Android Keystore, excluded from backup
and device transfer.

The input method: Android shows its own "this input method may collect the text you type" warning
when the keyboard is enabled. The listing and privacy policy should say the keyboard reads a field
only when a button is pressed, and sends nothing anywhere.

## App content declarations

- **Permissions**: the camera. No sensitive-permission declaration (accessibility, overlay,
  foreground service, all-files, SMS, call log, location) applies.
- **Target audience**: adults (18 and over). Not designed for children.
- **Ads**: none. **News app**, **government app**, **financial features**, **health**: no.
- **Content rating (IARC)**: the app has no violence, sexual content, language, gambling,
  controlled substances, or user-to-user features of its own: it makes no network connection and
  hosts no content. It lets a person encrypt text that they then send through other apps. Answer
  the questionnaire for what the app itself does; if a question asks whether users can exchange
  content with each other through the app, answer no, and state that the text travels through
  other apps. Expect an "Everyone"-level rating. A person confirms the answers.
- **Export compliance**: the app uses strong cryptography (AES-256, X25519, Argon2id). The Console
  asks you to confirm compliance with US export laws; a person makes that declaration.
- **Financial, health, VPN, ads ID declarations**: not applicable.

## Store listing drafts

Voice: monochrome, dramatic, dry irony. Edit freely; do not add claims the app cannot back.

**App name** (30): `BarCodeNcrypt`

**Short description** (80 characters or fewer):

~~~text
A barcode is the key. Whoever scanned it can read the message.
~~~

(62 characters.) Alternative: `Encrypt messages with a barcode only you two have scanned.` (58 characters.)

**Full description** (4000 characters or fewer):

~~~text
Two people agree on a barcode. That is the entire ceremony.

A barcode from a book, a receipt, a printed card. You both scan it, and from then on it is the key.
Write a message, receive a long string of characters, and send it through any chat app that has
never heard of you. The other person pastes it back here, and the barcode answers.

How it behaves

- No account. No server. No internet permission at all. The app cannot phone home because it was
  not given a phone.
- Every message gets its own key. Replies renew the keys as the conversation goes.
- Set a message to expire, or to open once, three times, ten. After that it is gone, and the app
  says so rather than pretending.
- Add a password to a barcode when the barcode alone is too easy to guess. The barcode is a shared
  label; the password is the secret.
- Select text in any app and choose "Encrypt / decrypt with BarCodeNcrypt", or share text to it.
  An optional action-bar keyboard is there if you want one. It is not a typing keyboard and says
  so. No accessibility service. No overlay. Nothing watches your screen.
- The camera reads barcodes on the device and keeps nothing. If you would rather not, type the
  value.
- Screenshots and recents thumbnails of your messages are blocked. A local lock is optional.

What it will not do

It will not protect a message from someone who knows your barcode and password, or from a barcode
anyone can guess. Expiry and open counts are enforced by this app on the receiving phone; they
bind an honest client, not a determined one. Nothing is backed up, so a lost phone is a lost key.

Black and white, mostly. It is a tool, not a personality.
~~~

**Release notes, first release** (500): `First release. Scan a barcode, write a message, send the
result anywhere.`

## Manual checklist

Nothing below can be done by the repository. A person must:

1. **Privacy policy URL.** Required by the Console. Host a page that says: stored only on the
   device; the camera reads barcodes and keeps nothing; nothing is collected, shared or sent; no
   network permission; the optional keyboard reads text only when a button is pressed. (The
   Terms of Service are in `docs/TERMS_OF_SERVICE.md`; a privacy policy is a separate document.)
2. **Create the app** in the Play Console with the application id above, and enrol in Play App
   Signing.
3. **Upload keystore and signing values** for the central workflows (`android-play-release`,
   `android-github-release`), as described in [`release.md`](release.md). Without them the release
   build is signed with the debug key and Play rejects it.
4. **Assets**: a 512 x 512 px icon (export the launcher icon), a 1024 x 500 px feature graphic,
   at least two phone screenshots (see the `FLAG_SECURE` note), and optionally tablet screenshots.
5. **Fill in** the Data safety form, App content declarations, content rating questionnaire,
   target audience, and the export-compliance statement from this page. Check each answer.
6. **Verify on real devices before any rollout**: camera scanning (grant, deny, allow later),
   the selection menu in several apps, the share target, enabling and using the keyboard, lock and
   unlock, restart persistence (`TODO.md`). Verify the release APK's native libraries meet the
   16 KB page size requirement for target SDK 37 (ML Kit ships native code).
7. **Internal testing track first**, one to three testers on two devices, then closed testing,
   then open testing, then production once crash rates are healthy.
8. **Bump the version** (`./gradlew bumpVersionBuild`, commit `version.properties`) for each
   upload; Play refuses a repeated version code.
