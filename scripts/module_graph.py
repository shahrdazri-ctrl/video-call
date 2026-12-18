#!/usr/bin/env python3
"""Prints the Gradle module dependency graph as a Mermaid flowchart.

Modules come from the `include(...)` lines of settings.gradle.kts. Edges come from each module's
build.gradle.kts: `implementation(projects.x.y)` / `api(projects.x.y)` (production edges only; test-only
dependencies are left out), the two modules the `aether.android.feature` convention plugin adds to every
feature (`:core:common`, `:core:designsystem`, see build-logic AndroidFeatureConventionPlugin.kt), and the
benchmark relationships (`baselineProfile(projects.benchmark)`, `targetProjectPath`), drawn dashed.

ARCHITECTURE.md embeds the output. Regenerate with:

    python3 scripts/module_graph.py > /tmp/graph.mmd
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
INCLUDE = re.compile(r'^\s*include\("(:[A-Za-z0-9:_-]+)"\)', re.MULTILINE)
PROD_DEP = re.compile(r'^\s*(?:implementation|api)\(projects\.([A-Za-z0-9.]+)\)', re.MULTILINE)
BASELINE = re.compile(r'^\s*baselineProfile\(projects\.([A-Za-z0-9.]+)\)', re.MULTILINE)
TARGET = re.compile(r'targetProjectPath\s*=\s*"(:[A-Za-z0-9:_-]+)"')
FEATURE_PLUGIN = "libs.plugins.aether.android.feature"
FEATURE_IMPLICIT = (":core:common", ":core:designsystem")


def accessor_to_path(accessor: str) -> str:
    return ":" + accessor.replace(".", ":")


def node_id(path: str) -> str:
    return path.strip(":").replace(":", "_")


def collect() -> tuple[list[str], list[tuple[str, str]], list[tuple[str, str, str]]]:
    settings = (ROOT / "settings.gradle.kts").read_text(encoding="utf-8")
    modules = INCLUDE.findall(settings)
    edges: list[tuple[str, str]] = []
    dashed: list[tuple[str, str, str]] = []
    for module in modules:
        build = ROOT / module.strip(":").replace(":", "/") / "build.gradle.kts"
        if not build.is_file():
            continue
        text = build.read_text(encoding="utf-8")
        deps = {accessor_to_path(a) for a in PROD_DEP.findall(text)}
        if FEATURE_PLUGIN in text:
            deps.update(FEATURE_IMPLICIT)
        edges.extend((module, dep) for dep in sorted(deps) if dep in modules)
        dashed.extend((module, accessor_to_path(a), "baseline profile") for a in BASELINE.findall(text))
        dashed.extend((module, target, "measures") for target in TARGET.findall(text))
    return modules, edges, dashed


def render(modules: list[str], edges: list[tuple[str, str]], dashed: list[tuple[str, str, str]]) -> str:
    groups = {
        "Application": [m for m in modules if m in (":app", ":benchmark")],
        "Features": [m for m in modules if m.startswith(":feature:")],
        "Core": [m for m in modules if m.startswith(":core:")],
    }
    lines = ["graph TD"]
    for title, members in groups.items():
        lines.append(f"  subgraph {title}")
        lines.extend(f'    {node_id(m)}["{m}"]' for m in members)
        lines.append("  end")
    lines.extend(f"  {node_id(a)} --> {node_id(b)}" for a, b in edges)
    lines.extend(f"  {node_id(a)} -. {label} .-> {node_id(b)}" for a, b, label in dashed)
    return "\n".join(lines)


def main() -> int:
    modules, edges, dashed = collect()
    if not modules:
        print("no modules found in settings.gradle.kts", file=sys.stderr)
        return 1
    print(render(modules, edges, dashed))
    return 0


if __name__ == "__main__":
    sys.exit(main())
