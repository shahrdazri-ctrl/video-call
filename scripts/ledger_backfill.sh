#!/usr/bin/env bash
# Fills the "Commit" column of PHASE_LEDGER.md from git history.
# A phase's commit hash cannot be written inside that same commit, so every ledger row is
# created with commit `pending` and this script resolves it from `git log --grep "phase-NNN:"`.
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
tmp="$(mktemp)"
while IFS= read -r line; do
  if [[ "$line" =~ ^\|\ ([0-9]{3})\ \| ]]; then
    n="${BASH_REMATCH[1]}"
    hash="$(git log --format=%h --grep="^phase-${n}:" -n1 || true)"
    if [[ -n "$hash" ]]; then
      line="$(sed -E "s/\| (pending|[0-9a-f]{7,12}) \|\$/| ${hash} |/" <<<"$line")"
    fi
  fi
  printf '%s\n' "$line" >>"$tmp"
done < PHASE_LEDGER.md
mv "$tmp" PHASE_LEDGER.md
echo "Ledger backfilled: $(grep -cE '^\| [0-9]{3} \|' PHASE_LEDGER.md) phase rows"
