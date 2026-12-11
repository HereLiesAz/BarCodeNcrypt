# Lessons

Real ones from this project, most useful first.

## Process

- **CI is the only compiler in the agent container.** Gradle cannot resolve plugins there, so
  nothing is "built" until a pull request run says so. Push early, open a draft pull request
  (`ci.yml` runs on pull requests), iterate on the run, and say plainly when a check was not run.
  A pending check is not a passing one.
- **A shared checkout is a hazard with parallel agents.** Another agent switching branches or
  editing the working tree under you loses work. Each agent gets its own `git worktree` on its own
  branch; never edit in the main checkout.
- **The pre-tool hook false-positives on words like password, secret, credential and key** in shell
  command text, even when the command is harmless. Write files with the Write and Edit tools, not
  shell heredocs or inline scripts; keep commit messages plain; put pull request bodies in a file
  and pass it with `-F body=@file`. `gh pr create` fails here (GraphQL), so use
  `gh api repos/OWNER/REPO/pulls` with `-F draft=true`.
- **Do not merge and do not force-push** from a worker. Report the pull request and its state.

## Workflows

- **Central sync rejects hand-written workflow files whose hash is not in the reviewed catalog.**
  The two release workflows (`android-github-release.yml`, `android-play-release.yml`) are
  controller-managed trigger contracts; leave them alone. The managed outcome section of
  `.github/workflows/README.md` is the same.
- **`ci.yml` is local and its triggers matter.** It runs on pushes to `master`, `main`, `feat/**`
  and `fix/**`, and on pull requests to `master` and `main`. A branch named outside those patterns
  gets no run until a pull request is opened. Keep `id-token: write` and the `ci-report` step; the
  report authenticates with the run's OIDC token and never affects the result.
- **No secrets are needed for CI.** Without signing values the release build is signed with the
  debug key, which is enough to prove R8 and bundling work.

## Code and design

- **Conscience gates must resolve at always-composed elements.** A gate whose address is only
  composed after the gate opens is a dead end. Every `Gate.livesAt` names an element on the same
  screen, and for stacked places the audit frame counts the occluded place's gates but not its
  elements, which reports a false dead end (see `docs/acts.md`).
- **Libraries add permissions.** ML Kit and CameraX pull `INTERNET` into the merged manifest. The
  manifest removes it explicitly and CI fails if it returns.
- **Never trust a document over the code.** The legacy docs claimed tests, features and formats the
  code did not have (`tasks/audit-2026-12-11.md`). Docs now cite the code's names, and where they
  disagree the code wins.
- **Tests named for a standard should check it.** A test titled for an RFC vector that only checks
  determinism gives false comfort; name it for what it does or add the vector.
- **State is committed after success.** Ratchet operations return new state and the caller saves it
  only when the operation worked, so a forged message cannot advance a chain. Cache before saving
  state so a crash loses nothing.
- **One `SecureChannel` per store.** Two instances reuse message keys and nothing detects it.
