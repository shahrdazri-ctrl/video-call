#!/usr/bin/env python3
"""Compose stability gate (Phases 040 / 184).

Parses Compose compiler reports (`-Paether.composeReports=true`) for every module and fails when a
restartable composable is NOT skippable because of an unstable parameter — i.e. a hot-path UI model that
would force recomposition. Service objects (repositories, renderers) that never cross a composable boundary
are allowed to be unstable; only composable parameters count.

Usage: scripts/compose_stability_gate.py [build-dir-glob ...]
"""
import glob
import re
import sys

roots = sys.argv[1:] or ["**/build/compose-reports"]
files = sorted({f for r in roots for f in glob.glob(f"{r}/*release-composables.txt", recursive=True)})
if not files:
    print("no compose reports found — build with -Paether.composeReports=true assembleRelease first")
    sys.exit(2)

violations = []
total = 0
for path in files:
    text = open(path, encoding="utf-8").read()
    for m in re.finditer(r"^(restartable[^\n]*?)fun (\w+)\((.*?)^\)", text, re.S | re.M):
        header, name, params = m.group(1), m.group(2), m.group(3)
        total += 1
        if "skippable" in header:
            continue
        unstable = [p.strip() for p in params.splitlines() if p.strip().startswith("unstable ")]
        if unstable:
            violations.append(f"{path.split('/build/')[0]}: {name}({'; '.join(unstable)})")

print(f"checked {total} restartable composables across {len(files)} report(s)")
if violations:
    print("UNSTABLE hot-path composables:")
    print("\n".join("  - " + v for v in violations))
    sys.exit(1)
print("0 unstable hot-path UI models")
