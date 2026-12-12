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
| 1 Decrypt | `message.open` (in-app paste); `text.decrypt` for text in another app (selection menu, keyboard) |
| 2 Encrypt in place | `text.encrypt`, with inverse `text.restore` |
| 3, 4, 27 Compose, copy, options | `message.encrypt`, `message.copy`, `compose.to.*`, `compose.ttl.*`, `compose.opens.*`; defaults in settings |
| 5-8 Scan, add key | `key.scan`, `key.scan.password`, `key.save`; sequences are gone, a password is typed or scanned |
| 9 Delete key | `key.delete.*` with inverse `key.restore.*` |
| 10 Reset counter | removed: the open count is enforced by the channel, not edited |
| 11, 12 Contacts | `contact.add`, `contact.rename`, `contact.delete.*` with inverse `contact.restore.*` |
| 13 App association | removed: with no accessibility service there is no per-app state; the person chooses the entry point |
| 14, 15, 21, 25, 26 | removed (key exchange, password fill, Google sign-in, autofill, Try It) |
| 16-20 | permissions are resolved inside the platform seam (`ScanResult.PermissionDenied`) |
| 22-24 Lock | `onboarding.lock`, `onboarding.decline`, `lock.unlock`, `settings.lock.set/change/remove/now`; `settings.unlock.Off/One/Five/Fifteen` (how long it stays unlocked after leaving) |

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
`ManualEntryScanner` (type or paste the value). Android uses `CameraScanner` (see
[`android.md`](android.md)).

## Verification

- Unit tests (`shared/src/desktopTest`): every Act's gates and outcomes, every state holder,
  all five `OpenResult` presentations, the manual scanner.
- Compose UI tests (`compose.uiTest`, desktop): first run, lock, contacts, compose, open. Each
  also runs `Conscience.audit(registry.auditFrame(...))` and fails on any `Severity.Error`
  (proven defects: dead-end gates, unreachable Acts, contested addresses). Warnings (idle
  workers) are not asserted on.
- `conveyance-auditor` is not run in CI: it is JVM-only and calls an LLM, which needs an API key
  and costs money per run. The in-process `Conscience` check above is what runs.

## The text seam

`TextTarget` (`text/TextTarget.kt`) is "a piece of text somewhere else": `editable`, `read()` (text
and selection, or null when unreadable) and `replace(start, end, with)`. The platform implements
it: `StagedTextTarget` (the selection menu hands over a string and takes one back),
`InputConnectionTarget` (the keyboard), and a fake in the tests. `TextActions` is the holder: it
works on the selection, else all of the text, re-reads the target before every operation, and
answers with a `TextResult` that is always honest. `TextActs` holds the Acts. It is separate from
`ComposeState`/`OpenState`, so a draft being written in the app is never disturbed.

| Act | Verb | Gates (all at always-composed elements) | Inverse |
|---|---|---|---|
| `text.encrypt` | alter `text.selection/content` | `text.recipient` at recipients, `text.present` and `text.keypassword` at the source | `text.restore` |
| `text.restore` | alter `text.selection/content` | `text.restorable` (something was written and is still there) at the source | |
| `text.decrypt` | reveal the reading area | `text.token` (a token is in the text) at the source | `text.hide` |
| `text.replace` | alter `text.selection/content` (plaintext over the token) | `text.revealed` at the reading area | `text.restore` |
| `text.copy.sealed`, `text.copy.plain` | send, `crossesNetwork = false` | `text.sealed` / `text.revealed.copy` | |
| `text.to.<id>`, `text.ttl.*`, `text.opens.*` | alter the draft | | |

No confirmation dialogs: encrypting in place is undoable, not confirmed. Undo refuses (and says
`CannotRestore`) when the text there is no longer what was written, so it never overwrites an edit.

| TextResult | Words | Refusal |
|---|---|---|
| `Encrypted` | Encrypted | (settles) |
| `Opened` | the message, sender, opens left | (settles) |
| `Unopened(NotAMessage / Expired / Exhausted / NoMatch)` | as the Open screen | Invalid / Expired / Denied / Denied |
| `Replaced`, `Restored`, `Copied` | said | (settle) |
| `NotEditable(token)` | cannot be changed; copy the token | settles when a token was sealed, else Denied |
| `AppLocked`, `SetupNeeded` | open the app | Denied |
| `NoKeys`, `NoRecipient`, `NothingSelected` | said | Invalid |
| `KeyPasswordRequired` | the key needs its password | Denied |
| `Unreadable`, `Failed` | text or stored keys could not be read | Interrupted |
| `CannotRestore` | the text has changed | Conflicted |

`TokenFinder` finds the token: a selection that is a token is taken whole (line breaks tolerated);
otherwise the first `~BCE1~` and the URL-safe base64 after it. `ProcessTextPlan` and `ShareRouting`
choose the action for the selection menu and the share target. `TextApp` and `TextScreen` render
the Acts for the selection menu, unlocking first when needed; the share target reuses `App`.

## On-screen decrypting

`overlay/` in `commonMain` is the pure half: `ScreenNode` (text, bounds, editable) in,
`OverlayPlan` out (`OverlayPlanner`), `OverlayState` holding the plan for the life of the overlay,
and `SourceStatus` joining each source's opt-in (settings) to the platform's permission.
Opening goes through `TextActions` (`TextActionsOpener`), so the outcomes are the ones in the
table above (Opened, NotAMessage, Expired, Exhausted, NoMatch, NoKeys), and a token that carries an
open limit is never opened by the planner: it is a `TapToOpen` panel, and `OverlayState.tap` opens it
once. The panels are drawn by `OverlayLayer`, plain composables over the shared theme (they are a
view of plaintext, not a place, so they offer no Acts).

Settings, "On-screen decrypting" (Android only; hidden where `OnScreenSources.supported` is false).
For each of the three sources:

| Act | Kind | Target element | Gate |
| --- | --- | --- | --- |
| `settings.source.overlay` / `.assistant` / `.notifications` | alter `source.<id>` | `settings.source.<id>` | none; the person's opt-in only |
| `settings.source.<id>.grant` | alter `granted` of `permission.<id>` | `settings.source.<id>` | `settings.source.<id>.on` (the source is on), resolving at the same element, which is always composed |

The grant opens the system page; it is Refused (Unreachable) when the page cannot be opened. The
state line (off, permission missing, ready) is read-only text and has no Act.

## Known gaps

- Elements are not yet declared with four jobs; Conscience reports idle-worker warnings.
- Conveyance's compose binding does not yet emit its own accessibility semantics beyond Offer's;
  fields carry content descriptions and Acts carry roles and state descriptions.
- `FLAG_SECURE` is set by every Android activity and the keyboard window (`docs/android.md`); desktop has no equivalent.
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

## Text actions are single-flight

`TextActions` runs one operation at a time. While `encrypt`, `decrypt`, `replaceWithPlain` or `undo`
is in flight `busy` is true, a second call returns `TextResult.Busy` without doing anything, and the
Acts `text.encrypt`, `text.decrypt`, `text.replace` and `text.restore` carry the gate `text.idle`
(at the source text), so their controls are blocked rather than queued. The keyboard disables its
buttons for the same period.

Each operation captures the target and a generation number (bumped by every `attach` and `detach`)
before it first waits, and checks both after every wait (reading the field, sealing or opening,
writing). If the field was detached or replaced meanwhile it writes nothing, reveals nothing and
records nothing for the new target. `replaceWithPlain` writes only when the whole token that was
opened (not just its prefix) is still at the place it was found.

## Unreadable storage and the reset

`SessionState.Phase` has two phases beyond the usual: `Unreadable` (the stored lock or settings
cannot be read, or the platform could not open storage at all) and `Wiped` (after the reset). A
stored lock always means `Locked`; unreadable settings are never turned into defaults.

`storage.reset` is the one Act that destroys something no inverse can bring back: everything stored
on the device. It is an `alter` of `storage.contents` that declares no inverse (so it reads as
irreversible and heavy), gated by `storage.confirmed`, which resolves at the `storage.confirm`
field and holds only while the person has typed `ERASE`. There is no confirmation dialog, in line
with the rest of the model: the gate is the deliberate step. It is offered only on the unreadable
screen, and `resetStorage` refuses to run in any other phase.

## Locking scrubs memory

`SessionState.lockNow` calls `AppModel.scrub()`, and so does leaving the screen on Android. It
clears: key passwords on the contact book and on the pairings in `ContactsState`; the undo
snapshots for deleted contacts and keys (`removedContacts`, `removedPairings`: they hold barcode
values and passwords, so an undo after a lock answers `Expired`); the key drafts; the compose draft
and sealed output; the open screen's input, extra password and opened text; every `TextActions`
(the selection menu's and any made with `AppModel.newTextActions()`); the lock and reset drafts.
A deliberate lock also clears decrypted text from the clipboard; leaving the app does not.

Both entry points run on the real data layer (`createAndroidDataLayer`, `openDesktopDataLayer`),
through `RoomContactBook`, `SealedLockStore` and `SealedSettingsStore`; see
[`data/storage.md`](data/storage.md). The memory-only ports in `ports/InMemory.kt` are for tests.
