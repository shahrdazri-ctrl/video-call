#!/usr/bin/env python3
"""Check Persian UI resources and the formatting arguments consumed by Android."""
from collections import Counter
from pathlib import Path
import re
import sys
from xml.etree import ElementTree

ROOT = Path(__file__).resolve().parents[1]
FORMAT = re.compile(r"%(?:\d+\$)?[ +0,.\d]*[sdfc]")


def resources(directory):
    result = {}
    for path in sorted(directory.glob("*.xml")):
        for entry in ElementTree.parse(path).getroot():
            if entry.tag not in ("string", "plurals") or entry.get("translatable") == "false":
                continue
            key = (entry.tag, entry.get("name"))
            if key in result:
                raise ValueError(f"Duplicate {key} in {path}")
            items = [entry] if entry.tag == "string" else list(entry)
            result[key] = {e.get("quantity", "other"): "".join(e.itertext()) for e in items}
    return result


def main():
    errors = []
    total = 0
    for root in (ROOT / "app", ROOT / "feature", ROOT / "core"):
        for directory in root.glob("**/src/main/res/values"):
            default = resources(directory)
            localized = resources(directory.with_name("values-fa"))
            total += len(default)
            prefix = directory.relative_to(ROOT)
            for key in sorted(default.keys() ^ localized.keys()):
                errors.append(f"{prefix} — unmatched resource {key[1]}")
            for key in sorted(default.keys() & localized.keys()):
                if "other" not in localized[key]:
                    errors.append(f"{prefix} — missing plural fallback for {key[1]}")
                for quantity, text in localized[key].items():
                    source = default[key].get(quantity, default[key]["other"])
                    if Counter(FORMAT.findall(source)) != Counter(FORMAT.findall(text)):
                        errors.append(f"{prefix} — format mismatch for {key[1]} ({quantity})")
                    visible = FORMAT.sub("", text).replace(r"\n", "")
                    if not text.strip() or re.search("[A-Za-z]", visible):
                        errors.append(f"{prefix} — check Persian text for {key[1]} ({quantity})")
    if errors or not total:
        print("\n".join(errors) or "No resources found", file=sys.stderr)
        return 1
    print(f"Checked {total} Persian strings and plural resources")
    return 0


if __name__ == "__main__":
    sys.exit(main())
