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
| 013 | Local encrypted database core (`:core:database`) | DONE | `AetherDatabase`, `AetherDatabaseBuilder` (WAL), `ForeignKeyEnforcingOpenHelperFactory`, `security/{DatabaseKeyProvider,SqlCipherOpenHelperFactory,SqlCipherKeys}`, `converter/{CoreConverters,CodedEnum}`, `di/DatabaseModule`, `DatabaseTransactionRunner`, `schemas/` | `./gradlew :core:database:testDebugUnitTest detekt ktlintCheck assembleDebugAndroidTest` → 10 tests, 0 failures | pending |
| 014 | Database entities: users, devices, chats & messages | DONE | `entity/{User,Device,Chat,Message,Reaction,Attachment,Outbox,ReadReceipt}Entity`, `model/{MessagingEnums,ImmutableBytes}`, `converter/EnumConverters`, `index_messages_chat_timeline (chat_id, timestamp DESC, local_id DESC)` | `./gradlew :core:database:testDebugUnitTest detekt ktlintCheck assembleDebugAndroidTest` → 20 tests, 0 failures (paging query plan = pure index scan) | pending |
