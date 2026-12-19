#!/usr/bin/env python3
"""Macrobenchmark budget gate (phases 182 and 183).

Reads the `*-benchmarkData.json` files Jetpack Macrobenchmark writes and checks them against the spec:

  StartupBenchmark, cold start with the baseline profile:  TTID median < 350 ms, TTFD median < 550 ms
  ScrollBenchmark (chat list and conversation):            P95 frame CPU time < 8.33 ms (120 Hz), 0 frozen frames

Every metric that a budget names must be present: a missing TTFD (the app never called reportFullyDrawn) or a missing
benchmark is a failure, not a pass.

The spec targets are for mid-range *hardware*. Results that come from an emulator are reported but, with the
default `--enforce auto`, do not fail the run: a software-rendered CI emulator says nothing about a phone's frame
times. `--enforce always` fails on any violation (use it for physical devices); `--enforce never` only reports.

Usage: scripts/check_benchmark_budgets.py [--enforce auto|always|never] [--summary FILE] JSON_OR_DIR [...]
"""
from __future__ import annotations

import argparse
import json
import math
import sys
from dataclasses import dataclass
from pathlib import Path

FROZEN_FRAME_MS = 700.0
FRAME_BUDGET_120HZ_MS = 8.33


@dataclass(frozen=True)
class Budget:
    """`statistic` of `metric` must stay below `limit` for benchmarks whose class and name match."""

    label: str
    class_suffix: str
    name_contains: tuple[str, ...]
    metric: str
    statistic: str
    limit: float


BUDGETS = (
    Budget("cold start TTID (baseline profile)", "StartupBenchmark", ("COLD", "BaselineProfile"),
           "timeToInitialDisplayMs", "median", 350.0),
    Budget("cold start TTFD (baseline profile)", "StartupBenchmark", ("COLD", "BaselineProfile"),
           "timeToFullDisplayMs", "median", 550.0),
    Budget("chat list P95 frame time", "ScrollBenchmark", ("chatList",), "frameDurationCpuMs", "P95",
           FRAME_BUDGET_120HZ_MS),
    Budget("chat list frozen frames", "ScrollBenchmark", ("chatList",), "frameDurationCpuMs", "frozen", 1.0),
    Budget("conversation P95 frame time", "ScrollBenchmark", ("conversation",), "frameDurationCpuMs", "P95",
           FRAME_BUDGET_120HZ_MS),
    Budget("conversation frozen frames", "ScrollBenchmark", ("conversation",), "frameDurationCpuMs", "frozen", 1.0),
)

EMULATOR_MARKERS = ("emulator", "sdk_gphone", "generic_x86", "goldfish", "ranchu")


@dataclass(frozen=True)
class Result:
    budget: Budget
    benchmark: str
    value: float | None
    emulator: bool

    @property
    def passed(self) -> bool:
        return self.value is not None and self.value < self.budget.limit


def load(paths: list[str]) -> list[tuple[dict, dict]]:
    """Returns (context, benchmark) pairs from every JSON file given directly or found under a directory."""
    files: list[Path] = []
    for raw in paths:
        path = Path(raw)
        files.extend(sorted(path.rglob("*benchmarkData.json")) if path.is_dir() else [path])
    return load_documents([json.loads(file.read_text(encoding="utf-8")) for file in files])


def load_documents(documents: list[dict]) -> list[tuple[dict, dict]]:
    return [(doc.get("context", {}), benchmark) for doc in documents for benchmark in doc.get("benchmarks", [])]


def is_emulator(context: dict) -> bool:
    build = context.get("build", {})
    fields = " ".join(str(build.get(key, "")) for key in ("fingerprint", "model", "device", "brand", "hardware"))
    return any(marker in fields.lower() for marker in EMULATOR_MARKERS)


def statistic(benchmark: dict, metric: str, name: str) -> float | None:
    single = benchmark.get("metrics", {}).get(metric)
    sampled = benchmark.get("sampledMetrics", {}).get(metric)
    if name == "frozen":
        runs = (sampled or single or {}).get("runs")
        # An empty or incomplete fling is missing data, never evidence of zero freezes.
        if not runs or any(isinstance(run, list) and not run for run in runs):
            return None
        values = [v for run in runs for v in (run if isinstance(run, list) else [run])]
        if any(type(v) not in (int, float) or not math.isfinite(v) or v < 0 for v in values):
            return None
        return float(sum(1 for v in values if v >= FROZEN_FRAME_MS))
    source = single if single is not None and name in single else sampled
    if source is None or name not in source:
        return None
    return float(source[name])


def evaluate(pairs: list[tuple[dict, dict]]) -> list[Result]:
    results = []
    for budget in BUDGETS:
        matched = [
            (context, benchmark) for context, benchmark in pairs
            if benchmark.get("className", "").endswith(budget.class_suffix)
            and all(token in full_name(benchmark) for token in budget.name_contains)
        ]
        if not matched:
            results.append(Result(budget, "(benchmark not found)", None, emulator=False))
        for context, benchmark in matched:
            value = statistic(benchmark, budget.metric, budget.statistic)
            results.append(Result(budget, full_name(benchmark), value, is_emulator(context)))
    return results


def full_name(benchmark: dict) -> str:
    name, params = benchmark.get("name", ""), benchmark.get("params", {})
    if "[" in name or not params:
        return name
    return name + "[" + ",".join(f"{key}={value}" for key, value in sorted(params.items())) + "]"


def render(results: list[Result]) -> str:
    lines = ["| Budget | Benchmark | Measured | Limit | Device | Result |", "|---|---|---|---|---|---|"]
    for r in results:
        measured = "missing" if r.value is None else f"{r.value:.2f}"
        device = "emulator" if r.emulator else "device"
        verdict = "pass" if r.passed else "FAIL"
        lines.append(f"| {r.budget.label} | {r.benchmark} | {measured} | < {r.budget.limit:g} | {device} | {verdict} |")
    return "\n".join(lines)


def should_fail(results: list[Result], enforce: str) -> bool:
    failures = [r for r in results if not r.passed]
    if enforce == "never" or not failures:
        return False
    if enforce == "always":
        return True
    # auto: a missing benchmark or metric always fails; numbers measured on an emulator are informational.
    return any(r.value is None or not r.emulator for r in failures)


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("paths", nargs="+", help="benchmarkData.json files or directories to search")
    parser.add_argument("--enforce", choices=("auto", "always", "never"), default="auto")
    parser.add_argument("--summary", help="append the markdown table to this file (e.g. $GITHUB_STEP_SUMMARY)")
    parser.add_argument("--only", choices=("startup", "scroll"), help="check only one suite's budgets")
    args = parser.parse_args(argv)

    pairs = load(args.paths)
    results = evaluate(pairs)
    if args.only == "startup":
        results = [r for r in results if r.budget.class_suffix == "StartupBenchmark"]
    elif args.only == "scroll":
        results = [r for r in results if r.budget.class_suffix == "ScrollBenchmark"]
    table = render(results)
    print(table)
    if args.summary:
        with open(args.summary, "a", encoding="utf-8") as out:
            out.write("### Macrobenchmark budgets\n\n" + table + "\n")
    failed = should_fail(results, args.enforce)
    if any(not r.passed for r in results):
        emulator_only = all(r.emulator for r in results if not r.passed and r.value is not None)
        note = " (emulator numbers are informational with --enforce auto)" if emulator_only and not failed else ""
        print(f"{sum(not r.passed for r in results)} budget(s) exceeded or missing{note}")
    else:
        print("all budgets met")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
