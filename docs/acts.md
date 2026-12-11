# The Acts model

Every user-facing operation in `:shared` is a Conveyance `Act`. The UI renders from Acts; it does
not own logic. Conveyance version: 0.5.8 (`conveyance-core`, `conveyance-compose`).

## Layers

~~~text
ports/   small interfaces the UI depends on (ContactBook, LockStore, AppSettingsStore,
         Clipboard, BarcodeScanner) + memory-only implementations
state/   plain Kotlin holders (no ViewModel, no DI): SessionState, ContactsState,
         ComposeState, OpenState. Compose-runtime snapshot state for what the UI reads,
         coroutines for work, constructor-injected dependencies.
acts/    Act construction: one class per area, built once from a holder. Gates read the
         holder live, so an Act never needs rebuilding when state changes.
ui/      conveyance-compose rendering: ActFace/ActControl/Field/Screen, the screens, theme.
AppModel wires all of it; App(model) is the root composable; platforms build the model.
~~~

The crypto package is reached only through `SecureChannel` and `PasswordLock`. Heavy work
(Argon2) runs on an injected dispatcher, never on the caller's.

## Rules followed

- **Every Act declares what it does.** `alter`, `create`, `destroy`, `send`, `reveal`, `enter`.
  Destruction (delete contact, delete key) always carries an inverse (`create`); the Ghost
  residue in `Collection` is the undo. There is no confirmation dialog anywhere.
- **Gates have addresses.** Every `Gate.livesAt` is an element that is composed on the same
  screen: a `Field` for input gates, the scan control for the key gate, the encrypt control for
  the "sealed message" gate. A blocked Act therefore escorts the person to what unblocks it.
- **One Heroic Act per screen.** Home: open. Onboarding: set the lock. Unlock: unlock. Compose:
  encrypt. Open: open. Key screen: save key. Contacts and Settings have none.
- **Navigation is `Act.enter`** with `Place.from(...)` growing out of the element that was
  touched; Home is `Place.root`. Back is the framework's Return (`Places`), surfaced by
  `ReturnControl` where the platform has no Back.
- **Chrome does not instruct.** Labels name things (`Open`, `Compose`, `Keys`). Failures are
  said on the Act itself through its `Refused` state, not by a toast.
- **Presentation by Act emphasis.** `ActFace` styles from `ActScope.emphasis` (the resolved
  level) with scale, inversion and stroke. Colour is one hue, black to bone.
- **Reduced motion.** The host reads the platform; Settings can force it on; tests pass it.

## Inventory (audit items 1-27) and where they went

| Audit | Act(s) |
|---|---|
| 1 Decrypt | `message.open` (in-app paste). In-place decrypt arrives with the text seam (phase 6). |
| 2 Encrypt in place | phase 6 |
| 3, 4, 27 Compose, copy, options | `message.encrypt`, `message.copy`, `compose.to.*`, `compose.ttl.*`, `compose.opens.*`; defaults in settings |
| 5-8 Scan, add key | `key.scan`, `key.scan.password`, `key.save`; sequences are gone, a password is typed or scanned |
| 9 Delete key | `key.delete.*` with inverse `key.restore.*` |
| 10 Reset counter | removed: the open count is enforced by the channel, not edited |
| 11, 12 Contacts | `contact.add`, `contact.rename`, `contact.delete.*` with inverse `contact.restore.*` |
| 13 App association | not modelled (belongs to the text seam) |
| 14, 15, 21, 25, 26 | removed (key exchange, password fill, Google sign-in, autofill, Try It) |
| 16-20 | permissions are resolved inside the platform seam (`ScanResult.PermissionDenied`) |
| 22-24 Lock | `onboarding.lock`, `onboarding.decline`, `lock.unlock`, `settings.lock.set/change/remove/now` |

## Opening a message

`OpenResult` maps to `OpenView`, one distinct presentation each, and to a coarse `Refusal` so the
Act itself reports failure honestly:

| OpenResult | OpenView | Refusal |
|---|---|---|
| Opened | text, sender, opens left, Hide | (settles) |
| NotAMessage | "Not a BarCodeNcrypt message" | Invalid |
| Expired | "Expired" | Expired |
| Exhausted | "Opened as many times as its sender allowed" | Denied |
| NoMatch | "No stored key opens this", how many keys were tried, a way to Keys | Denied |
| (storage error) | "Stored keys could not be read" | Interrupted |

A password the sender used and the device did not store can be supplied on the open screen; it is
tried with every stored key.

## Platform seam: scanning

`BarcodeScanner.scan()` returns `Scanned | Cancelled | PermissionDenied | Unavailable`, and may
draw its own surface (`Surface()`), which `App` places above everything. Desktop uses
`ManualEntryScanner` (type or paste the value). The Android camera implementation is a later phase.

## Verification

- Unit tests (`shared/src/desktopTest`): every Act's gates and outcomes, every state holder,
  all five `OpenResult` presentations, the manual scanner.
- Compose UI tests (`compose.uiTest`, desktop): first run, lock, contacts, compose, open. Each
  also runs `Conscience.audit(registry.auditFrame(...))` and fails on any `Severity.Error`
  (proven defects: dead-end gates, unreachable Acts, contested addresses). Warnings (idle
  workers) are not asserted on.
- `conveyance-auditor` is not run in CI: it is JVM-only and calls an LLM, which needs an API key
  and costs money per run. The in-process `Conscience` check above is what runs.

## Known gaps

- Elements are not yet declared with four jobs; Conscience reports idle-worker warnings.
- Conveyance's compose binding does not yet emit its own accessibility semantics beyond Offer's;
  fields carry content descriptions and Acts carry roles and state descriptions.
- The plaintext screen has no `FLAG_SECURE` equivalent yet (Android window flag, phase 6).
- No attempt limiter on the unlock screen beyond Argon2 cost.

## Conscience and stacked places

`Places` keeps the place beneath the top one composed. The audit frame counts the gates of every
Act that is offered, including those of the occluded place beneath, but counts only the top
place's elements as present. A gate that resolves on the place beneath therefore reads as a
proven `DeadEnd` while the place above is showing. The contact screen test excludes that one
resolver (`contact.new.name`, on the contacts list) for this reason. It is an artifact of the
frame, not a defect of the screen, and is worth reporting to Conveyance.

## Data layer

The desktop entry point still runs on memory-only stores. Wiring `openDesktopDataLayer` is not a
drop-in: the data layer never stores key passwords, identifies barcodes by `Long` ids, has no
restore for a deleted contact or key, and has sessions with a foreign key to its own contacts, so
mixing its session store with an in-memory contact book would violate that key. A `ContactBook`
adapter over `ContactRepository`/`BarcodeRepository` is the next step.
