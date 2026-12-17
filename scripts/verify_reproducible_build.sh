#!/usr/bin/env bash
# Phase 194: build the release APK and App Bundle twice from the same commit and compare them entry by entry.
#
#   scripts/verify_reproducible_build.sh [OUT_DIR]
#
# Both builds start from a clean :app without the build cache, so R8, dexing, resource linking/shrinking and
# packaging run twice from scratch (library modules may be up to date; their archives are reproducible too). CI (.github/workflows/release.yml) goes further and builds the second copy in a separate checkout
# directory with a cold Gradle cache. Signatures are excluded from the comparison (see scripts/artifact_digest.py).
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
out="${1:-build/reproducibility}"
gradle=(./gradlew --max-workers="${AETHER_MAX_WORKERS:-2}" --console=plain)
targets=(:app:assembleRelease :app:bundleRelease)

collect() {
  mkdir -p "$1"
  cp app/build/outputs/apk/release/*.apk app/build/outputs/bundle/release/*.aab "$1"/
}

rm -rf "$out"
"${gradle[@]}" :app:clean
"${gradle[@]}" --no-build-cache "${targets[@]}"
collect "$out/first"
"${gradle[@]}" :app:clean
"${gradle[@]}" --no-build-cache "${targets[@]}"
collect "$out/second"

python3 scripts/artifact_digest.py compare "$out/first" "$out/second"
root="$PWD"
(cd "$out/first" && python3 "$root/scripts/artifact_digest.py" sums ./*.apk ./*.aab > SHA256SUMS)
echo "SHA256SUMS written to $out/first/SHA256SUMS"
