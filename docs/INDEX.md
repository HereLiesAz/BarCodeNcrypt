# docs/

Start with [`../README.md`](../README.md). Read the protocol page before touching
`shared/src/commonMain/.../crypto/`.

| Page | What it covers |
| --- | --- |
| [`crypto/protocol.md`](crypto/protocol.md) | The `~BCE1~` token, header layout, key derivation, ratchet, limits and tombstone, state codec, `SecureChannel`, and what it does not guarantee |
| [`data/storage.md`](data/storage.md) | The `:shared` persistence layer: Room KMP, sealed columns, the data key |
| [`acts.md`](acts.md) | The Acts model for the shared UI, the audit inventory mapping, the text seam |
| [`android.md`](android.md) | The thin `:app` module: manifest, permissions, backup, scanner, text entry points, versioning, release builds |
| [`release.md`](release.md) | Producing a signed bundle and the Play Console runbook |
| [`play.md`](play.md) | Data safety answers, content rating notes, listing drafts, the manual checklist |
| [`TERMS_OF_SERVICE.md`](TERMS_OF_SERVICE.md) | Terms of service |

Outside `docs/`:

- [`../TODO.md`](../TODO.md): open items.
- [`../CHANGELOG.md`](../CHANGELOG.md): what changed.
- [`../tasks/todo.md`](../tasks/todo.md): the redesign plan and its review.
- [`../tasks/lessons.md`](../tasks/lessons.md): lessons learned.
- [`../tasks/audit-2026-12-11.md`](../tasks/audit-2026-12-11.md): the audit of the legacy app that
  led to the redesign. Historical: it describes code that no longer exists.
- [`../.github/workflows/README.md`](../.github/workflows/README.md): workflow outcomes.

Links in these pages are checked in CI by `scripts/check-doc-links.py`.
