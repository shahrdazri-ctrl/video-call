#!/usr/bin/env python3
"""Self-test for scripts/check_benchmark_budgets.py on hand-written benchmarkData.json fixtures."""
from __future__ import annotations

import importlib.util
import json
import sys
import tempfile
import unittest
from pathlib import Path

SPEC = importlib.util.spec_from_file_location("budgets", Path(__file__).with_name("check_benchmark_budgets.py"))
budgets = importlib.util.module_from_spec(SPEC)
sys.modules["budgets"] = budgets
SPEC.loader.exec_module(budgets)

PHONE = {"build": {"brand": "google", "device": "oriole", "fingerprint": "google/oriole/oriole:14/user", "model": "Pixel 6"}}
EMULATOR = {"build": {"brand": "google", "device": "emu64xa", "fingerprint": "google/sdk_gphone64_x86_64/emu64xa:14",
                      "model": "sdk_gphone64_x86_64"}}


def startup(mode: str, compilation: str, ttid: float, ttfd: float | None) -> dict:
    metrics = {"timeToInitialDisplayMs": {"minimum": ttid - 10, "maximum": ttid + 10, "median": ttid, "runs": [ttid]}}
    if ttfd is not None:
        metrics["timeToFullDisplayMs"] = {"minimum": ttfd, "maximum": ttfd, "median": ttfd, "runs": [ttfd]}
    return {
        "name": f"startup[mode={mode},compilation={compilation}]",
        "params": {"mode": mode, "compilation": compilation},
        "className": "com.aether.benchmark.StartupBenchmark",
        "metrics": metrics,
        "sampledMetrics": {},
    }


def scroll(name: str, p95: float, frames: list[float]) -> dict:
    return {
        "name": name,
        "params": {},
        "className": "com.aether.benchmark.ScrollBenchmark",
        "metrics": {},
        "sampledMetrics": {"frameDurationCpuMs": {"P50": p95 / 2, "P90": p95 * 0.9, "P95": p95, "P99": p95 * 1.2,
                                                   "runs": [frames]}},
    }


def suite(context: dict, ttid=300.0, ttfd=500.0, list_p95=6.0, convo_p95=7.0, convo_frames=None) -> list[dict]:
    return [{"context": context, "benchmarks": [
        startup("COLD", "BaselineProfile", ttid, ttfd),
        startup("COLD", "None", ttid * 1.4, ttfd),
        scroll("chatList", list_p95, [4.0, 5.0, list_p95]),
        scroll("conversation", convo_p95, convo_frames or [5.0, convo_p95]),
    ]}]


class BudgetTest(unittest.TestCase):
    def run_files(self, documents: list[dict], *flags: str) -> int:
        with tempfile.TemporaryDirectory() as tmp:
            for i, document in enumerate(documents):
                Path(tmp, f"device{i}-benchmarkData.json").write_text(json.dumps(document), encoding="utf-8")
            return budgets.main([*flags, tmp])

    def test_within_budget_passes(self):
        self.assertEqual(0, self.run_files(suite(PHONE)))

    def test_slow_cold_start_on_a_phone_fails(self):
        self.assertEqual(1, self.run_files(suite(PHONE, ttid=351.0)))
        self.assertEqual(1, self.run_files(suite(PHONE, ttfd=600.0)))

    def test_only_the_baseline_profile_run_is_budgeted(self):
        results = budgets.evaluate(budgets.load_documents(suite(PHONE)))
        ttid = [r for r in results if r.budget.metric == "timeToInitialDisplayMs"]
        self.assertEqual(["startup[mode=COLD,compilation=BaselineProfile]"],
                         [r.benchmark for r in ttid])

    def test_missing_ttfd_fails_even_on_an_emulator(self):
        self.assertEqual(1, self.run_files(suite(EMULATOR, ttfd=None)))

    def test_frame_budget_and_frozen_frames(self):
        self.assertEqual(1, self.run_files(suite(PHONE, list_p95=8.4)))
        self.assertEqual(1, self.run_files(suite(PHONE, convo_frames=[5.0, 712.0])))

    def test_emulator_numbers_are_informational_unless_forced(self):
        slow = suite(EMULATOR, ttid=900.0, list_p95=20.0)
        self.assertEqual(0, self.run_files(slow))
        self.assertEqual(1, self.run_files(slow, "--enforce", "always"))
        self.assertEqual(0, self.run_files(suite(PHONE, ttid=900.0), "--enforce", "never"))

    def test_missing_suite_fails_and_only_filters(self):
        startup_only = [{"context": PHONE, "benchmarks": [startup("COLD", "BaselineProfile", 300.0, 500.0)]}]
        self.assertEqual(1, self.run_files(startup_only))
        self.assertEqual(0, self.run_files(startup_only, "--only", "startup"))

    def test_zero_freezes_requires_real_samples_in_every_iteration(self):
        for runs in ([], [[]], [[6.0], []], [[None]], [[-1]], [[float("nan")]]):
            with self.subTest(runs=runs):
                report = suite(EMULATOR)
                report[0]["benchmarks"][-1]["sampledMetrics"]["frameDurationCpuMs"]["runs"] = runs
                self.assertEqual(1, self.run_files(report))

    def test_exactly_700_ms_is_frozen(self):
        self.assertEqual(1, self.run_files(suite(PHONE, convo_frames=[6.0, 700.0])))

    def test_summary_is_written(self):
        with tempfile.TemporaryDirectory() as tmp:
            Path(tmp, "a-benchmarkData.json").write_text(json.dumps(suite(PHONE)[0]), encoding="utf-8")
            summary = Path(tmp, "summary.md")
            budgets.main(["--summary", str(summary), tmp])
            self.assertIn("| cold start TTID (baseline profile) |", summary.read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
