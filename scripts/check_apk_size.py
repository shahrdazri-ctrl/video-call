#!/usr/bin/env python3
"""Phase 192: release size budget and asset hygiene.

  * The arm64-v8a base APK must stay under the budget (default 25 MB, master prompt §7). With per-ABI splits
    (-Paether.abiSplits=true) the arm64-v8a split is measured; with a multi-ABI APK the other ABIs' native
    libraries are subtracted to get what an arm64 device receives.
  * The App Bundle (when given) may only carry the shipped ABIs.
  * Raster images in source sets must be WebP (or tiny), and no speech/ML model or archive may sit in assets:
    transcription models are delivered on demand (VoskModelCatalog, SHA-256 pinned), never in the base.

Usage: scripts/check_apk_size.py [--apk-dir DIR] [--aab PATH] [--budget-mb 25]
"""
from __future__ import annotations

import argparse
import subprocess
import sys
import zipfile
from pathlib import Path

SHIPPED_ABIS = {"arm64-v8a", "armeabi-v7a", "x86_64"}
TARGET_ABI = "arm64-v8a"
MAX_RASTER_BYTES = 16 * 1024
MODEL_SUFFIXES = (".zip", ".tflite", ".onnx", ".bin", ".ggml", ".gguf", ".pt", ".mdl", ".fst")
MB = 1024 * 1024


def abi_of(entry: str) -> str | None:
    parts = entry.split("/")
    if len(parts) >= 3 and parts[-3] == "lib":
        return parts[-2]
    return None


def arm64_size(apk_dir: Path) -> tuple[int, str]:
    apks = sorted(apk_dir.glob("*.apk"))
    if not apks:
        raise SystemExit(f"no APK in {apk_dir}")
    split = [a for a in apks if TARGET_ABI in a.name]
    if split:
        return split[0].stat().st_size, split[0].name
    apk = apks[0]
    with zipfile.ZipFile(apk) as archive:
        others = sum(i.compress_size for i in archive.infolist() if abi_of(i.filename) not in (None, TARGET_ABI))
    return apk.stat().st_size - others, f"{apk.name} minus other ABIs"


def bundle_abis(aab: Path) -> set[str]:
    with zipfile.ZipFile(aab) as archive:
        return {abi for name in archive.namelist() if (abi := abi_of(name))}


def tracked(*patterns: str) -> list[str]:
    out = subprocess.run(["git", "ls-files", *patterns], check=True, capture_output=True, text=True)
    return [line for line in out.stdout.splitlines() if line]


def asset_findings() -> list[str]:
    findings = []
    production = [p for p in tracked() if "/src/main/" in p]
    for path in production:
        lower = path.lower()
        if "/res/" in path and lower.endswith((".png", ".jpg", ".jpeg")) and not lower.endswith(".9.png"):
            size = Path(path).stat().st_size
            if size > MAX_RASTER_BYTES:
                findings.append(f"{path}: {size // 1024} KB raster image; convert to WebP or a vector drawable")
        if "/assets/" in path and lower.endswith(MODEL_SUFFIXES):
            findings.append(f"{path}: model/archive in base assets; deliver it on demand")
    return findings


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--apk-dir", default="app/build/outputs/apk/release")
    parser.add_argument("--aab", default=None)
    parser.add_argument("--budget-mb", type=float, default=25.0)
    args = parser.parse_args()

    failures = asset_findings()
    size, source = arm64_size(Path(args.apk_dir))
    print(f"{TARGET_ABI} APK: {size / MB:.2f} MB ({source}); budget {args.budget_mb:.0f} MB")
    if size > args.budget_mb * MB:
        failures.append(f"{TARGET_ABI} APK is {size / MB:.2f} MB, over the {args.budget_mb:.0f} MB budget")
    if args.aab:
        abis = bundle_abis(Path(args.aab))
        print(f"bundle ABIs: {sorted(abis)}")
        if abis != SHIPPED_ABIS:
            failures.append(f"bundle ABIs {sorted(abis)} differ from shipped {sorted(SHIPPED_ABIS)}")
    for failure in failures:
        print(f"FAIL {failure}")
    print(f"size check: {len(failures)} problem(s)")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
