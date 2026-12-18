#!/usr/bin/env python3
"""Self-test for scripts/compose_stability_gate.py on hand-written Compose compiler reports."""
from __future__ import annotations

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

GATE = Path(__file__).with_name("compose_stability_gate.py")

STABLE = """restartable skippable scheme("[androidx.compose.ui.UiComposable]") fun ChatRow(
  stable row: ChatRowUi
  stable customActions: ImmutableList<CustomAccessibilityAction>? = @static persistentListOf()
)
restartable skippable scheme("[androidx.compose.ui.UiComposable]") fun HomeRoute(
  stable actions: HomeActions
  unstable viewModel: HomeViewModel? = @dynamic hiltViewModel(null, null, $composer, 0, 0b0011)
)
restartable skippable fun Overlay(
  unstable context: Context
  unstable controller: CallPipController
)
"""

UNSTABLE_BUT_SKIPPABLE = """restartable skippable scheme("[androidx.compose.ui.UiComposable]") fun RuleSection(
  stable title: String
  unstable rules: List<FolderRule>
)
"""


class GateTest(unittest.TestCase):
    def run_gate(self, report: str) -> subprocess.CompletedProcess:
        with tempfile.TemporaryDirectory() as tmp:
            reports = Path(tmp, "feature/home/build/compose-reports")
            reports.mkdir(parents=True)
            (reports / "home_release-composables.txt").write_text(report, encoding="utf-8")
            return subprocess.run([sys.executable, str(GATE), f"{tmp}/feature/*/build/compose-reports"],
                                  capture_output=True, text=True, check=False)

    def test_stable_models_and_service_objects_pass(self):
        result = self.run_gate(STABLE)
        self.assertEqual(0, result.returncode, result.stdout)
        self.assertIn("checked 3 restartable composables", result.stdout)

    def test_unstable_collection_fails_even_when_strong_skipping_reports_skippable(self):
        result = self.run_gate(UNSTABLE_BUT_SKIPPABLE)
        self.assertEqual(1, result.returncode, result.stdout)
        self.assertIn("RuleSection(unstable rules: List<FolderRule>)", result.stdout)

    def test_no_reports_is_an_error(self):
        result = subprocess.run([sys.executable, str(GATE), "/nonexistent/compose-reports"], capture_output=True, text=True,
                                check=False)
        self.assertEqual(2, result.returncode)


if __name__ == "__main__":
    unittest.main()
