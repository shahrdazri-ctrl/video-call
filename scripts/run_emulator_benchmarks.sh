#!/usr/bin/env bash
# Only for a disposable CI emulator. Leave the control run at the system default.
set -euo pipefail
: "${BENCHMARK_CLASSES:?missing benchmark class list}"
case "${1:-}" in
  default) ;;
  skiavk)
    [[ "$(adb shell getprop ro.boot.qemu | tr -d '\r')" == 1 || "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]] || {
      echo "Vulkan comparison requires an emulator" >&2
      exit 1
    }
    adb shell setprop debug.hwui.renderer skiavk
    [[ "$(adb shell getprop debug.hwui.renderer | tr -d '\r')" == skiavk ]]
    ;;
  *) echo "Expected default or skiavk" >&2; exit 2 ;;
esac
echo "Requested HWUI renderer: $1"
./gradlew :benchmark:connectedBenchmarkReleaseAndroidTest \
  "-Pandroid.testInstrumentationRunnerArguments.class=$BENCHMARK_CLASSES" \
  -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.enabledRules=Macrobenchmark \
  -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.suppressErrors=EMULATOR
