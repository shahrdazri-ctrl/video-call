# Aether — Engineering Hand-off

> **Audience:** the next engineer or autonomous coding agent continuing Aether.
> **Read first:** [`CLAUDE.md`](../CLAUDE.md) for the conventions, [`docs/MASTER_PROMPT.md`](MASTER_PROMPT.md) for the spec (the source of truth for scope), and [`PHASE_LEDGER.md`](../PHASE_LEDGER.md) for progress.

---

## 1. State at hand-off

| Item | Value |
|---|---|
| Branch with all verified work | `claude/stoic-pascal-hvp5qw` (development; `main` is fast-forwarded once the app launches end to end) |
| Phases complete & verified | **129 / 200** (WP1: 019 and 020 landed). Each has a ledger row and a commit hash. |
| Phases remaining | **71**: 081–120, 140, 160–166, 178–200 |
| CI | `.github/workflows/android.yml`. It runs three jobs: build + lint + unit tests; an API 34 emulator running `connectedDebugAndroidTest`; and Go backend tests. Since phase 020, `:app` is built, linted and unit-tested like every other module (no exclusions). Current state on `main`: build, lint and unit tests ✅; Go ✅; emulator ❌, with 2 of 17 device tests failing (gaps G7 and G10). |
| Installable app? | `:app` assembles with a complete Hilt graph (phase 019). It becomes usable end to end once the Onboarding/Home graphs (WP2) and the chat/call graphs (WP3/WP5) are registered in `AetherNavHost`. |

### What is done (verified)
| Epoch | Phases | Status |
|---|---|---|
| 1 Foundation & backend | 001–020 | ✅ including gate 020 |
| 2 Design system | 021–040 | ✅ including gate 040 (59 composables, 0 unstable; Roborazzi goldens) |
| 3 E2EE (PQXDH + Double Ratchet) | 041–060 | ✅ including gate 060 |
| 4 Network, sync & chaos | 061–080 | ✅ including gate 080 |
| 5 Auth, home & 1:1 chat UI | 081–100 | ⛔ not started on `main` (WIP for chat exists) |
| 6 Power messaging & groups | 101–120 | ⛔ not started on `main` (WIP for groups exists) |
| 7 Media pipeline | 121–139 | ✅ (gate 140 open) |
| 8 Calling | 141–159 | ✅ engine layer in `:core:webrtc` (gate 160 open; the `:feature:calls` UI is in WIP) |
| 9 Stories, multi-device, privacy & settings | 161–180 | 167–177 ✅. 161–166, 178–180 open. |
| 10 Performance, security & release | 181–200 | ⛔ not started |

> Phases 149–159 are marked DONE because the spec's engine requirements (state machines, SFU, PiP spec, captions, PTT, watch-together) are implemented and tested in `:core:webrtc`. The **Compose call screens** for those phases are part of work package WP5 below.

### Work-in-progress branches (pushed, **unverified**)
Each branch holds one snapshot commit, `wip(<name>): …`. None of them has been built or tested as a whole. Treat each as a head start, not as finished work: rebase it onto `main`, then build, fix, and split it into `phase-NNN` commits.

| Branch | Base | Contents | Covers |
|---|---|---|---|
| `handoff/wip-integration` | `main` | Phase 019 app wiring: `AppBindingsModule`, `AppInitializer`, `DeferredInitializer`, `StartupTrace`, `AndroidLogSink`, WorkManager `Configuration.Provider`. Also in `:core:sync`: `AccountManager`/`AccountApi`/`AccountStore`, `AccountPushEndpointRegistry`, `StoredBackupKeySource`, `CallKeyChannel`, `GroupCallRooms`. Backend: the **X25519 identity-agreement key and push-token endpoint** (migration `0004_identity_agreement_push.sql`, proto change). | 019, and closes known gaps G1 and G2 |
| `handoff/wip-chat` | older base (before settings landed) | `:feature:chat` screens and view models (19 files). `:core:sync` additions: `ChatRepository`, `MessageRepository`, `MessageDispatcher`, `ChatContentCodec`, `MessageReminders`, `PresenceRepository`, `ExpirationSweepWorker`, `PendingMediaReleaser`. | 089–098, parts of 101–109 |
| `handoff/wip-groups` | older base | `:feature:groups` (10 files). `:core:sync` additions: `GroupRepository`, `GroupPermissionEngine`, `GroupEventSender`, `GroupEventApplier`, `SenderKeyDistributor`. Includes a proto change. | 110–114 (partial) |
| `handoff/wip-callstories` | `main` | `:feature:calls`: `ActiveCallScreen`, `CallScreenUiModel`, `SelfViewPip`, `OneToOneCallEngine`, `CallComponents`, `CallVideoRenderer`. | 149–152 UI |

> ⚠️ `wip-chat` and `wip-groups` were cut from a base that predates the settings merge. A plain `git diff main..handoff/wip-chat` therefore shows thousands of spurious deletions. Use the three-dot form, `git diff main...handoff/wip-chat`, to see only the new work. Rebase onto `main` before using either branch.
>
> `wip-integration` and `wip-groups` **both change `proto/aether_wire.proto`**. Land integration first, then rebase groups and regenerate the Go bindings: `cd backend && make proto`, or the `protoc` command in `backend/Makefile`.

---

## 2. Environment setup (copy and paste)

```bash
# Android SDK (CI installs this automatically; this is for a local machine or container)
export ANDROID_HOME=/opt/android-sdk
echo "sdk.dir=$ANDROID_HOME" > local.properties   # gitignored; every worktree needs it

# JDK 21 runs Gradle; bytecode targets 17
./gradlew --version
```

Gotchas found in the cloud sandbox:
- **Maven Central rate limiting (HTTP 429).** Add a Gradle init script, `~/.gradle/init.d/mirror.gradle.kts`, that puts `https://maven-central.storage-download.googleapis.com/maven2/` ahead of `mavenCentral()`. Also keep `gradlePluginPortal()` in the plugin repositories. This lives only on the developer machine; never commit it.
- **Memory.** `gradle.properties` sets `-Xmx2560m`, `kotlin.compiler.execution.strategy=in-process`, and `org.gradle.workers.max=2`. Running more than about two Gradle builds at once in parallel worktrees runs out of memory on 16 GB machines.
- **LiveKit** needs the jitpack repository, for `com.github.davidliu:audioswitch`. `settings.gradle.kts` restricts jitpack to that one group. Keep it that way.
- **Protobuf** is pinned to **3.25.5** because LiveKit links against the 3.x lite runtime. Do not upgrade it to 4.x.
- **zstd-jni** is consumed as `@aar` in Android code and as the plain jar in JVM tests (see `core/network/build.gradle.kts`).
- **Gateway Docker image.** Building it inside a TLS-intercepting proxy fails at `go mod download`. Build it on CI or on a normal network. MinIO uses a chainguard image.
- **Instrumentation tests** (SQLCipher, Keystore and media-device tests in `src/androidTest`) have only been compiled locally. The CI emulator job is the source of truth for them.

---

## 3. Verification commands

```bash
# Whole project gate (what phases 020 and 198 require)
./gradlew assembleDebug testDebugUnitTest detekt ktlintCheck lintDebug verifyModuleBoundaries
```

```bash
# Single module before each phase commit (as required by CLAUDE.md)
./gradlew :core:sync:ktlintFormat :core:sync:testDebugUnitTest :core:sync:detekt :core:sync:ktlintCheck
```

```bash
# Snapshot tests (Roborazzi): verify against the goldens / re-record after an intended UI change
./gradlew :core:designsystem:verifyRoborazziDebug
./gradlew :core:designsystem:recordRoborazziDebug
```

```bash
# Compose stability gate (phases 040 and 184)
./gradlew assembleRelease -Paether.composeReports=true && python3 scripts/compose_stability_gate.py
```

```bash
# Secrets-in-logs scan (phases 060 and 189)
scripts/verify_no_secrets_in_logs.sh
```

```bash
# Backend
cd backend && go vet ./... && go test ./...
```

```bash
# Ledger: fill commit hashes after committing phases
scripts/ledger_backfill.sh
```

---

## 4. Bindings `:app` must provide (phase 019)

The core modules declare these as interfaces and leave the implementation to `:app`. Until every one is bound, `:app:assembleDebug` fails in Hilt's `kaptGenerateStubs`/`hiltJavaCompile` step with `MissingBinding`. Some are already implemented on `handoff/wip-integration`.

| Module | Interfaces to bind |
|---|---|
| common/database | `AetherDispatchers`, `Clock`, `@ApplicationScope CoroutineScope`, `DatabaseKeyProvider` (adapts `DatabasePassphraseProvider`) — *in WIP* |
| network/sync | `NetworkConfig` (gateway URL comes from `BuildConfig`), `DeviceCredentials`, `BackupKeySource` (*in WIP*), `PushEndpointRegistry` (*in WIP*), `MessageNotifier`, optional `MeshBlobSink` |
| crypto | `PreKeyServerApi` → `HttpPreKeyServerApi` (exists in `:core:network`) |
| media | `MediaTransferApi`, `MediaNetworkProfileSource`, `GifProxyConfig` |
| webrtc | `CallSignalingTransport`, `CallNetworkSignals`, `CallKeyDistributor` (*`CallKeyChannel` in WIP*), `LocalCallIdentity`, `CallPeerResolver`, `CallActivityContract`, `GroupCallTokenProvider` (*`GroupCallRooms` in WIP*) |
| settings | `TwoStepVerificationGateway`, `PasskeyGateway`, `BackupRelyingParty`, `BackupBlobStore`, `BackupSnapshotSource`, `ThemePreferencesRepository` |
| navigation | an `AetherNavigator` implementation driving a single `NavHost` over every `AetherDestination` |

Startup and manifest duties:
- Call `NotificationChannelManager.sync()` at startup.
- `PrivacyPreferences.protectIpAddressInCalls` must force relay-only ICE (`iceTransportPolicy = RELAY`) in the call engine's configuration.
- Start the runtime components: relay connection, outbox worker, prekey replenisher and expiration sweeper.
- Manifest: `android:localeConfig="@xml/locales_config"` and `AppLocalesMetadataHolderService` with `autoStoreLocales=true`, for per-app language (phase 175).
- `LinkedDevices` and `NetworkLab` destinations have no owning feature yet. Assign them to `:feature:settings`, because a feature must not depend on another feature.

---

## 5. Known gaps & risks

| ID | Gap | Where to fix |
|---|---|---|
| G1 | ~~Server bundles lacked the X25519 identity-agreement key.~~ | **Closed in phase 019** (migration 0004 + proto; `ServerBundleSessionTest`). |
| G2 | ~~No push-token registration endpoint.~~ | **Closed in phase 019.** |
| G3 | ~~Relay framing used a uvarint length.~~ | **Closed**: both sides use the spec 4-byte big-endian prefix, with golden tests in Go (`TestStreamFramingIsFourByteBigEndian`) and Kotlin (`WireFrameCodecTest`). |
| G4 | ~~Group sends fan out per device, not as one Sender-Key ciphertext on the wire.~~ | **Closed in phase 110**: one `SENDER_KEY` envelope with `fanout_recipients`, relay fan-out, chain rotation on removal (`SenderKeyFanOutTest`, `GroupProtocolSuiteTest`). |
| G5 | ~~Pins are local-only: there is no HLC field on the wire.~~ | **Closed in phase 109**: `Content.pin` (tag 21) carries `hlc` and is applied last-writer-wins. |
| G6 | Removing a reaction leaves no tombstone, so the removal does not sync. | Phase 094: add a tombstone event. |
| G7 | FTS **relevance** search is too slow. On the JVM/Robolectric run, p95 is 30 ms (newest-first p95 is 3.7 ms). **On the CI API 34 emulator, `SqlCipherStressTest.searchUsesFts5AndMeetsTheLatencyBudget` fails with p50 35.9 ms, p95 828 ms, max 1323 ms, against a 15 ms budget.** | Phase 088 ranks BM25 over a recency window of 256 candidates; on the JVM (`Fts5HostStressTest`, gate 100) relevance search is now p50 2.6 ms / p95 9.2 ms, inside the 15 ms budget. Still open: re-measure `SqlCipherStressTest` on the CI emulator and a real device (software GPU, shared CPU). |
| G8 | The ≥55 % compression target holds for envelope bursts (85.2 %) but not for a single isolated message. | Document it in phase 196, or train a larger dictionary in `tools/zdict`. |
| G9 | Instrumentation tests now run on the CI emulator, with `:app` excluded: **15 of 17 pass**. The two failures are G7 and G10. | Gate 140 (G10) and phase 088 (G7). Do not `@Ignore` either test. |
| G10 | `DeviceMediaPipelineTest.transcodesToFastStartDataSaverAndCircle`: the data-saver transcode of a 640×480 source comes out with its short side at **384**, but the test expects 480, on the API 34 emulator's encoder. | Gate 140: check the encoder's supported sizes and alignment (`MediaCodecInfo.VideoCapabilities`) in the transcode size policy. Decide whether the policy or the test expectation is correct. |

---

## 6. Work packages (in order)

Dependencies: **WP1 → (WP2 ∥ WP3 ∥ WP5) → WP4 → gates → WP6 → WP7**.
Run **at most two or three agents in parallel**, each in its own git worktree, because of memory limits. Merge to `main` after each package's gate is green.

| WP | Phases | Depends on | Starting point |
|---|---|---|---|
| **WP1 Integration** | 019, 020 | – | `handoff/wip-integration` |
| **WP2 Auth, home & devices** | 081–088, 164–166 | WP1 | fresh |
| **WP3 Chat** | 089–098, 101–109, 099, 100 | WP1 | `handoff/wip-chat` |
| **WP4 Groups** | 110–119, 120 | WP3 | `handoff/wip-groups` |
| **WP5 Call UI & stories** | call UI for 149–159, 160, 161–163, 140 | WP1 | `handoff/wip-callstories` |
| **WP6 Platform surfaces** | 178, 179, 180 | WP2–WP5 | fresh |
| **WP7 Performance, security & release** | 181–200 | WP6 | fresh |

### Agent prompts (paste one per agent)

Every prompt below starts with this common preamble. Paste it first.

```text
You are continuing the Aether Android project (repo root = current dir). Read CLAUDE.md, docs/HANDOFF.md,
and the relevant phases in docs/MASTER_PROMPT.md before writing code. Rules: one commit per phase
("phase-NNN: <summary>") with a PHASE_LEDGER.md row in the same commit (hash = pending); no TODO/FIXME,
no fake data in production paths; SafeLogger only; inject AetherDispatchers; @Immutable UI models with
kotlinx immutable collections; features never depend on other features (navigate via AetherDestination).
Before every commit run ktlintFormat + testDebugUnitTest + detekt + ktlintCheck for touched modules and
./gradlew verifyModuleBoundaries. Do not mark a phase DONE unless its spec acceptance criteria are tested.
```

**WP1: Integration (019, 020)**
```text
Phases 019 and 020. Start from branch handoff/wip-integration: `git checkout -b wp1 origin/handoff/wip-integration`.
1. Build it: ./gradlew :app:assembleDebug. Fix all Hilt MissingBinding errors by binding every interface in
   HANDOFF.md §4 in :app (di/ package). Use real implementations: HTTP/WebSocket clients against
   NetworkConfig.gatewayUrl from BuildConfig, Keystore-backed DeviceCredentials, etc. No stubs that return
   fake data.
2. Review the backend changes on the branch (X25519 agreement key, push endpoint, migration 0004). Make
   go test ./... pass, and add a client-side test that builds a PQXDH session from a server bundle.
3. Implement the AetherNavigator + NavHost in :app covering every AetherDestination; each feature's
   entry composable is reached via its route contract. Add the manifest localeConfig and the
   AppLocalesMetadataHolderService.
4. Startup: AppInitializer runs critical init synchronously; everything else goes through
   DeferredInitializer after the first frame. Add a StrictMode policy in debug builds.
5. Split into phase-019 commit(s). Then run the phase-020 gate:
   ./gradlew assembleDebug testDebugUnitTest detekt ktlintCheck lintDebug verifyModuleBoundaries and
   cd backend && go test ./... — fix everything and commit phase-020. In .github/workflows/android.yml,
   remove every `-x :app:*` exclusion and the `continue-on-error` on the "Assemble :app" step. Push and confirm the CI emulator
   job is green (it runs connectedDebugAndroidTest).
```

**WP2: Auth, home & linked devices (081–088, 164–166)**
```text
Phases 081-088 (:feature:auth, :feature:home) and 164-166 (multi-device linking UI, encrypted history
transfer, real-time multi-device state sync). Requires WP1 merged.
- 081 cinematic onboarding using the design-system motion tokens; 082 phone + passkey auth against the
  backend auth API (Credential Manager for passkeys); 083 profile + avatar studio (CameraX/Photo Picker,
  local crop, upload via :core:media); 084 privacy-preserving contact discovery (hashed/truncated
  identifiers per spec; never upload raw phone numbers); 085 home hub chat list observing Room Flows;
  086 smart folders/tabs; 087 swipe gestures + quick-peek; 088 global FTS5 search with filters (fix gap G7).
- 164-166: QR-based companion linking UI (in :feature:settings, which owns the LinkedDevices route),
  device-to-device encrypted history transfer, and multi-device sync of read state, drafts, pins and
  settings via :core:sync.
- Each screen needs Compose UI tests and Roborazzi snapshots (light/dark, RTL, 200% font).
```

**WP3: Chat (089–109, 099, 100)**
```text
Phases 089-098, 101-109, then 099 (UI instrumentation tests) and the 100 gate. Start from
handoff/wip-chat:
  git checkout -b wp3 origin/handoff/wip-chat && git rebase origin/main
  (resolve conflicts; main has the newer prefs and designsystem code: keep main's versions of files
  outside feature/chat and core/sync, then re-apply the chat-specific additions).
Make it compile and pass tests, then audit each phase's acceptance criteria in MASTER_PROMPT.md and
complete what is missing: reverse paging with an unread anchor, clustered bubbles, swipe-to-reply,
composer dock, reactions with tombstones (gap G6), presence/typing, multi-select/forward,
starred/reminders, contact info drawer, edits with history, delete-for-everyone, disappearing,
view-once, scheduled/silent, markdown/spoilers/code, threads, polls/quiz, checklists/pinned notes,
and a pinned banner with HLC on the wire (gap G5). Commit per phase.
```

**WP4: Groups (110–120)**
```text
Phases 110-119 and the 120 gate. Requires WP3 merged. Start from handoff/wip-groups, rebased onto
main (regenerate the Go protobuf after resolving proto/aether_wire.proto). Implement real Sender-Key
group messaging on the wire (gap G4) with rotation on member removal, scaling to 1,024 members;
permissions + admin audit log; invite links/QR/join approvals; communities with topic channels;
broadcast channels; live location and static map pins; vCard/calendar sharing; per-chat mute
overrides; chat export/backup portability; then the protocol test suite (119) and the gate (120).
```

**WP5: Call UI, stories & media gate (149–163 UI, 140, 160)**
```text
Start from handoff/wip-callstories rebased onto main. Build the :feature:calls UI on top of the
existing :core:webrtc engine (do not re-implement the engine): 1:1 active call screen, voice to
video escalation consent UI, noise suppression toggle, PiP via CallPipController, group grid,
spotlight and filmstrip from GroupLayoutPlanner, screen-share entry, spatial audio toggle, captions
overlay, PTT button, watch-together, and the call history hub. Bind CallActivityContract in :app.
Then 161-163 :feature:stories: E2EE fan-out, viewer with progressive prefetch, creator studio.
Then run gate 140 (media) and gate 160 (Opus 6 kbps SDP check, degradation FSM under simulated
2G/25% loss, Telecom integration) and commit them.
```

**WP6: Platform surfaces (178–180)**
```text
178: Glance home-screen widgets + direct share targets (ShortcutManagerCompat sharing shortcuts).
179: deep links (verified App Links + aether:// scheme) mapped onto AetherDestination; dynamic and
pinned shortcuts; Wear OS notification actions (reply and mark read through RemoteInput). 180 gate:
full UI, localization, RTL, Accessibility Test Framework checks, and multi-device sync tests.
```

**WP7: Performance, security & release (181–200)**
```text
Follow MASTER_PROMPT epoch 10 in order. The :benchmark module exists. Generate baseline and startup
profiles (181), a macrobenchmark startup suite (182), a 120 Hz scroll jank benchmark (183), a
stability audit (184; reuse scripts/compose_stability_gate.py), LeakCanary in debug (185),
battery/doze (186), a 2G chaos E2E suite (187), SQLCipher and crash fuzzing (188), a static
security audit (189; reuse scripts/verify_no_secrets_in_logs.sh), StrictMode/ANR (190), R8 full
mode (191), ABI splits + dynamic delivery (192), a zero-PII crash reporter (193), reproducible
builds + a signing pipeline (194; never commit keystores, use CI secrets), a docker stack + smoke
test (195), docs (196), store assets + privacy label (197), a full regression suite (198), a
hygiene sweep (199), and the release tag + final report (200). Gradle-managed devices or the CI
emulator job run the benchmarks.
```

---

## 7. Definition of done (project)

- All 200 ledger rows are `DONE` with commit hashes (`scripts/ledger_backfill.sh` leaves 0 pending).
- `./gradlew assembleRelease` produces a signed and shrunk APK. It installs on the CI emulator, and a smoke test there walks through onboarding → chat → call.
- CI is green on `main`, across all three jobs.
- `docker compose up` in `backend/` plus the smoke script (phase 195) passes.
- Every gap in §5 is closed, or explicitly documented as an accepted deviation in phase 196.
