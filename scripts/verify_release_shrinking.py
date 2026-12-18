#!/usr/bin/env python3
"""Phase 191: verify that an R8 full-mode release build kept what reflection and JNI need.

Reads the R8 mapping (every class in the output appears there as `original -> obfuscated:`) and the APK(s):

  * JNI / reflective entry points survive with their original names (libwebrtc, SQLCipher, Cronet, JNA/Vosk, zstd).
  * Generated code survives: Room `_Impl`, Hilt components, kotlinx-serialization `$serializer`s and companions,
    protobuf-lite messages with their `*_` fields.
  * Manifest entry points keep their names.
  * Debug-only code (LeakCanary, StrictMode/ANR diagnostics) is absent.
  * Native libraries are present in each ABI. Every 64-bit ELF supports 16 KiB pages.

Usage: scripts/verify_release_shrinking.py [--mapping PATH] [--apk-dir DIR]
"""
from __future__ import annotations

import argparse
import re
import struct
import sys
import zipfile
from pathlib import Path

KEEP_NAME = [
    # LiveKit ships libwebrtc relocated to livekit.org.webrtc (native library liblkjingle_peerconnection_so.so).
    "livekit.org.webrtc.PeerConnectionFactory",
    "livekit.org.webrtc.PeerConnection",
    "livekit.org.webrtc.VideoFrame",
    "livekit.LivekitModels$TrackInfo",
    "net.zetetic.database.sqlcipher.SQLiteDatabase",
    "net.zetetic.database.sqlcipher.SQLiteConnection",
    "org.chromium.net.CronetEngine",
    "org.chromium.net.UrlRequest$Callback",
    "com.sun.jna.Native",
    "com.sun.jna.Pointer",
    "org.vosk.LibVosk",
    "org.vosk.Model",
    "com.github.luben.zstd.ZstdDictCompress",
    "com.aether.app.AetherApplication",
    "com.aether.app.MainActivity",
    "com.aether.app.startup.AppInitializer",
    "com.aether.core.database.AetherDatabase_Impl",
]

PRESENT = [
    "com.aether.app.DaggerAetherApplication_HiltComponents_SingletonC$SingletonCImpl",
    "com.aether.core.common.navigation.AetherDestination$Chat$$serializer",
]

COMPANION_OWNERS = [
    "com.aether.core.common.navigation.AetherDestination$Chat",
]

PROTO_PACKAGE = "com.aether.core.proto.wire."

FORBIDDEN_PREFIXES = ["leakcanary.", "shark.", "com.aether.app.debug.", "com.squareup.leakcanary."]

SHIPPED_ABIS = ["arm64-v8a", "armeabi-v7a", "x86_64"]

NATIVE_LIBS = [
    "liblkjingle_peerconnection_so.so",
    "libsqlcipher.so",
    "libvosk.so",
    "libjnidispatch.so",
]
NATIVE_PATTERNS = [re.compile(r"libzstd-jni.*\.so")]

# R8 lists classes it removed as `original -> R8$$REMOVED$$CLASS$$N:`.
REMOVED_PREFIX = "R8$$REMOVED$$"
CLASS_LINE = re.compile(r"^(\S+) -> (\S+):$")
FIELD_LINE = re.compile(r"^\s+(?:\d+:\d+:)?(\S+) (\S+) -> (\S+)$")


def parse_mapping(path: Path) -> tuple[dict[str, str], dict[str, dict[str, str]]]:
    classes: dict[str, str] = {}
    members: dict[str, dict[str, str]] = {}
    current = None
    for line in path.read_text(encoding="utf-8").splitlines():
        if line.startswith("#"):
            continue
        match = CLASS_LINE.match(line)
        if match:
            current = match.group(1)
            if match.group(2).startswith(REMOVED_PREFIX):
                continue
            classes[current] = match.group(2)
            members.setdefault(current, {})
            continue
        field = FIELD_LINE.match(line)
        if field and current and "(" not in field.group(2):
            members[current][field.group(2)] = field.group(3)
    return classes, members


def supports_16k_pages(data: bytes) -> bool:
    """Check ELF64 load segments, including the file and virtual address relationship."""
    if len(data) < 64 or data[:6] != b"\x7fELF\x02\x01":
        return False
    table, = struct.unpack_from("<Q", data, 32)
    stride, count = struct.unpack_from("<HH", data, 54)
    if stride < 56 or table + stride * count > len(data):
        return False
    found = False
    for pos in range(table, table + stride * count, stride):
        kind, _, offset, address, _, _, _, alignment = struct.unpack_from("<II6Q", data, pos)
        if kind != 1:  # PT_LOAD
            continue
        found = True
        if alignment < 16384 or alignment & (alignment - 1) or (address - offset) % alignment:
            return False
    return found


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--mapping", default="app/build/outputs/mapping/release/mapping.txt")
    parser.add_argument("--apk-dir", default="app/build/outputs/apk/release")
    args = parser.parse_args()

    failures: list[str] = []
    classes, members = parse_mapping(Path(args.mapping))

    for name in KEEP_NAME:
        if name not in classes:
            failures.append(f"{name} was removed by R8")
        elif classes[name] != name:
            failures.append(f"{name} was renamed to {classes[name]} (JNI/reflection needs the original name)")
    for name in PRESENT:
        if name not in classes:
            failures.append(f"{name} was removed by R8")
    for owner in COMPANION_OWNERS:
        if f"{owner}$Companion" not in classes:
            failures.append(f"{owner}.Companion (serializer lookup) was removed")

    # java_multiple_files: every top-level class in the package is a message, enum or OrBuilder interface.
    protos = [c for c in classes if c.startswith(PROTO_PACKAGE) and "$" not in c and not c.endswith("OrBuilder")]
    if not protos:
        failures.append(f"no protobuf-lite messages from {PROTO_PACKAGE} survived")
    failures.extend(f"protobuf message renamed: {c} -> {classes[c]}" for c in protos if classes[c] != c)
    renamed_fields = [
        f"{owner}.{field} -> {obf}"
        for owner in protos
        for field, obf in members.get(owner, {}).items()
        if field.endswith("_") and obf != field
    ]
    failures.extend(f"protobuf field renamed: {entry}" for entry in renamed_fields)

    leaked = sorted(c for c in classes if any(c.startswith(p) for p in FORBIDDEN_PREFIXES))
    if leaked:
        failures.append(f"debug-only classes in release: {leaked[:5]}{' …' if len(leaked) > 5 else ''}")

    apks = sorted(Path(args.apk_dir).glob("*.apk"))
    if not apks:
        failures.append(f"no APK in {args.apk_dir}")
    abis: dict[str, set[str]] = {}
    for apk in apks:
        with zipfile.ZipFile(apk) as archive:
            for entry in archive.namelist():
                parts = entry.split("/")
                if len(parts) == 3 and parts[0] == "lib":
                    abis.setdefault(parts[1], set()).add(parts[2])
                    if parts[1] in {"arm64-v8a", "x86_64"} and entry.endswith(".so"):
                        if not supports_16k_pages(archive.read(entry)):
                            failures.append(f"{entry} does not support 16 KiB pages")
    for abi in SHIPPED_ABIS:
        libs = abis.get(abi, set())
        if not libs:
            failures.append(f"{abi}: no native libraries packaged")
            continue
        for lib in NATIVE_LIBS:
            if lib not in libs:
                failures.append(f"{abi}: {lib} missing")
        for pattern in NATIVE_PATTERNS:
            if not any(pattern.fullmatch(lib) for lib in libs):
                failures.append(f"{abi}: no library matching {pattern.pattern}")

    print(f"mapping: {len(classes)} classes, {len(protos)} protobuf messages checked; ABIs: {sorted(abis)}")
    for failure in failures:
        print(f"FAIL {failure}")
    print(f"release shrinking: {len(failures)} problem(s)")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
