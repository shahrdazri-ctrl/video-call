#!/usr/bin/env python3
"""Doze battery report (phase 186) from the dumps `:benchmark` DozeBatteryTest writes.

Reads `doze-meta.txt` (uid, window) and `doze-batterystats-checkin.txt` (`dumpsys batterystats --checkin`, reset at
the start of the Doze window) and reports, for the app's uid:

  - partial wakelock time and its share of the window          budget: < 1 % of the window
  - wakeup alarms delivered (`wua`) and jobs run (`jb`)
  - estimated power use (`pwi` uid line, mAh) extrapolated to 12 h against the battery capacity (`pws`)
                                                                budget: < 1.5 % of the battery over 12 h

Battery estimates come from the device's power profile; an emulator's profile is synthetic, so with the default
`--enforce auto` emulator numbers are reported but not enforced (a stuck wakelock is asserted by the test itself).
Usage: scripts/battery_report.py [--enforce auto|always|never] [--summary FILE] DIR
"""
from __future__ import annotations

import argparse
import sys
from dataclasses import dataclass
from pathlib import Path

DRAIN_BUDGET_PERCENT_12H = 1.5
WAKELOCK_BUDGET_SHARE = 0.01
HOURS = 12
EMULATOR_MARKERS = ("sdk_gphone", "emulator", "goldfish", "ranchu", "generic_x86", "(avd)")


@dataclass(frozen=True)
class Report:
    window_minutes: float
    wakelock_ms: int
    wakeup_alarms: int
    jobs: int
    app_mah: float | None
    capacity_mah: float | None
    emulator: bool

    @property
    def wakelock_share(self) -> float:
        return self.wakelock_ms / (self.window_minutes * 60_000) if self.window_minutes else 0.0

    @property
    def drain_percent_12h(self) -> float | None:
        if self.app_mah is None or not self.capacity_mah or not self.window_minutes:
            return None
        return self.app_mah * (HOURS * 60 / self.window_minutes) / self.capacity_mah * 100


def parse(meta: str, checkin: str, device_hint: str = "") -> Report:
    values = dict(line.split("=", 1) for line in meta.splitlines() if "=" in line)
    uid = values["uid"].strip()
    window = float(values.get("windowMinutes", "0"))
    wakelock_ms = alarms = jobs = 0
    app_mah = capacity = None
    emulator = any(marker in (checkin + device_hint).lower() for marker in EMULATOR_MARKERS)
    for line in checkin.splitlines():
        fields = line.split(",")
        if len(fields) < 5 or fields[2] != "l":
            continue
        owner, kind = fields[1], fields[3]
        if kind == "pws" and len(fields) > 4:
            capacity = _float(fields[4])
        if owner != uid:
            continue
        if kind == "wl" and len(fields) > 9:
            wakelock_ms += int(_float(fields[8]) or 0)
        elif kind == "wua" and len(fields) > 5:
            alarms += int(_float(fields[5]) or 0)
        elif kind == "jb" and len(fields) > 6:
            jobs += int(_float(fields[6]) or 0)
        elif kind == "pwi" and len(fields) > 5 and fields[4] == "uid":
            app_mah = (app_mah or 0.0) + (_float(fields[5]) or 0.0)
    return Report(window, wakelock_ms, alarms, jobs, app_mah, capacity, emulator)


def _float(text: str) -> float | None:
    try:
        return float(text)
    except ValueError:
        return None


def failures(report: Report, enforce: str) -> list[str]:
    problems = []
    if report.wakelock_share >= WAKELOCK_BUDGET_SHARE:
        problems.append(f"partial wakelocks held {report.wakelock_share:.2%} of the Doze window (budget < 1%)")
    drain = report.drain_percent_12h
    if drain is None:
        problems.append("no power estimate for the app uid / battery capacity in the checkin dump")
    elif drain >= DRAIN_BUDGET_PERCENT_12H:
        problems.append(f"estimated drain {drain:.2f}% over 12 h (budget < {DRAIN_BUDGET_PERCENT_12H}%)")
    if enforce == "never" or (enforce == "auto" and report.emulator):
        return []
    return problems


def render(report: Report) -> str:
    drain = report.drain_percent_12h
    rows = [
        ("Doze window", f"{report.window_minutes:g} min"),
        ("Partial wakelock time", f"{report.wakelock_ms} ms ({report.wakelock_share:.3%})"),
        ("Wakeup alarms", str(report.wakeup_alarms)),
        ("Jobs run", str(report.jobs)),
        ("Estimated app drain", "n/a" if report.app_mah is None else f"{report.app_mah:.3f} mAh"),
        ("Extrapolated 12 h drain", "n/a" if drain is None else f"{drain:.3f}% (budget < {DRAIN_BUDGET_PERCENT_12H}%)"),
        ("Device", "emulator (power profile synthetic)" if report.emulator else "device"),
    ]
    return "\n".join(["| Metric | Value |", "|---|---|"] + [f"| {k} | {v} |" for k, v in rows])


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("dir", help="directory searched for doze-meta.txt and doze-batterystats-checkin.txt")
    parser.add_argument("--enforce", choices=("auto", "always", "never"), default="auto")
    parser.add_argument("--summary")
    args = parser.parse_args(argv)
    root = Path(args.dir)
    metas = sorted(root.rglob("doze-meta.txt"))
    if not metas:
        print("no doze-meta.txt found (did DozeBatteryTest run?)")
        return 1
    status = 0
    for meta in metas:
        checkin = meta.with_name("doze-batterystats-checkin.txt")
        if not checkin.exists():
            print(f"{checkin} missing")
            return 1
        report = parse(meta.read_text(encoding="utf-8"), checkin.read_text(encoding="utf-8"), str(meta.parent))
        table = render(report)
        print(table)
        if args.summary:
            with open(args.summary, "a", encoding="utf-8") as out:
                out.write("### Doze battery report\n\n" + table + "\n")
        for problem in failures(report, args.enforce):
            print("FAIL " + problem)
            status = 1
    return status


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
