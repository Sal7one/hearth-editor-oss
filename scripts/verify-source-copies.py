#!/usr/bin/env python3
"""Verify exact compatibility-source bytes against the recorded provenance.

With --original and --current, also compare to the two pinned working trees.
This checks source identity, not behavior, security, or redistribution rights.
"""
import argparse
import hashlib
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[1]
MANIFEST = ROOT / "docs/source-copies.tsv"


def digest(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--original", type=Path)
    parser.add_argument("--current", type=Path)
    args = parser.parse_args()
    checked = 0
    failures = []
    for line in MANIFEST.read_text().splitlines():
        if not line or line.startswith("#"):
            continue
        local_name, source_name, expected = line.split("\t")
        local = ROOT / local_name
        if not local.is_file() or digest(local) != expected:
            failures.append(f"private copy differs: {local_name}")
        source_root = args.original if source_name.startswith("original/") else args.current
        if source_root:
            source = source_root / "common-jni/src/main/cpp" / source_name.split("/", 1)[1]
            if not source.is_file() or digest(source) != expected:
                failures.append(f"pinned source differs: {source_name}")
        checked += 1
    for failure in failures:
        print(failure, file=sys.stderr)
    print(f"Source copies checked: {checked}; mismatches: {len(failures)}")
    return 1 if failures else 0


if __name__ == "__main__":
    raise SystemExit(main())
