#!/usr/bin/env python3
"""Self-test for scripts/battery_report.py on a hand-written `dumpsys batterystats --checkin` excerpt."""
from __future__ import annotations

import importlib.util
import sys
import tempfile
import unittest
from pathlib import Path

SPEC = importlib.util.spec_from_file_location("battery_report", Path(__file__).with_name("battery_report.py"))
report_module = importlib.util.module_from_spec(SPEC)
sys.modules["battery_report"] = report_module
SPEC.loader.exec_module(report_module)

META = "uid=10187\nwindowMinutes=10\n"


def checkin(wakelock_ms: int = 120, app_mah: float = 0.05, capacity: float = 4000) -> str:
    return "\n".join([
        "9,0,i,vers,36,214,UQ1A,UQ1A",
        f"9,0,l,pws,{capacity},12.5,10,20",
        f"9,10187,l,wl,*job*/com.aether.messenger/androidx.work.impl.background.systemjob.SystemJobService,0,f,0,{wakelock_ms},p,2,0,w,0",
        "9,10187,l,wl,aether:push,0,f,0,30,p,1,0,w,0",
        "9,10187,l,wua,*walarm*:com.aether.messenger/androidx.work,3",
        "9,10187,l,jb,com.aether.messenger/androidx.work.impl.background.systemjob.SystemJobService,850,2",
        f"9,10187,l,pwi,uid,{app_mah},0,0,0",
        "9,10099,l,pwi,uid,3.5,0,0,0",
        "9,10099,l,wl,other,0,f,0,999999,p,9,0,w,0",
    ])


class BatteryReportTest(unittest.TestCase):
    def test_parses_only_the_app_uid(self):
        r = report_module.parse(META, checkin())
        self.assertEqual(150, r.wakelock_ms)
        self.assertEqual(3, r.wakeup_alarms)
        self.assertEqual(2, r.jobs)
        self.assertAlmostEqual(0.05, r.app_mah)
        # 0.05 mAh per 10 min -> 3.6 mAh per 12 h -> 0.09 % of 4000 mAh
        self.assertAlmostEqual(0.09, r.drain_percent_12h, places=6)
        self.assertEqual([], report_module.failures(r, "always"))

    def test_budgets(self):
        heavy = report_module.parse(META, checkin(wakelock_ms=7_000, app_mah=1.0))
        problems = report_module.failures(heavy, "always")
        self.assertTrue(any("wakelocks held" in p for p in problems))
        self.assertTrue(any("estimated drain" in p for p in problems))
        missing = report_module.parse(META, "9,0,l,pws,4000,1,1,1")
        self.assertTrue(any("no power estimate" in p for p in report_module.failures(missing, "always")))

    def test_emulator_results_are_informational_by_default(self):
        heavy = report_module.parse(META, checkin(app_mah=5.0), "connected/Pixel_6(AVD) - 14")
        self.assertTrue(heavy.emulator)
        self.assertEqual([], report_module.failures(heavy, "auto"))
        self.assertNotEqual([], report_module.failures(heavy, "always"))

    def test_cli_reads_the_test_output_directory(self):
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp, "benchmarkRelease/connected/Pixel 8 - 14")
            out.mkdir(parents=True)
            (out / "doze-meta.txt").write_text(META, encoding="utf-8")
            (out / "doze-batterystats-checkin.txt").write_text(checkin(), encoding="utf-8")
            self.assertEqual(0, report_module.main([tmp, "--enforce", "always"]))
            (out / "doze-batterystats-checkin.txt").write_text(checkin(app_mah=2.0), encoding="utf-8")
            self.assertEqual(1, report_module.main([tmp, "--enforce", "always"]))
        with tempfile.TemporaryDirectory() as empty:
            self.assertEqual(1, report_module.main([empty]))


if __name__ == "__main__":
    unittest.main()
