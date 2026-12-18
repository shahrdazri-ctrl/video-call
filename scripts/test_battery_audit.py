#!/usr/bin/env python3
"""Self-test for scripts/battery_audit.py: each rule must flag a deliberately wasteful fixture."""
from __future__ import annotations

import importlib.util
import sys
import tempfile
import textwrap
import unittest
from pathlib import Path

SPEC = importlib.util.spec_from_file_location("battery_audit", Path(__file__).with_name("battery_audit.py"))
battery = importlib.util.module_from_spec(SPEC)
sys.modules["battery_audit"] = battery
SPEC.loader.exec_module(battery)

GOOD_POLICY = """
object HeartbeatPolicy {
    const val SURVIVAL_OR_DOZE_MILLIS = 110_000L
    fun baseInterval(dozing: Boolean) = when { dozing || survival -> SURVIVAL_OR_DOZE_MILLIS else -> 25_000L }
}
"""

WASTEFUL = {
    "core/sync/src/main/kotlin/Wake.kt": "class Wake { val lock: PowerManager.WakeLock = x; fun go() { lock.acquire() } }",
    "core/sync/src/main/kotlin/Alarm.kt": "fun arm(am: AlarmManager) { am.setExactAndAllowWhileIdle(RTC_WAKEUP, 0L, pi) }",
    "core/sync/src/main/kotlin/Work.kt": textwrap.dedent("""
        private const val EVERY = 15L
        fun schedule() {
            val r = PeriodicWorkRequestBuilder<SyncWorker>(EVERY, TimeUnit.MINUTES)
                .build()
        }
    """),
    "core/sync/src/main/kotlin/Gps.kt": "fun track(lm: LocationManager) { lm.requestLocationUpdates(GPS, 0L, 0f, l) }",
    "feature/chat/src/main/kotlin/Screen.kt": "fun on(w: Window) { w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }",
    "core/webrtc/src/main/kotlin/Fgs.kt": "class SyncService : Service() { fun up() { startForeground(1, n) } }",
    "core/network/src/main/kotlin/heartbeat/HeartbeatPolicy.kt":
        "object HeartbeatPolicy { const val SURVIVAL_OR_DOZE_MILLIS = 30_000L }",
}

MANIFEST = """<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <application><service android:name=".SyncService" android:exported="false" /></application>
</manifest>
"""


def write(root: Path, files: dict[str, str]) -> None:
    for rel, text in files.items():
        path = root / rel
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")


class BatteryAuditTest(unittest.TestCase):
    def test_every_rule_fires_on_wasteful_code(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            write(root, WASTEFUL | {"core/webrtc/src/main/AndroidManifest.xml": MANIFEST})
            findings = "\n".join(battery.audit(root))
        for rule in ("wakelock-timeout", "exact-alarms", "location", "keep-screen-on", "foreground-service", "heartbeat"):
            self.assertIn(rule + ":", findings)
        self.assertIn("periodic request without constraints", findings)
        self.assertIn("runs every 15 minutes", findings)

    def test_well_behaved_code_passes(self):
        good = {
            "core/sync/src/main/kotlin/Wake.kt": "class Wake { val lock: PowerManager.WakeLock = x; fun go() { lock.acquire(10_000L) } }",
            "core/sync/src/main/kotlin/Work.kt": textwrap.dedent("""
                fun schedule() {
                    val r = PeriodicWorkRequestBuilder<SyncWorker>(12, TimeUnit.HOURS)
                        .setConstraints(c)
                        .build()
                }
            """),
            "core/webrtc/src/main/kotlin/Call.kt": "fun on(w: Window) { w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }",
            "core/network/src/main/kotlin/heartbeat/HeartbeatPolicy.kt": GOOD_POLICY,
            "core/sync/src/test/kotlin/WakeTest.kt": "fun t(lock: WakeLock) { lock.acquire() }",
        }
        with tempfile.TemporaryDirectory() as tmp:
            write(Path(tmp), good)
            self.assertEqual([], battery.audit(Path(tmp)))

    def test_repository_is_clean(self):
        self.assertEqual([], battery.audit(Path(__file__).resolve().parent.parent))


if __name__ == "__main__":
    unittest.main()
