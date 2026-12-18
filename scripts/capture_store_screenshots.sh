#!/usr/bin/env bash
# Phase 197: captures the Play Store phone screenshots on a connected device or emulator.
#
# Runs the instrumentation tests in com.aether.app.screenshots (StoreOnboardingScreenshotTest launches the real app
# on a fresh install; StoreScenesScreenshotTest renders the shipped screens with fixed sample state), then pulls the
# PNGs from the debug app's private files directory into fastlane's layout:
#
#   fastlane/metadata/android/en-US/images/phoneScreenshots/NN_name.png
#
# Usage: scripts/capture_store_screenshots.sh [-s SERIAL] [--no-build] [--keep-demo]
#   -s SERIAL     adb device serial (defaults to $ANDROID_SERIAL or the only connected device)
#   --no-build    reuse already installed debug + androidTest APKs
#   --keep-demo   leave System UI demo mode on afterwards
#
# Requirements: adb on PATH, one device or emulator (API 26+) connected, portrait orientation.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
APP_ID="com.aether.messenger.debug"
TEST_ID="${APP_ID}.test"
RUNNER="androidx.test.runner.AndroidJUnitRunner"
TEST_PACKAGE="com.aether.app.screenshots"
DEVICE_DIR="files/store-screenshots"
OUT_DIR="${ROOT}/fastlane/metadata/android/en-US/images/phoneScreenshots"

BUILD=1
KEEP_DEMO=0
while [[ $# -gt 0 ]]; do
  case "$1" in
    -s) export ANDROID_SERIAL="$2"; shift 2 ;;
    --no-build) BUILD=0; shift ;;
    --keep-demo) KEEP_DEMO=1; shift ;;
    -h|--help) sed -n '2,16p' "$0"; exit 0 ;;
    *) echo "unknown argument: $1" >&2; exit 2 ;;
  esac
done

command -v adb >/dev/null || { echo "adb not found on PATH" >&2; exit 1; }
devices=$(adb devices | awk 'NR > 1 && $2 == "device" { print $1 }')
if [[ -z "${ANDROID_SERIAL:-}" ]]; then
  count=$(printf '%s\n' "$devices" | sed '/^$/d' | wc -l)
  if [[ "$count" -ne 1 ]]; then
    echo "expected exactly one connected device, found ${count}; pass -s SERIAL" >&2
    exit 1
  fi
fi
adb wait-for-device

demo() { adb shell am broadcast -a com.android.systemui.demo -e command "$@" >/dev/null; }

enter_demo_mode() {
  adb shell settings put global sysui_demo_allowed 1
  demo enter
  demo clock -e hhmm 0941
  demo battery -e level 100 -e plugged false
  demo network -e wifi show -e level 4
  demo network -e mobile show -e datatype none -e level 4
  demo notifications -e visible false
}

exit_demo_mode() {
  if [[ "$KEEP_DEMO" -eq 0 ]]; then
    demo exit || true
  fi
}

if [[ "$BUILD" -eq 1 ]]; then
  (cd "$ROOT" && ./gradlew :app:installDebug :app:installDebugAndroidTest)
fi

# A fresh install state, so onboarding is the first screen and no earlier captures remain.
adb shell pm clear "$APP_ID" >/dev/null
adb shell pm grant "$APP_ID" android.permission.POST_NOTIFICATIONS 2>/dev/null || true

enter_demo_mode
trap exit_demo_mode EXIT

echo "Running ${TEST_PACKAGE} on $(adb shell getprop ro.product.model | tr -d '\r')"
result=$(adb shell am instrument -w -e package "$TEST_PACKAGE" "${TEST_ID}/${RUNNER}" | tr -d '\r')
printf '%s\n' "$result"
if ! grep -q '^OK (' <<<"$result"; then
  echo "screenshot tests failed; nothing was pulled" >&2
  exit 1
fi

mkdir -p "$OUT_DIR"
find "$OUT_DIR" -maxdepth 1 -name '*.png' -delete
pulled=0
for name in $(adb shell run-as "$APP_ID" ls "$DEVICE_DIR" | tr -d '\r'); do
  [[ "$name" == *.png ]] || continue
  adb exec-out run-as "$APP_ID" cat "${DEVICE_DIR}/${name}" >"${OUT_DIR}/${name}"
  pulled=$((pulled + 1))
done

if [[ "$pulled" -eq 0 ]]; then
  echo "no screenshots found in ${APP_ID}:${DEVICE_DIR}" >&2
  exit 1
fi
echo "Pulled ${pulled} screenshots into ${OUT_DIR#"$ROOT"/}"
ls -1 "$OUT_DIR"
