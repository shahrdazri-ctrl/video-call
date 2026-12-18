#!/usr/bin/env python3
"""Battery, wakelock and Doze audit (phase 186): static rules over the production Kotlin sources and manifests.

  1. wakelock-timeout   every PowerManager wake lock is acquired with a timeout (`acquire(ms)`, never `acquire()`),
                        so a crash or a missed `release()` cannot leave a stuck wakelock.
  2. exact-alarms       no exact / repeating / alarm-clock alarms (they wake the device out of Doze); scheduling goes
                        through WorkManager, which batches into maintenance windows.
  3. periodic-work      every periodic WorkManager request runs at most hourly and declares constraints.
  4. location           every `requestLocationUpdates` is paired with `removeUpdates` in the same file.
  5. foreground-service every service that calls `startForeground` is declared with `android:foregroundServiceType`.
  6. keep-screen-on     FLAG_KEEP_SCREEN_ON / keepScreenOn only on the call surfaces in ALLOWED_KEEP_SCREEN_ON.
  7. heartbeat          relay keep-alives stretch to >= 100 s while dozing or on 2G (HeartbeatPolicy constants).

Usage: scripts/battery_audit.py [--root DIR]   (exit 1 on any finding)
"""
from __future__ import annotations

import argparse
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ANDROID = "{http://schemas.android.com/apk/res/android}"
ALLOWED_KEEP_SCREEN_ON = ("core/webrtc/",)
MIN_PERIOD_MINUTES = 60
MIN_DOZE_HEARTBEAT_MS = 100_000
TIME_UNITS_IN_MINUTES = {"MINUTES": 1, "HOURS": 60, "DAYS": 1440}


def tracked(root: Path, *patterns: str) -> list[Path]:
    try:
        out = subprocess.run(["git", "ls-files", *patterns], cwd=root, capture_output=True, text=True, check=True).stdout
        files = [root / line for line in out.splitlines() if line]
    except (subprocess.CalledProcessError, FileNotFoundError):
        files = [p for pattern in patterns for p in root.rglob(pattern)]
    return [f for f in files if f.exists()]


def is_production(rel: str) -> bool:
    skip = ("/test/", "/androidTest/", "/testDebug/", "/testFixtures/", "/testBenchmarkCorpus/")
    return not rel.startswith(("benchmark/", "build-logic/")) and not any(s in rel for s in skip) and "/build/" not in rel


def audit(root: Path) -> list[str]:
    findings: list[str] = []
    sources = {str(p.relative_to(root)): p.read_text(encoding="utf-8") for p in tracked(root, "*.kt")
               if is_production(str(p.relative_to(root)))}
    manifests = [p for p in tracked(root, "*AndroidManifest.xml") if is_production(str(p.relative_to(root)))]

    for rel, text in sources.items():
        if "WakeLock" in text and re.search(r"\.acquire\(\s*\)", text):
            findings.append(f"wakelock-timeout: {rel} acquires a wake lock without a timeout")
        for m in re.finditer(r"\b(setExactAndAllowWhileIdle|setExact|setAlarmClock|setRepeating|setInexactRepeating)\(", text):
            findings.append(f"exact-alarms: {rel} calls AlarmManager.{m.group(1)}")
        for m in re.finditer(r"PeriodicWorkRequestBuilder<[^>]+>\(\s*([\w.]+)\s*,\s*TimeUnit\.(\w+)\s*\)(.*?)\.build\(\)", text, re.S):
            amount, unit, chain = m.group(1), m.group(2), m.group(3)
            if ".setConstraints(" not in chain:
                findings.append(f"periodic-work: {rel} periodic request without constraints")
            value = resolve_constant(amount, text)
            if value is not None and unit in TIME_UNITS_IN_MINUTES and value * TIME_UNITS_IN_MINUTES[unit] < MIN_PERIOD_MINUTES:
                findings.append(f"periodic-work: {rel} runs every {value} {unit.lower()} (< {MIN_PERIOD_MINUTES} min)")
        if "requestLocationUpdates(" in text and "removeUpdates(" not in text:
            findings.append(f"location: {rel} requests location updates but never removes them")
        if re.search(r"FLAG_KEEP_SCREEN_ON|keepScreenOn\s*=\s*true", text) and not rel.startswith(ALLOWED_KEEP_SCREEN_ON):
            findings.append(f"keep-screen-on: {rel} keeps the screen on outside the call surfaces")

    declared = foreground_services(manifests)
    for rel, text in sources.items():
        if "startForeground(" not in text:
            continue
        for cls in re.findall(r"class (\w+)[^{]*:\s*(?:\w+Service|LifecycleService|Service)\(", text):
            if cls not in declared:
                findings.append(f"foreground-service: {rel} {cls} calls startForeground but has no foregroundServiceType")

    findings.extend(check_heartbeat(sources))
    return findings


def resolve_constant(token: str, text: str) -> int | None:
    token = token.split(".")[-1].rstrip("L")
    if token.replace("_", "").isdigit():
        return int(token.replace("_", ""))
    m = re.search(rf"\b{re.escape(token)}\s*=\s*([\d_]+)L?\b", text)
    return int(m.group(1).replace("_", "")) if m else None


def foreground_services(manifests: list[Path]) -> set[str]:
    names = set()
    for path in manifests:
        try:
            app = ET.parse(path).getroot().find("application")
        except ET.ParseError:
            continue
        for service in [] if app is None else app.findall("service"):
            if service.get(ANDROID + "foregroundServiceType"):
                names.add(service.get(ANDROID + "name", "").split(".")[-1])
    return names


def check_heartbeat(sources: dict[str, str]) -> list[str]:
    policy = next((text for rel, text in sources.items() if rel.endswith("heartbeat/HeartbeatPolicy.kt")), None)
    if policy is None:
        return ["heartbeat: HeartbeatPolicy.kt not found"]
    m = re.search(r"SURVIVAL_OR_DOZE_MILLIS\s*=\s*([\d_]+)L", policy)
    if not m or int(m.group(1).replace("_", "")) < MIN_DOZE_HEARTBEAT_MS:
        return [f"heartbeat: the Doze keep-alive interval must be >= {MIN_DOZE_HEARTBEAT_MS} ms"]
    if not re.search(r"dozing\s*\|\|", policy):
        return ["heartbeat: baseInterval no longer stretches while dozing"]
    return []


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--root", default=str(Path(__file__).resolve().parent.parent))
    args = parser.parse_args(argv)
    findings = audit(Path(args.root))
    for finding in findings:
        print("FAIL " + finding)
    print(f"battery audit: {len(findings)} finding(s)")
    return 1 if findings else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
