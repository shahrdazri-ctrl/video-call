#!/usr/bin/env bash
# Verify-No-Secrets-In-Logs scan (Phases 060 / 189).
# 1. No raw android.util.Log / println / printStackTrace outside the sanctioned sink.
# 2. No SafeLogger call whose message template interpolates a sensitive identifier unless it is .redacted().
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
fail=0
src=$(git ls-files '*.kt' | grep -v '/test/' | grep -v '/androidTest/' | grep -v '/testFixtures/' || true)

raw=$(echo "$src" | xargs -r grep -nE '\b(Log\.(v|d|i|w|e|wtf)\(|println\(|\.printStackTrace\(\))' | grep -v 'AndroidLogSink.kt' || true)
if [[ -n "$raw" ]]; then echo "Raw logging outside SafeLogger:"; echo "$raw"; fail=1; fi

sensitive='(plaintext|privateKey|private_key|secret|passphrase|password|token|otp|phone|msisdn|ratchet|chainKey|rootKey|messageKey|mediaKey|recoveryKey|pin)'
leaks=$(echo "$src" | xargs -r grep -nE "SafeLogger\.(v|d|i|w|e)\(" -A3 | grep -iE "\\\$\{?[a-zA-Z_.]*${sensitive}[a-zA-Z_.]*\}?" | grep -v 'redacted()' || true)
if [[ -n "$leaks" ]]; then echo "Possible sensitive interpolation in log statements:"; echo "$leaks"; fail=1; fi

if [[ $fail -eq 0 ]]; then echo "OK: $(echo "$src" | wc -l) source files scanned, 0 raw log calls, 0 sensitive interpolations"; fi
exit $fail
