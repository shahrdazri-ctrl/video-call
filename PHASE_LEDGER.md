# Aether — Phase Ledger

Persistent state ledger for the 200-phase build (see master prompt §1, law 4).
Every row is appended in the same commit as the phase it records. The commit hash column is
resolved from `git log --grep "^phase-NNN:"` by `scripts/ledger_backfill.sh` (a commit cannot
contain its own hash).

| Phase | Title | Status | Key files | Verification | Commit |
| :--- | :--- | :--- | :--- | :--- | :--- |
| 001 | Repository initialization & toolchain lock | DONE | `.gitignore`, `.editorconfig`, `.gitattributes`, `gradle/libs.versions.toml`, `gradlew`, `settings.gradle.kts`, `scripts/ledger_backfill.sh` | `./gradlew --version` → Gradle 8.14.3, Kotlin 2.0.21 (Gradle-embedded), JVM 21 | pending |
| 002 | Gradle convention plugins (`build-logic`) | DONE | `build-logic/convention/**` (application, library, compose, hilt, feature, jvm.library, quality), `config/detekt/detekt.yml`, `compose_compiler_config.conf` | `./gradlew -p build-logic convention:assemble` → BUILD SUCCESSFUL | pending |
| 003 | Multi-module skeleton scaffolding (18 modules) | DONE | `settings.gradle.kts`, `app/`, `core/{common,proto,designsystem,database,crypto,network,sync,media,webrtc}/`, `feature/{auth,home,chat,groups,calls,stories,settings}/`, `benchmark/`, root `verifyModuleBoundaries` task | `./gradlew verifyModuleBoundaries assembleDebug` → 49 edges OK, BUILD SUCCESSFUL | pending |
| 004 | Core common primitives (`:core:common`) | DONE | `AetherDispatchers`, `AppResult`/`AppError`, `Ulid`+`UlidGenerator` (monotonic), `UuidV7`, `Clock`/`FakeClock`, `SafeLogger`+`Redactor`+`Redacted`, `ConstantTime` | `./gradlew :core:common:test detekt ktlintCheck` → 14 tests, 0 failures | pending |
| 005 | Protobuf wire schema v1 (`proto/`) | DONE | `proto/aether_wire.proto` (ClientFrame/ServerFrame/EncryptedMessage/Content/MediaAttachment/AckBatch/PreKeyBundle+PQ/GroupEvent/CallSignal/PresenceUpdate/SyncCursor/StoryFrame), `core/proto/build.gradle.kts` (protobuf-lite java+kotlin), `WireIds.kt`, `backend/internal/wire/aether_wire.pb.go`, `backend/scripts/gen_proto.sh`, `backend/Makefile` | `./gradlew :core:proto:test detekt ktlintCheck` → 12 tests, 0 failures; `go test ./internal/wire` → ok (golden bytes identical Kotlin↔Go) | pending |
| 006 | Zstd static dictionary trainer | DONE | `tools/zdict/` (deterministic SplitMix64 corpus of Content/bursts/control frames, COVER selector, klauspost `zstd.BuildDict` tables, pinned repeat offsets), `chat_v1.zdict` → `core/network/src/main/assets/zdict/` + `backend/internal/codec/` (go:embed), `ZstdDictionaryCompressor`/`FrameHeader` (1-byte codec+dict-version header, magicless frames, >48B only), `backend/internal/codec` | `go test ./...` (tools/zdict: rebuild twice byte-identical + committed copies current); `./gradlew :core:network:testDebugUnitTest` → 9 tests, 56.9% saved on held-out chat bursts (≥55%); `go test -race ./internal/codec` → ok | pending |
