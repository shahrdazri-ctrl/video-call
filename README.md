<div align="center">

# Aether

**End-to-end encrypted messaging, voice and video for Android, built to stay usable on congested 2G links.**

[![Aether CI](https://github.com/shahroodazerov-stack/video-call/actions/workflows/android.yml/badge.svg)](https://github.com/shahroodazerov-stack/video-call/actions/workflows/android.yml)
![Kotlin](https://img.shields.io/badge/Kotlin-2.1.21-7F52FF?logo=kotlin&logoColor=white)
![AGP](https://img.shields.io/badge/AGP-8.10.1-3DDC84?logo=android&logoColor=white)
![minSdk](https://img.shields.io/badge/minSdk-26-informational)
![Go](https://img.shields.io/badge/backend-Go%201.24-00ADD8?logo=go&logoColor=white)
![Phases](https://img.shields.io/badge/phases-127%20%2F%20200-orange)

</div>

> **Project status: in development. 127 of 200 phases are done.**
> The core platform is built and tested: the encrypted database, cryptography, networking with offline sync, media pipeline, calling engine, design system, settings and the Go backend.
> The chat, home, groups, calls and stories screens are not built yet, and the app is not wired into one navigable product.
> Start with **[`docs/HANDOFF.md`](docs/HANDOFF.md)**. It lists exactly what remains and gives ready-to-run instructions for the next engineer or agent.

---

## Contents

1. [What Aether is](#what-aether-is)
2. [Screenshots](#screenshots)
3. [Implementation status](#implementation-status)
4. [Architecture](#architecture)
5. [Technology](#technology)
6. [Getting started](#getting-started)
7. [Testing & quality gates](#testing--quality-gates)
8. [Continuous integration](#continuous-integration)
9. [Repository layout](#repository-layout)
10. [Security model](#security-model)
11. [Hand-off & contributing](#hand-off--contributing)

---

## What Aether is

Aether is a 200-phase build of a flagship Android messenger, specified in [`docs/MASTER_PROMPT.md`](docs/MASTER_PROMPT.md). It rests on three pillars:

| Pillar | What it means in code |
|---|---|
| **Luxury UI/UX at 120 Hz** | Jetpack Compose and Material 3 with five custom palettes (Obsidian Velvet, AMOLED Pitch, Porcelain Studio, Botanical Dusk, Solar Warmth), frosted glass surfaces, spring physics, choreographed haptics, clustered bubbles and procedural mesh wallpapers. |
| **Signal-grade end-to-end encryption, post-quantum ready** | PQXDH (X25519 plus ML-KEM-768), Double Ratchet with header encryption, Sender Keys for groups of up to 1,024, sealed sender, safety numbers, SQLCipher storage keyed from the hardware Keystore, zero-knowledge backups. |
| **Works on 2G** | A network quality estimator with five profiles, Protobuf with a trained Zstd dictionary, an offline-first ULID outbox, 25-byte ThumbHash previews, resumable 64 KB encrypted media chunks, and 6 kbps Opus with FEC, RED and DTX. |

## Screenshots

> These images come from the automated screenshot tests (Roborazzi with Robolectric, native graphics).
> They show the shipped design-system components and the finished **Settings** feature, exactly as they render.
> Screenshots of the chat, home and call screens will be added once those features land ([hand-off](docs/HANDOFF.md)).

**Conversation building blocks: Obsidian Velvet (default dark)**
<img src="docs/screenshots/hero_obsidian_dark.png" alt="Clustered message bubbles, reaction bloom overlay, delivery ticks, voice recorder, waveform scrubber, 2G telemetry pill and floating navigation pill" width="100%"/>

**Theme system: Porcelain Studio, Obsidian Velvet, AMOLED Pitch**
<img src="docs/screenshots/themes_light_dark_amoled.png" alt="The same conversation rendered in light, dark and AMOLED palettes with their semantic color tokens" width="100%"/>

**Surfaces & media placeholders**
<img src="docs/screenshots/surfaces_and_media.png" alt="Frosted glass surface, procedural mesh gradient, avatars with story rings, frosted bottom sheet, ThumbHash placeholders and shimmer skeletons" width="100%"/>

**Settings: Theme Studio, Privacy, Security Center, Storage (Arabic, right-to-left)**
<img src="docs/screenshots/settings_rtl_arabic.png" alt="Settings screens rendered in Arabic right-to-left layout" width="100%"/>

**Accessibility: 200% font scale**
<img src="docs/screenshots/settings_font_scale_200.png" alt="Settings root, backup and accessibility screens at 200 percent font scale" width="80%"/>
<img src="docs/screenshots/bubbles_rtl_and_200pct.png" alt="Message bubbles in right-to-left and at 200 percent font scale" width="80%"/>

The full set of snapshots is in `core/designsystem/src/test/snapshots/` (85 images: 17 components in 5 variants) and `feature/settings/src/test/snapshots/` (20 images).

## Implementation status

The authoritative record is [`PHASE_LEDGER.md`](PHASE_LEDGER.md): one row per verified phase, with the files involved, the verification command and its result, and the commit hash.

| Epoch | Phases | Status | Notes |
|---|---|---|---|
| 1 · Foundation & backend | 001–020 | 🟡 18/20 | Done: toolchain, convention plugins, 18 modules, wire schema, Zstd dictionary, Go backend, SQLCipher database. **Open: 019** (app DI wiring, WIP branch) and **020** (gate). |
| 2 · Design system | 021–040 | ✅ 20/20 | 267 tests, including 85 screenshot goldens; Compose stability gate reports 0 unstable parameters on hot paths. |
| 3 · Cryptography | 041–060 | ✅ 20/20 | 157 tests, including RFC known-answer vectors and adversarial suites. |
| 4 · Networking & offline sync | 061–080 | ✅ 20/20 | 141 tests, including chaos delivery on simulated 2G with 25% packet loss. |
| 5 · Onboarding, home, 1:1 chat | 081–100 | ⬜ 0/20 | Chat **WIP branch** exists (unverified). |
| 6 · Power messaging, groups | 101–120 | ⬜ 0/20 | Chat and groups **WIP branches** exist (unverified). |
| 7 · Media pipeline | 121–140 | 🟡 19/20 | 118 tests. **Open: 140** (gate). |
| 8 · Calling | 141–160 | 🟡 19/20 | Engine done (167 tests). **Open:** the call UI in `:feature:calls` (WIP) and gate **160**. |
| 9 · Stories, multi-device, privacy | 161–180 | 🟡 11/20 | Settings phases 167–177 done (65 tests, 5 languages). **Open:** 161–166, 178–180. |
| 10 · Performance & release | 181–200 | ⬜ 0/20 | Not started. |

About **1,060 JVM unit, Robolectric and screenshot tests**, plus about 75 Go test functions, all pass on `main`.

## Architecture

```mermaid
graph TD
  app[":app — Hilt root, NavHost, services"] --> F
  subgraph F[Feature modules — never depend on each other]
    auth[":feature:auth"]; home[":feature:home"]; chat[":feature:chat"]; groups[":feature:groups"]
    calls[":feature:calls"]; stories[":feature:stories"]; settings[":feature:settings"]
  end
  F --> ds[":core:designsystem"]
  F --> sync[":core:sync"]
  F --> media[":core:media"]
  F --> webrtc[":core:webrtc"]
  sync --> network[":core:network"]; sync --> database[":core:database"]; sync --> crypto[":core:crypto"]; sync --> proto[":core:proto"]
  media --> crypto; media --> network; media --> database; media --> ds
  webrtc --> network; webrtc --> crypto; webrtc --> proto; webrtc --> database
  network --> proto
  ds --> common[":core:common"]; database --> common; crypto --> common; proto --> common; network --> common
  backend[["backend/ — Go gateway · Postgres · Redis · MinIO · Coturn · LiveKit"]]
  network -. "HTTP/3 · WebSocket · tus" .- backend
```

- **Single source of truth:** the UI observes Room/SQLCipher `Flow`s. Network results are written to the database and the UI reads from there.
- **Module boundaries** are enforced by `./gradlew verifyModuleBoundaries`. Cross-feature navigation goes through the type-safe contract in `core/common/.../navigation/AetherDestination.kt`.
- **Build logic** lives in convention plugins in `build-logic/` (`aether.android.library`, `.compose`, `.hilt`, `.feature`, `.application`, `aether.jvm.library`, `aether.quality`).

| Module | Responsibility (implemented) |
|---|---|
| `:core:common` | Dispatchers, `AppResult`, monotonic ULID, UUIDv7, `Clock`, `SafeLogger` with PII redaction, constant-time helpers, navigation contract |
| `:core:proto` | `proto/aether_wire.proto` compiled to Kotlin lite (client) and Go (server) |
| `:core:designsystem` | Tokens, typography with bundled fonts, glass, motion, haptics, icons, mesh wallpaper, bubbles, ThumbHash decoder, waveform, sheets, avatars, adaptive panes, lightbox, theme store |
| `:core:database` | Room + SQLCipher 4 (35 entities), FTS5 and FTS4 search, paging DAOs, DataStore preferences |
| `:core:crypto` | Keystore/StrongBox, primitives, PQXDH, Double Ratchet, Sender Keys, safety numbers, chunked media cipher, multi-device linking, sealed sender, app lock, vault and decoy PIN, backup and restore, key transparency |
| `:core:network` | Network quality estimator and policy, Cronet/OkHttp with pinning, transport socket with fallback, wire codec, heartbeat, backoff and circuit breaker, priority scheduler, bandwidth meter, link previews, chaos simulator |
| `:core:sync` | Outbox, delta sync, HLC/CRDT reconciliation, connection migration, WorkManager chains, push wake-up, Nearby mesh, HTTP prekey and backup adapters |
| `:core:media` | ThumbHash encoder, image and video transcoders, resumable encrypted upload, encrypted Media3 DataSource, auto-download, Opus voice notes, Vosk transcription, video circles, camera, photo editor, trimmer, stickers, documents, albums, PiP player, gallery picker |
| `:core:webrtc` | PeerConnection factory, Opus SDP munging with RED, SVC and simulcast, audio-first degradation FSM, ICE/TURN, SFrame E2EE, Telecom, CallStyle, call controller, noise suppression, LiveKit group calls, screen share, spatial audio, captions, push-to-talk, Watch-Together, call history |
| `:feature:settings` | Privacy, security, theme studio, per-chat appearance, notifications, storage, backup, language (en/es/ar/hi/fr), accessibility |
| `:feature:auth`, `:home`, `:chat`, `:groups`, `:calls`, `:stories` | **Not built yet**. See the hand-off. |
| `:benchmark` | Module scaffolded; the benchmarks themselves are Epoch 10 work |

## Technology

Kotlin 2.1.21, Coroutines and Flow · Jetpack Compose (BOM 2025.06.01), Material 3 and Material 3 Adaptive · Hilt 2.56.2 with KSP · Room 2.7.2 with SQLCipher 4.9 · DataStore · WorkManager · OkHttp 5 and Cronet · Protobuf lite 3.25.5 · zstd-jni · BouncyCastle 1.80 (X25519, Ed25519, ML-KEM-768, Argon2id) · Media3 1.7 · CameraX 1.4 · Coil 3 · Haze · LiveKit Android 2.18 (prefixed libwebrtc) · Vosk · ML Kit · JUnit 5, Robolectric, Roborazzi, Turbine, MockK · Detekt and ktlint.

Backend: Go 1.24 · quic-go (HTTP/3) · coder/websocket · pgx (PostgreSQL 16) · go-redis (Redis 7 Streams) · minio-go · klauspost/compress (Zstd dictionary) · LiveKit protocol · Coturn.

## Getting started

### Prerequisites
- JDK 21 (the Gradle daemon runs on 21; bytecode targets 17)
- Android SDK with platform 35 and build-tools 35. Put `sdk.dir=/path/to/sdk` in `local.properties`, which is gitignored.
- Go 1.24 and Docker with the compose plugin, for the backend

### Build the Android app
```bash
./gradlew assembleDebug
```
The debug APK is written to `app/build/outputs/apk/debug/`. Install it with:
```bash
./gradlew :app:installDebug
```
> The current `:app` is the shell from Phase 003: it launches to a branded screen. The full navigation host and Hilt graph are on the `handoff/wip-integration` branch (Phase 019) and are not merged yet. See the hand-off.

### Run the backend locally
```bash
cd backend && docker compose up -d && make test
```
This starts PostgreSQL 16, Redis 7, MinIO, Coturn and LiveKit. To run the gateway natively against them:
```bash
cd backend && make build && ./bin/gateway
```
Configuration comes from `AETHER_*` environment variables; see `backend/docker-compose.yml` and `backend/internal/config/config.go`. Set `AETHER_DEV_OTP` to enable the fixed development OTP code. Run the integration tests against the live stack with:
```bash
cd backend && make it
```

### Regenerate artefacts
```bash
cd backend && make proto
```
```bash
cd tools/zdict && make
```
The first regenerates the Go protobuf bindings. The second retrains the reproducible Zstd dictionary and refreshes every bundled copy; `make check` verifies the committed copies are current.

## Testing & quality gates

| What | Command |
|---|---|
| All JVM, Robolectric and screenshot tests | `./gradlew testDebugUnitTest :core:common:test :core:proto:test` |
| Static analysis | `./gradlew detekt ktlintCheck` (run `ktlintFormat` first) |
| Android Lint | `./gradlew lintDebug` |
| Screenshot verification | `./gradlew verifyRoborazziDebug` (re-record with `recordRoborazziDebug`) |
| Module boundaries | `./gradlew verifyModuleBoundaries` |
| Instrumentation (device or emulator) | `./gradlew connectedDebugAndroidTest` |
| Compose stability gate | `./gradlew assembleRelease -Paether.composeReports=true && scripts/compose_stability_gate.py` |
| No secrets in logs | `scripts/verify_no_secrets_in_logs.sh` |
| Backend | `cd backend && go vet ./... && go test -race ./...` |
| Ledger hash backfill | `scripts/ledger_backfill.sh` |

## Continuous integration

`.github/workflows/android.yml` runs on every push:
1. **Build, unit tests and static analysis**: module boundaries, ktlint, detekt, unit tests and `assembleDebug`. The debug APK and test reports are uploaded as artifacts.
2. **Emulator instrumentation**: Android API 34 emulator on x86_64 with KVM, through `reactivecircus/android-emulator-runner`, running `connectedDebugAndroidTest`. This is where the SQLCipher encryption, Keystore and real-codec media tests run.
3. **Go backend**: `go vet`, `go test -race`, and `docker compose config` validation.

## Repository layout

```
app/                 Application module (Hilt root, startup, manifest)
benchmark/           Macrobenchmark / Baseline Profile module (Epoch 10)
build-logic/         Gradle convention plugins
core/<module>/       Core layers (see Architecture)
feature/<module>/    Feature screens
proto/               aether_wire.proto (shared client/server schema)
backend/             Go gateway, migrations, docker-compose, Coturn & LiveKit config
tools/zdict/         Deterministic Zstd dictionary trainer
scripts/             Ledger backfill, Compose stability gate, secrets-in-logs scanner
config/detekt/       Detekt rules (raw Log/println and TODO/FIXME are build failures)
docs/                Master spec, hand-off guide, screenshots
PHASE_LEDGER.md      Per-phase record of what was built and how it was verified
CLAUDE.md            Conventions every contributor/agent must follow
```

## Security model

- Messages are encrypted on the device with PQXDH and the Double Ratchet. Groups use Sender Keys, rotated whenever a member is removed. The relay stores only ciphertext; the backend schema has no plaintext message columns, and a test enforces that.
- Local data lives in SQLCipher. Its 256-bit passphrase is wrapped by an AES-GCM key held in the Android Keystore (StrongBox when the device has it).
- Logging goes only through `SafeLogger`, which redacts phone numbers, emails, tokens and long key-like strings. Detekt fails the build on raw `android.util.Log` or `println`.
- Backups are encrypted on the device with a key derived by Argon2id from a 64-character recovery key or a passkey PRF.
- **Known protocol gaps** are tracked in [`docs/HANDOFF.md`](docs/HANDOFF.md#known-gaps--risks). One example: the backend does not yet serve the separate X25519 identity key.

## Hand-off & contributing

**[`docs/HANDOFF.md`](docs/HANDOFF.md)** is the operational guide for continuing the project. It covers:
- the exact repository state and what the work-in-progress branches contain;
- the remaining phases, grouped into ordered work packages with dependencies;
- a ready-to-paste prompt for each work package, for an autonomous coding agent;
- the bindings `:app` must provide, known gaps, and environment gotchas.

Contributors and agents must follow [`CLAUDE.md`](CLAUDE.md): one commit per phase (`phase-NNN: …`), a ledger row in the same commit, a green verification gate before moving on, no placeholders, and no raw logging.
