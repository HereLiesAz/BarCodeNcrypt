# Wire format and protocol, version 1

This describes what `shared/src/commonMain/kotlin/com/hereliesaz/barcodencrypt/crypto/` does.
Where this page and the code disagree, the code is right and this page is a bug. Names in
backticks are the code's. The only primitive implementation is `JvmCryptoProvider`
(`jvmCommonMain`), shared by Android and desktop.

There is no earlier format to be compatible with. A token from the legacy app (`~BCEv5~`,
`~BCEv6~`) is not recognised and is reported as "not a message".

## 1. Primitives

| Use | Primitive | Source |
| --- | --- | --- |
| Password stretching | Argon2id, version 0x13 | BouncyCastle |
| Key derivation | HKDF-SHA256 (RFC 5869) | BouncyCastle |
| Key agreement | X25519 (RFC 7748); the all-zero result is rejected | BouncyCastle |
| Message encryption | AES-256-GCM, 12-byte random nonce, 128-bit tag | platform JCA |
| Hash | SHA-256 | platform JCA |

`CryptoProvider` is the whole surface the protocol uses. The protocol code is in common code and
knows nothing about the JVM.

## 2. Token

~~~text
~BCE1~<base64url(header || sealed)>
~~~

- The prefix is the six characters `~BCE1~`.
- Base64 is the URL-safe alphabet (`A-Z a-z 0-9 - _`), no padding.
- Whitespace anywhere after the prefix is ignored on parse, because chat clients wrap long lines.
  Leading and trailing whitespace around the whole token is trimmed.
- `sealed` is `nonce(12) || ciphertext || tag(16)`, so it is at least 28 bytes.
- `Envelope.parse` returns null (never throws) for a missing prefix, bad base64, a bad header, or a
  `sealed` part shorter than 28 bytes.

## 3. Header

Big-endian. The exact encoded bytes are the AES-GCM associated data, so changing any bit of the
header, including the optional fields, fails authentication.

| Offset | Size | Field | Notes |
| ---: | ---: | --- | --- |
| 0 | 3 | magic | ASCII `BCE` |
| 3 | 1 | version | `0x01`; anything else is rejected |
| 4 | 1 | flags | bit 0: TTL present. bit 1: open count present. Any other bit set is rejected |
| 5 | 16 | `sessionId` | random per session; also the Argon2 salt (section 4) |
| 21 | 32 | `dhPublic` | sender's current X25519 ratchet public key |
| 53 | 4 | `previousChainLength` | messages sent in the sender's previous sending chain (`pn`) |
| 57 | 4 | `messageNumber` | position in the current sending chain (`n`) |
| 61 | 8 | `ttlMs` | present iff flags bit 0; must be greater than 0 |
| next | 4 | `openCountMax` | present iff flags bit 1; must be at least 1 |
| next | 8 | `timestampMs` | sender's clock, milliseconds since the epoch, at seal time |

Sizes: 69 bytes with no flags, 77 with a TTL, 73 with an open count, 81 with both. Counters are
signed 32-bit on the wire and must be non-negative. A decoder throws `WireException` on bad magic,
version, flags, truncation, or an out-of-range field; `Envelope.parse` turns that into null.

Nothing in the header names a person. `sessionId` is random per session and is not derived from
the barcode.

## 4. Key derivation

### 4.1 Session key

Both people hold the same barcode value and optional password. For a session with id `sid`:

~~~text
material = u32(len(barcode)) || barcode || u32(len(password)) || password
           barcode, password: UTF-8 exactly as entered; an absent password is empty
stretched   = Argon2id(material, salt = sid, t = 3, m = 65536 KiB (64 MiB), p = 2, len = 32)
sessionKey  = HKDF-SHA256(ikm = stretched, salt = empty, info = "BCE1/session-key", len = 32)
~~~

The length prefixes mean no two (barcode, password) pairs can produce the same material by moving
a byte between them. No Unicode normalisation is applied: two devices that enter the same
visible text in different normal forms derive different keys and will not open each other's
messages.

`Argon2Params` defaults are the protocol's. Tests pass cheaper ones; a build that does is not
interoperable with one that does not.

### 4.2 Ratchet seeds

~~~text
responderSeed    = HKDF-SHA256(ikm = sessionKey, salt = empty, info = "BCE1/initial-dh", len = 32)
responderKeyPair = X25519(responderSeed)         // private key = seed, public key derived
~~~

The responder's first ratchet key pair is a function of the shared key. That is what lets the
initiator address a first message with no exchange.

### 4.3 Root and chain steps

~~~text
kdfRoot(rootKey, dhOut):
    out = HKDF-SHA256(ikm = dhOut, salt = rootKey, info = "BCE1/root", len = 64)
    newRootKey = out[0..32), chainKey = out[32..64)

kdfChain(chainKey):
    messageKey   = HKDF-SHA256(ikm = chainKey, salt = empty, info = "BCE1/message", len = 32)
    nextChainKey = HKDF-SHA256(ikm = chainKey, salt = empty, info = "BCE1/chain",   len = 32)
~~~

All info strings are ASCII. Field sealing in the database uses a separate info string,
`BCE1/field-seal` (see [`../data/storage.md`](../data/storage.md)); it is not part of the wire
protocol.

## 5. Ratchet

The Double Ratchet, keyed from the shared secret. State is immutable: every operation returns a
new `RatchetState` and the caller commits it only after the operation succeeded, so a forged
message cannot advance a chain.

State: `sessionId`, own DH key pair, the peer's latest DH public key (null on a responder that has
not heard yet), root key, sending chain key (null until the side can send), receiving chain key,
counters `sent`, `received`, `previousSent`, and the skipped keys.

### 5.1 Starting

~~~text
initiate(sid, sessionKey):               // the side that sends first
    responderPublic = public half of responderKeyPair
    self = fresh X25519 key pair
    (root, sendChain) = kdfRoot(sessionKey, X25519(self.private, responderPublic))
    state: dhSelf = self, dhRemote = responderPublic, sendChain set, no receiving chain

respond(sid, sessionKey):                // the side that receives first
    state: dhSelf = responderKeyPair, dhRemote = null, root = sessionKey, no chains
~~~

A responder cannot send before it has received (`encrypt` refuses with `IllegalStateException`).
If both people send first at the same time, each has started its own session with its own
`sessionId`; both sessions work and are kept.

### 5.2 Encrypting

~~~text
(nextChain, messageKey) = kdfChain(sendChain)
header = (sid, dhSelf.public, previousSent, sent, limits, now)
sealed = nonce(12, random) || AES-256-GCM(messageKey, nonce, plaintext, aad = header bytes) || tag
state' = sendChain = nextChain, sent = sent + 1
~~~

### 5.3 Decrypting

1. A message whose `sessionId` differs from the state's is refused.
2. If a skipped key matches `(dhPublic, messageNumber)`, open with it; on success remove it from
   the list. A skipped key is single-use.
3. Otherwise, if `dhPublic` differs from the stored remote key (or none is stored), this is a DH
   ratchet step: first stash every remaining key of the old receiving chain up to
   `previousChainLength`, then:

   ~~~text
   (root1, recvChain) = kdfRoot(root, X25519(dhSelf.private, header.dhPublic))
   fresh = new X25519 key pair
   (root2, sendChain) = kdfRoot(root1, X25519(fresh.private, header.dhPublic))
   previousSent = sent; sent = 0; received = 0; dhSelf = fresh; dhRemote = header.dhPublic
   ~~~

   An X25519 failure here (a low-order public key) returns "refused", not an exception.
4. A `messageNumber` below `received` (and not stashed) is a replay and is refused.
5. Stash the keys of every message in the receiving chain below `messageNumber`, then derive the
   message key and open. Only on success is the new state returned.

### 5.4 Skip window

`Ratchet.MAX_SKIP = 1000`. A message is refused if it would require skipping more than 1000
messages in one chain (`target - received > 1000`; a gap of exactly 1000 is accepted). The skipped
list is capped at 1000 entries; when it would exceed that, the oldest entries are dropped, so a
very late message beyond the cap can no longer be opened.

Skipped keys are stored in the state, which is sealed at rest. They have no age limit.

## 6. State codec

`StateCodec` serialises a `RatchetState` for storage. Version byte `0x01`, big-endian, then in
order: `sessionId`(16), own private key(32), own public key(32), remote public key as
`presence(1) [32]`, root key(32), send chain as `presence [32]`, receive chain as `presence [32]`,
`sent`(4), `received`(4), `previousSent`(4), skipped count(4) and per skipped key
`dhPublic`(32) `messageNumber`(4) `messageKey`(32). Presence is 0 or 1. Decoding throws
`WireException` for another version, a bad presence flag, truncation, trailing bytes, a negative
counter or more than 1000 skipped keys. `SecureChannel` reports that as `StorageCorruptException`:
damaged data, not a wrong password.

The blob contains private keys and message keys. It is only ever stored sealed
(`sealedState`).

## 7. SecureChannel

The one entry point. It owns session selection, key derivation, persistence and the limits.

**seal(pairing, text, limits)**: use the contact's most recently updated session that can send;
if none, make a random 16-byte `sessionId`, derive the session key, `initiate`. Encrypt, save the
state, return the token.

**open(token, candidates)**:

1. Not a well-formed token: `NotAMessage`.
2. If this exact message was opened before (matched by `messageId`, see 8), take the re-open path.
3. If the header carries a TTL and now is past `timestampMs + ttlMs` (saturating add): `Expired`.
4. For each candidate pairing whose contact already holds a session with this `sessionId`: decrypt
   with that session, and only that one. Failure is `NoMatch`.
5. Otherwise the sender started this session. For each candidate pairing, derive the session key
   with Argon2id and try `respond` plus decrypt. First success wins; none is `NoMatch`.
6. On success, cache the opened message, then save the advanced state (in that order, so a crash
   between the two leaves the token openable again rather than lost).

Cost control: Argon2 runs only for a session this device has not seen, once per candidate. A
failed derivation for a (session, contact, barcode, password) is remembered in memory (up to 256,
oldest forgotten first), so a forged or repeated token cannot make the device redo it. The memo is
not persisted.

### 7.1 Limits, opens and the tombstone

- **TTL**: expiry is `timestampMs + ttlMs` by the sender's clock. The first open is checked against
  the receiver's clock. Neither clock is verified and a timestamp in the future is not rejected.
- **Open count** (`openCountMax = N`): the first open counts as 1. Each re-open of the same token
  adds 1. When the count reaches N the entry becomes a **tombstone**: the cached plaintext is
  replaced by an empty array, and the count stays at N. A tombstoned token answers `Exhausted`.
  With `N = 1` the plaintext is never stored readable at all.
- **Re-opening** needs the same exact token. The cache entry holds `proof = SHA-256(header ||
  sealed)`; a token with the same header but other ciphertext gives `NoMatch` and does not change
  the count. The message key is gone after the first open, so the cache is the only way to show it
  again.
- A TTL on a cached message removes it at expiry (on the next re-open or `purgeExpired`, which the
  apps call at start). A tombstone without a TTL is kept.
- `opensRemaining` is `N - opens`, or null when there is no limit.

### 7.2 Results

`Opened(contactId, text, opensRemaining)`, `NotAMessage`, `Expired`, `Exhausted`, `NoMatch`.
`NoMatch` covers a wrong barcode, a wrong or missing password, and a tampered token; they are
deliberately not told apart. A `StorageCorruptException` is thrown, not returned, for unreadable
stored state.

Concurrency: one `Mutex` serialises every operation, so state is read, advanced and saved as a
unit.

## 8. Message identity

~~~text
messageId = SHA-256(sessionId || dhPublic || u32(messageNumber))[0..16)
~~~

computed from the unauthenticated header before decryption, so a forged copy of a known header
maps to the same entry. That is why the proof check exists: the forged copy fails the proof and
cannot spend the open count.

## 9. What this does not guarantee

- **Low-entropy barcodes can be guessed offline.** The token carries `sessionId` (the Argon2
  salt) and an authenticated ciphertext, which together let anyone holding a captured token test
  guesses at Argon2id speed (about 64 MiB and three passes per guess). A barcode printed on a
  product, or a short one, falls quickly. A strong password raises the cost; a barcode alone
  should be thought of as a shared label, not a secret. The app does not enforce a password.
- **The first flight is not forward secret until the first reply.** The responder's first ratchet
  key is derived from the shared key, so someone who later learns the barcode and password and
  holds the first token can read it. Forward secrecy starts once the responder has replied with a
  fresh key and the initiator has stepped to it.
- **One `SecureChannel` per store.** Two instances (or two processes) over the same
  `SessionStore` would both start from the same state and reuse a message key, and the store
  cannot detect it. `AppContainer` and the desktop `main` build exactly one.
- **No Unicode normalisation.** Barcode and password text is UTF-8 as typed or scanned.
- **Limits are advisory.** TTL and open counts bind an honest client. Someone who can read the
  device's storage can read cached plaintext (sealed with the data key, which the same process can
  use), copy the screen, or change the clock. The sender cannot revoke a message that was already
  opened.
- **No padding.** Token length reveals plaintext length to within a few bytes.
- **Metadata is visible.** The header shows the message number, the counters, the limits, the
  timestamp and the ratchet public key. Whoever sees the token sees them.
- **No deniability, no authentication of a person.** A message proves that its writer knew the
  barcode and password, nothing more.
- **Memory is not zeroised.** Keys and plaintext live in ordinary JVM arrays and strings.
- **The sender's clock is trusted** for expiry; the TTL check on the first open happens before the
  message is authenticated, so a tampered token may be reported `Expired` rather than `NoMatch`.

## 10. The local lock

`PasswordLock` is separate from the message protocol. `create(password)` draws a 16-byte random
salt and stores `Argon2id(password, salt, params)` with the salt and params as a `LockRecord`;
`verify` recomputes and compares in constant time. The password is never stored and the record
cannot be reversed. The lock is a gate on the UI. It does not encrypt the database (the data key
does that, see storage.md).

## 11. Tests and vectors

The primitives are checked against published vectors in `PasswordLockTest`:

- X25519: RFC 7748 section 6.1 (Alice's private key, Bob's public key, the shared secret, and
  Alice's public key).
- HKDF-SHA256: RFC 5869 appendix A.1 (test case 1, 42 bytes of output).
- Argon2id: the test named for RFC 9106 does **not** compare against the RFC digest; it checks
  determinism and that every parameter changes the output.

No test fixes a complete token (every seal uses a random nonce and a fresh ratchet key), so this
document gives no full-token vector. The properties above are covered by `WireTest`,
`RatchetTest` and `SecureChannelTest` under `shared/src/jvmCommonTest`: round trips for every flag
combination, rejection of truncation at every length, tampering with every byte, out-of-order
delivery, the skip window edge, replay, state save and resume, forged ratchet keys, forged headers
and open counts, concurrent seals, expiry and purge.
