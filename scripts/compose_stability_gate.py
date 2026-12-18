#!/usr/bin/env python3
"""Compose stability gate (Phases 040 / 184).

Parses Compose compiler reports (`-Paether.composeReports=true`) for every module and fails when a
restartable composable takes an unstable parameter — i.e. a hot-path UI model that forces recomposition.

With strong skipping (the default since Kotlin 2.0.20) every restartable composable is reported "skippable", and an
unstable argument is compared by *identity*: a fresh List/Set or model instance on each recomposition still
recomposes the callee. So any unstable parameter counts, whether or not the composable is skippable. Exceptions are
long-lived service objects whose identity is stable by construction: ViewModels (incl. `hiltViewModel()` defaults),
controllers and `Context`. Repositories and renderers that never cross a composable boundary do not appear here.

Usage: scripts/compose_stability_gate.py [build-dir-glob ...]
"""
import glob
import re
import sys

# Identity-stable service objects: allowed as unstable composable parameters.
ALLOWED_TYPE = re.compile(r":\s*(\w+ViewModel|\w+Controller|Context)\??(\s|$|=)")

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
        unstable = [
            p.strip() for p in params.splitlines()
            if p.strip().startswith("unstable ") and not ALLOWED_TYPE.search(p.strip())
        ]
        if unstable:
            violations.append(f"{path.split('/build/')[0]}: {name}({'; '.join(unstable)})")

print(f"checked {total} restartable composables across {len(files)} report(s)")
if violations:
    print("UNSTABLE hot-path composables:")
    print("\n".join("  - " + v for v in violations))
    sys.exit(1)
print("0 unstable hot-path UI models")
