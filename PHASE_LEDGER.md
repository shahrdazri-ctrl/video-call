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
| 041 | Hardware Keystore & StrongBox wrapper | DONE | `core/crypto/.../keystore/{HardwareKeyManager,KeyWrapper,AesGcmKeyWrapper,SecureBlobStore,DatabasePassphraseProvider}.kt`, `di/KeystoreModule.kt`, `androidTest/.../HardwareKeyManagerTest.kt` | `./gradlew :core:crypto:testDebugUnitTest detekt ktlintCheck assembleDebugAndroidTest` → 8 tests, 0 failures (Keystore tests run on emulator) | pending |
| 042 | Cryptographic primitives & zeroization | DONE | `core/crypto/.../primitives/{Ed25519,X25519,Hashing(Hkdf,HmacSha256,Sha,CryptoRandom),Aead(AesGcm,ChaChaPoly),Argon2id,MlKem768,KeyPairs}.kt`, `KnownAnswerTest.kt` | `./gradlew :core:crypto:testDebugUnitTest detekt ktlintCheck` → 23 tests (RFC 8032/7748/5869/4231/8439/9106 + GCM KATs), 0 failures | pending |
| 043 | Identity key pair & registration id store | DONE | `identity/{IdentityKeys,PreKeyRecords,PreKeyGenerator,IdentityStore,PreKeyStore,LocalKeyBootstrapper}.kt`, `di/CryptoStoresModule.kt` | `./gradlew :core:crypto:testDebugUnitTest detekt ktlintCheck` → 30 tests, 0 failures | pending |
| 044 | PQXDH key agreement protocol | DONE | `pqxdh/{Pqxdh,PreKeyBundle}.kt`, `PqxdhTest.kt` | `./gradlew :core:crypto:testDebugUnitTest detekt ktlintCheck` → 36 tests, 0 failures | pending |
| 045 | Double Ratchet state machine | DONE | `ratchet/{DoubleRatchet,RatchetState}.kt`, `DoubleRatchetTest.kt` | `./gradlew :core:crypto:testDebugUnitTest detekt ktlintCheck` → 52 tests (plain + header-encrypted variants), 0 failures | pending |
| 046 | Session store & concurrent ratchet locking | DONE | `session/{SessionManager,SessionRecord,SessionStore,CiphertextMessage}.kt`, `pqxdh/PreKeyBundleFactory.kt`, `SessionManagerTest.kt`, `testing/TestParty.kt` | `./gradlew :core:crypto:testDebugUnitTest detekt ktlintCheck` → 59 tests (incl. 200-message concurrent shuffled decrypt), 0 failures | pending |
| 047 | PreKey bundle auto-replenishment worker | DONE | `prekey/{PreKeyServerApi,PreKeyReplenisher,PreKeyReplenishWorker}.kt`, `di/CryptoStoresModule.kt`, `PreKeyReplenisherTest.kt`, `PreKeyReplenishWorkerTest.kt` (Robolectric) | `./gradlew :core:crypto:testDebugUnitTest detekt ktlintCheck` → 68 tests, 0 failures | pending |
| 048 | Sender Keys E2EE group protocol | DONE | `group/{GroupCipher,GroupSessionCoordinator,SenderKeyMessages,SenderKeyRecord,SenderKeyStore}.kt`, `GroupCipherTest.kt` | `./gradlew :core:crypto:testDebugUnitTest detekt ktlintCheck` → 75 tests, 0 failures | pending |
| 049 | Safety Numbers & QR identity verification | DONE | `fingerprint/{SafetyNumber,SecurityEvents}.kt`, `SafetyNumberTest.kt` | `./gradlew :core:crypto:testDebugUnitTest detekt ktlintCheck` → 80 tests, 0 failures | pending |
