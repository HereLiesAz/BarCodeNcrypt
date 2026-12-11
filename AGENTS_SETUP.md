# Contributor setup

- JDK 21 (Temurin is what CI uses).
- Android SDK with platform 37.1 for the Android module. Point `ANDROID_HOME`, or
  `sdk.dir` in `local.properties` (git-ignored), at it. The desktop target needs no SDK.
- Use the Gradle wrapper: `./gradlew`.

Common tasks are in [`README.md`](README.md#build-and-run). Before opening a pull request run
`python3 scripts/check-doc-links.py`; CI runs it too.

Agent rules for this repository are in [`AGENTS.md`](AGENTS.md). Lessons from earlier work are in
[`tasks/lessons.md`](tasks/lessons.md).
