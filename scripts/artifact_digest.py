#!/usr/bin/env python3
"""Phase 194: SHA-256 artifact verification for reproducible release builds.

  sums FILE...            Print `sha256  name` lines (SHA256SUMS format, checkable with `sha256sum -c`).
  content FILE...         Print `content-sha256  name`: the signature-independent digest described below.
  compare DIR_A DIR_B     Compare every APK/AAB present in both directories by content digest; print differing
                          entries and exit 1 on any difference.
  verify SUMS_FILE        Re-hash the files listed in a SHA256SUMS file (relative to its directory).

The content digest hashes every ZIP entry name and its uncompressed bytes in sorted order, skipping JAR (v1)
signature files. APK v2/v3 signatures live outside the ZIP entries, so two builds of the same commit must produce
the same content digest whatever key signed them, and the same file digest when signed with the same RSA key.
The only normalisation is dropping R8's wall-clock `buildTimeNs` from the bundle's tool metadata.
"""
from __future__ import annotations

import hashlib
import json
import re
import sys
import zipfile
from pathlib import Path

SIGNATURE_ENTRY = re.compile(r"^META-INF/([^/]+\.(SF|RSA|DSA|EC)|MANIFEST\.MF)$")
ARTIFACT_SUFFIXES = (".apk", ".aab")
CHUNK = 1 << 20


def file_sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        while chunk := handle.read(CHUNK):
            digest.update(chunk)
    return digest.hexdigest()


# R8 writes its wall-clock build time into the bundle's tool metadata (never delivered to devices).
VOLATILE_JSON = {"BUNDLE-METADATA/com.android.tools/r8.json": {"buildTimeNs"}}


def strip_keys(value, keys: set[str]):
    if isinstance(value, dict):
        return {k: strip_keys(v, keys) for k, v in value.items() if k not in keys}
    if isinstance(value, list):
        return [strip_keys(v, keys) for v in value]
    return value


def normalized(name: str, data: bytes) -> bytes:
    keys = VOLATILE_JSON.get(name)
    if not keys:
        return data
    return json.dumps(strip_keys(json.loads(data), keys), sort_keys=True).encode()


def entry_digests(path: Path) -> dict[str, str]:
    with zipfile.ZipFile(path) as archive:
        return {
            info.filename: hashlib.sha256(normalized(info.filename, archive.read(info))).hexdigest()
            for info in archive.infolist()
            if not info.is_dir() and not SIGNATURE_ENTRY.match(info.filename)
        }


def content_sha256(path: Path) -> str:
    digest = hashlib.sha256()
    for name, value in sorted(entry_digests(path).items()):
        digest.update(name.encode())
        digest.update(b"\0")
        digest.update(value.encode())
        digest.update(b"\n")
    return digest.hexdigest()


def artifacts(directory: Path) -> dict[str, Path]:
    return {p.name: p for p in sorted(directory.rglob("*")) if p.is_file() and p.name.endswith(ARTIFACT_SUFFIXES)}


def cmd_sums(paths: list[str]) -> int:
    for raw in paths:
        path = Path(raw)
        print(f"{file_sha256(path)}  {path.name}")
    return 0


def cmd_content(paths: list[str]) -> int:
    for raw in paths:
        path = Path(raw)
        print(f"{content_sha256(path)}  {path.name}")
    return 0


def cmd_compare(first: str, second: str) -> int:
    a, b = artifacts(Path(first)), artifacts(Path(second))
    if not a:
        print(f"no APK/AAB under {first}")
        return 1
    failures = 0
    for name in sorted(set(a) | set(b)):
        if name not in a or name not in b:
            print(f"MISSING {name} (only in {'first' if name in a else 'second'} build)")
            failures += 1
            continue
        da, db = entry_digests(a[name]), entry_digests(b[name])
        differing = sorted(k for k in set(da) | set(db) if da.get(k) != db.get(k))
        if differing:
            failures += 1
            print(f"DIFFERS {name}: {len(differing)} entries")
            for entry in differing[:20]:
                print(f"    {entry}")
        else:
            print(f"IDENTICAL {name} content-sha256 {content_sha256(a[name])}")
    print(f"reproducibility: {failures} artifact(s) differ")
    return 1 if failures else 0


def cmd_verify(sums_file: str) -> int:
    base = Path(sums_file).parent
    failures = 0
    for line in Path(sums_file).read_text(encoding="utf-8").splitlines():
        parts = line.split()
        if len(parts) < 2:
            continue
        expected, name = parts[0], parts[-1].lstrip("*")
        actual = file_sha256(base / name)
        status = "OK" if actual == expected else "MISMATCH"
        failures += status != "OK"
        print(f"{status} {name}")
    return 1 if failures else 0


def main(argv: list[str]) -> int:
    if len(argv) >= 2 and argv[0] == "sums":
        return cmd_sums(argv[1:])
    if len(argv) >= 2 and argv[0] == "content":
        return cmd_content(argv[1:])
    if len(argv) == 3 and argv[0] == "compare":
        return cmd_compare(argv[1], argv[2])
    if len(argv) == 2 and argv[0] == "verify":
        return cmd_verify(argv[1])
    print(__doc__)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
