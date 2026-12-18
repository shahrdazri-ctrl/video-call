#!/usr/bin/env bash
# Phase 187: 2G chaos E2E suite. Brings up the phase-195 docker stack (scripts/run_e2e_stack.sh, kept running),
# then runs backend/cmd/chaos: the multi-client smoke flow (registration, E2EE relay messaging, resumable chunked
# media upload, TURN, call signalling, SFU room grant) through a userspace link emulator with 32 kbps, 800 ms RTT,
# 25 % segment loss and a 15 s blackout every 60 s. Prints the link statistics and RESULT: PASS/FAIL.
#
#   scripts/run_chaos_suite.sh
#   AETHER_E2E_NO_BUILD=1 scripts/run_chaos_suite.sh   # reuse an existing aether/gateway:dev image
#
# Every credential is a throwaway generated for this run.
set -euo pipefail
root="$(git rev-parse --show-toplevel)"
export COMPOSE_PROJECT_NAME="${COMPOSE_PROJECT_NAME:-aether-chaos}"
export AETHER_DEV_OTP="${AETHER_DEV_OTP:-$(printf '%06d' $((RANDOM * RANDOM % 1000000)))}"
gateway="${AETHER_SMOKE_URL:-https://localhost:8443}"

cleanup() {
  if [[ "${KEEP_STACK:-0}" != "1" ]]; then
    (cd "$root/backend" && docker compose down -v --remove-orphans >/dev/null 2>&1) || true
  fi
}
trap cleanup EXIT

KEEP_STACK=1 "$root/scripts/run_e2e_stack.sh"

cd "$root/backend"
go run ./cmd/chaos -url "$gateway" -otp "$AETHER_DEV_OTP" -require-turn -require-sfu
