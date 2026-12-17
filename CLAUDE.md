# Aether — engineering conventions (read before touching code)

Source of truth for scope: `docs/MASTER_PROMPT.md` (the 200-phase spec). Progress: `PHASE_LEDGER.md`.

## Build environment
- Android SDK: `/opt/android-sdk`. Worktrees need `echo sdk.dir=/opt/android-sdk > local.properties` (gitignored).
- JDK 21 runs Gradle; bytecode target is 17. Gradle 8.14.3 wrapper, AGP 8.10.1, Kotlin 2.1.21, KSP 2.1.21-2.0.1.
- All versions live in `gradle/libs.versions.toml`. Add new libraries there (append to the matching section); never
  hardcode versions in module build files.
- Convention plugins (`build-logic/`): `aether.android.library`, `aether.android.compose`, `aether.android.hilt`,
  `aether.android.feature` (library+compose+hilt+serialization, depends on :core:common & :core:designsystem),
  `aether.jvm.library`, `aether.android.application`, `aether.quality` (detekt+ktlint, applied automatically).
- Tests: JUnit 5 Jupiter by default (`org.junit.jupiter.api.*`); JUnit4 + Robolectric (`@RunWith(RobolectricTestRunner::class)`)
  also runs via the vintage engine. Turbine, MockK, coroutines-test are on every test classpath.
- Before committing a module: `./gradlew :<module>:ktlintFormat` then
  `./gradlew :<module>:testDebugUnitTest :<module>:detekt :<module>:ktlintCheck` (JVM modules: `:test`).
- Module boundaries are enforced by `./gradlew verifyModuleBoundaries` (see root `build.gradle.kts`). Features never
  depend on other features. Cross-feature navigation goes through route contracts in `:core:common` (`navigation/`).

## Code laws (from the master prompt §1)
1. No placeholders: no `TODO`/`FIXME`/`HACK`, no `NotImplementedError`, no fake data in production paths
   (Detekt `ForbiddenComment` fails the build). Demo/seed data only in tests or debug-only source sets.
2. Offline-first SSOT: UI observes Room `Flow`s; network writes to DB; UI never mutates state without a DB write.
3. Logging only via `com.aether.core.common.log.SafeLogger` (Detekt forbids `android.util.Log`/`println`). Wrap secrets
   with `.redacted()`. Never log plaintext, keys, tokens, phone numbers.
4. No disk/crypto/decoding on `Dispatchers.Main`: inject `AetherDispatchers`.
5. Compose models are `@Immutable`/`@Stable` and use `kotlinx.collections.immutable` collections.
6. Secret comparisons use `ConstantTime.equals`; zeroize key material with `ByteArray.wipe()`.

## Commits & ledger
- One commit per phase: `git commit -m "phase-NNN: <summary>"` (+ the Co-Authored-By / Claude-Session trailer lines).
- In the same commit, append a row to `PHASE_LEDGER.md`:
  `| NNN | Title | DONE | key files | verification command → result | pending |`
  (`pending` is resolved to the commit hash by `scripts/ledger_backfill.sh`).

## Hand-off (start here if you are continuing the project)
- `docs/HANDOFF.md` has the current state, the 73 remaining phases, the ordered work packages
  WP1–WP7 with a ready-to-paste agent prompt for each, the `:app` bindings still missing, and the known gaps.
- `handoff/wip-*` branches are **unverified** snapshots. Rebase each onto `main`, build it and test it
  before committing any `phase-NNN` work from it.
