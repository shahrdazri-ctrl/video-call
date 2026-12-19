# Release checks for the Persian Android client

The repository builds an Android client and a Go gateway. The development Compose stack, its credentials and the verification APK are for isolated testing. Building the app does not publish it or start a public service.

## Reproduce the UI

Use JDK 21, Android SDK and build tools 35, Python 3 and the Go toolchain in [go.mod](../backend/go.mod). Run from the repository root.

```sh
python3 scripts/verify_persian.py
for module in auth home chat calls; do
  ./gradlew ":feature:${module}:testDebugUnitTest" --tests '*PersianScreenshotTest'
done
```

The Persian Compose tests render to each module’s `build/persian/` folder. The README uses compressed copies of those frames. Fixture accounts, messages and call state live under test sources. The separate benchmark fixture variant must never be distributed. On a clean installation verify that the account flow starts without any sample account. Use a real second account to populate the inbox.

The animated preview uses 35 Compose frames captured during a double tap and a right-to-left reply gesture. The photo and portrait samples are generated test images loaded through Coil's preview handler. To record the gestures again, use FFmpeg with the animated WebP encoder.

```sh
AETHER_RECORD_GESTURES=1 ./gradlew :feature:chat:testDebugUnitTest --tests '*PersianScreenshotTest.dark' --rerun
ffmpeg -y -framerate 20 -i feature/chat/build/gestures/frame-%03d.png \
  -vf 'scale=514:-2:flags=lanczos,tpad=start_duration=0.65:start_mode=clone:stop_duration=1:stop_mode=clone' \
  -c:v libwebp_anim -quality 92 -compression_level 5 -loop 0 docs/screenshots/fa/gestures.webp
```

## Review the Persian store listing

The [Persian listing](../fastlane/metadata/android/fa/) includes the title, descriptions and release notes. The [screenshot workflow](../.github/workflows/store-screenshots.yml) captures the actual Compose window on Android 14, so system dialogs and notifications stay outside the frame. It rejects blank frames. Inspect all six PNGs in the `store-phone-screenshots` artifact for clipping, unfinished transitions and legibility before using them. Only the welcome screen launches the app from a fresh install. The other store scenes use test data. The chat previews in the README use the separate conversation tests described above.

To reproduce locally, use a disposable test device. `scripts/capture_store_screenshots.sh` clears the debug app's data, runs the tests and refreshes the PNGs in `fastlane/metadata/android/fa/images/phoneScreenshots/`. Neither path publishes the store listing.

## Configure the gateway

1. Read the [configuration loader](../backend/internal/config/config.go) and [preflight](../backend/internal/config/preflight.go). Set variables through the deployment secret manager. Keep the signing seed, URL key and phone pepper stable across restarts and replicas. Use different random keys for each purpose. Leave `AETHER_DEV_OTP` unset.
2. Configure a trusted TLS certificate, a public HTTPS gateway, SMS webhook with its own signing key, PostgreSQL, private object storage, TURN relays, secure LiveKit and Redis for multiple gateway replicas. Set the passkey relying party, origins, Android package `com.aether.messenger` and the SHA-256 fingerprint of the app signing certificate. Validate the published Android association on the relying-party domain.
3. Run the offline check with the planned environment. It validates required settings and rejects development endpoints. It cannot verify certificate contents, reachability, credentials or SMS delivery. It does not start the gateway, connect to storage or run migrations.

```sh
(cd backend && go run ./cmd/gateway check)
```

4. Before a future rollout, back up PostgreSQL, restore a staging copy and apply the numbered [migrations](../backend/migrations) in order. Migration 0010 keeps existing Latin handles and permits normalized Persian handles. Test claiming, resolving, renaming and releasing both types. The gateway also runs migrations on startup.
5. Test the service with a trusted staging certificate. The emulator defaults to `https://10.0.2.2:8443`. On a physical test device supply the staging origin and relying-party domain through `-Paether.apiUrl` and `-Paether.rpId`. The certificate must cover the configured host. Keep TLS verification enabled.

## Background delivery

Choose at least one supported service for sleeping devices. Both integrations default to off.

- For Firebase Cloud Messaging, supply `AETHER_FCM_PROJECT` and Google Application Default Credentials with permission to send to that project. Supply matching Firebase Android resources to the app build through the private build environment. The app uses Firebase only when configured on a Play Services device.
- For UnifiedPush, configure `AETHER_UNIFIEDPUSH_HOSTS` as a comma-separated list of exact, trusted distributor host names. Use HTTPS on the default port. Wildcards and redirects are disabled. Register a distributor on the phone.
- A wake-up carries only a hint. No name, phone number, message, SDP or call key is included. A provider can still observe timing and the destination. The gateway limits pending work to 256 targets and coalesces simultaneous hints. Devices connected to another gateway replica can receive a redundant hint.
- Verify on physical devices with the screen locked and battery restrictions in effect. Confirm token rotation and revocation and test both a queued message and an incoming call. An unanswered call gets up to three offer retries before ringing starts. The server keeps offers live-only to prevent stale calls.

## Build and verify the release

The [release workflow](../.github/workflows/release.yml) verifies shrinking, native libraries, size and reproducibility. Its verification job can use a reserved documentation domain and a debug certificate. For distribution, set `AETHER_RELEASE_API_URL`, `AETHER_RELEASE_RP_ID`, `AETHER_KEYSTORE_FILE`, `AETHER_KEYSTORE_PASSWORD`, `AETHER_KEY_ALIAS` and `AETHER_KEY_PASSWORD` in a protected environment. Keep the keystore out of Git. Use the explicit signing guard.

```sh
./gradlew ktlintCheck detekt lintDebug verifyModuleBoundaries
./gradlew :app:assembleRelease :app:bundleRelease -Paether.requireReleaseSigning=true
python3 scripts/verify_release_shrinking.py
python3 scripts/check_apk_size.py --aab app/build/outputs/bundle/release/app-release.aab
python3 scripts/security_audit.py
```

Check the fingerprint with the Android SDK’s `apksigner verify --print-certs`. Compare it with the intended signing identity before distributing the package. The APK and bundle are under `app/build/outputs/`.

The release check inspects all packaged 64-bit native libraries for 16 KiB page compatibility. On a device using 16 KiB pages, confirm a clean launch and exercise the encrypted database, video and offline captions. Check the device setting with `adb shell getconf PAGE_SIZE`.

## Persian captions

The app requests Persian from Android’s on-device speech recognizer. On a phone without Persian recognition, enable captions and check that it offers a one-time download. The [small Persian Vosk model](https://alphacephei.com/vosk/models) is 53,431,220 bytes and published under Apache 2.0. The [model descriptor](../core/common/src/main/kotlin/com/aether/core/common/PersianSpeech.kt) pins the downloaded archive by SHA-256. Model files stay outside the application package. Verify that rejecting the download keeps the call active. After installation, confirm captions work with the model host blocked and that stopping captions releases the recognizer.

## Validate launch and scrolling

The checked-in Android profiles are app-only rules from [the Android 14 profiling run](https://github.com/shahrdazri-ctrl/video-call/actions/runs/50425607922). The startup profile guides DEX layout. The baseline profile also covers opening a chat, scrolling, sending and calling. A regular release build uses those files without requiring a connected device. To refresh after a navigation or UI change, run `./gradlew :app:generateBaselineProfile` on a dedicated Android 14 test device, then keep only application rules in both files.

```sh
for profile in app/src/main/generated/baselineProfiles/{baseline,startup}-prof.txt; do
  awk '/^[HSP]*Lcom\/aether\// && !/\/benchmark\//' "$profile" > "$profile.tmp"
  test -s "$profile.tmp" && mv "$profile.tmp" "$profile"
done
```

Run the [performance workflow](../.github/workflows/benchmark.yml) for the emulator comparison. On a midrange phone run the same `StartupBenchmark`, `ScrollBenchmark` and `IdleMemoryBenchmark` classes with the benchmark release variant. Use `python3 scripts/check_benchmark_budgets.py --enforce always` with the output directory. Check the report itself even when the workflow passes. Software-rendered emulator results include host graphics transfer time and cannot establish hardware smoothness. Keep the test corpus, gestures and iteration counts constant.

To isolate graphics translation overhead, select `compare_renderers` when starting the performance workflow, or include `[compare-renderers]` in the push commit message. This adds a second disposable Android 14 emulator requesting Vulkan for HWUI. Both jobs use the same generated profiles, workload and thresholds. Keep the default job for comparisons with past runs. Check the renderer in the Perfetto trace before attributing differences to the graphics backend. Both results are software-rendered. Neither replaces device measurements.

A frozen frame counts at 700 ms or longer. The checker rejects missing or empty scroll iterations. Record zero freezes only when every iteration has samples in both lists.

## Verify weak links and memory

Run the gateway tests from the repository root. The second command takes several minutes.

```sh
(cd backend && GOMAXPROCS=8 go test -run '^$' -bench '^BenchmarkChatBurst$' -benchtime=6000x -count=3 ./internal/codec)
(cd backend && AETHER_CHAOS_FULL=1 go test -count=1 -v -timeout 40m -run TwoGProfile ./internal/chaos/)
```

The codec benchmark runs 6,000 round trips with a Persian chat payload. In three local runs with eight logical workers, the median retained heap dropped from 139.3 MB on [the previous revision](https://github.com/shahrdazri-ctrl/video-call/commit/3370a27c7c3e008b9b8e375cada0f6b22ad3b9c0) to 34.9 MB with two compression workers. Median time per operation went from 31.2 to 32.6 microseconds. These measurements cover the isolated codec, with other builds running on the host. To repeat the comparison, use the same benchmark file on both revisions. Measure throughput and total gateway memory at expected concurrency before sizing a server.

The in-process gateway passed all ten steps in a local run at 32 kbps, 800 ms round-trip delay, 25% loss and recurring 15-second outages. The transfer resumed after 65,536 bytes. The encrypted message took 2.08 seconds to arrive and decrypt. The call offer, ringing and answer took 8.85 seconds. The link emulator logged 52 retransmitted segments and three blackout waits. This test covers signaling. Assess live media and audio quality separately on two phones.

## Device acceptance

New FTS5 indexes store prefixes of two through five characters for interactive search. This trades disk space and insert work for faster repeated lookups. An existing two- and three-character index stays usable. The next explicit `MessageSearchEngine.rebuild()` replaces the derived index inside a transaction. Check free space and schedule a rebuild away from launch. The ranking window stays at 256 matches. Test a fresh install and a restored database, including Persian queries, equal scores and exclusions for view-once messages.

Use dedicated test devices with disposable accounts and no personal data. The host Robolectric SQLite library skipped two FTS5-specific checks. Run the encrypted database tests on Android, including `SqlCipherDatabaseTest` and `SqlCipherStressTest`, before accepting search behavior and latency. The app instrumentation suite includes the Persian launch and sign-in test.

```sh
./gradlew :core:database:connectedDebugAndroidTest :app:connectedDebugAndroidTest
```

| Check | Expected behavior |
| --- | --- |
| First launch and re-entry | On both Persian and English Android installations, check the launcher, RTL navigation, Persian digits, keyboard input, notifications and accessibility labels. Complete SMS registration, kill the process, reopen and verify automatic return. Test sign-out, revocation and a locked device separately. |
| Conversation | Send text, a reply, reactions, voice and an album between two users. Open a later album item, zoom and switch pages. Check deletion, expiry, view-once restrictions and offline retry. Verify the two parties’ safety numbers over a trusted second channel. |
| Calls | Use two physical phones. Exercise front and rear camera, microphone permission denial, speaker, headset, incoming call, hold, rotation, picture-in-picture and hang-up from both devices. Confirm the remote and self views independently. |
| Screen sharing | Start from voice and video. Deny, grant and revoke Android capture permission. A viewer accepting a presentation keeps their camera off. Verify orientation, letterboxing, screen audio when supported, the stop control and the foreground notification. |
| Impaired network | Repeat on Wi-Fi, mobile and a shaped link at 32 kbps, 25% loss and 800 ms round-trip time. Record negotiated codec, actual bitrate, freezes, audible gaps, recovery and call outcome. Remove the impairment and check quality recovery. A prolonged outage can exceed the 90-second reconnection window. |
| Memory and performance | On a low-memory phone, measure process memory during scroll, media decoding, video, sharing and repeated hang-ups. Verify that camera, microphone, capture service and decoders are released. Run the [benchmarks](../.github/workflows/benchmark.yml) and compare peak memory with the previous release on the same hardware. |
| Accessibility | Check both themes, large text, TalkBack, disabled animations and a narrow landscape screen. Confirm the end-call control remains reachable with the keyboard or captions showing. |

## Outstanding release decisions

The relay can see routing metadata, including the sender, and TLS protects call signaling on the way to the gateway. Media encryption and signaling have different trust boundaries. The server has no key-transparency log. Use safety-number verification and review the [threat model](../SECURITY.md). Configure current and backup public-key pins before relying on pinning.

Background delivery depends on push configuration, operating system limits and network availability. The optional GIF proxy also needs an operator endpoint. See the [handoff](HANDOFF.md#5-known-gaps--risks) for the engineering history. Record actual two-device and background-delivery results before approving a public release.
