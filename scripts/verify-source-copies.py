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
PUBLIC_INDEX = ROOT / "third_party/notices/Hearth-SOURCES.tsv"
PUBLIC_REVISIONS = {
    "original/common/": "522af5b137fc705fab34359b0fee66288dbc9ba8",
    "current/": "9c1d9a025f8cb2955f8dc99fc9c3b35c2dea5805",
}


def digest(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--original", type=Path)
    parser.add_argument("--current", type=Path)
    args = parser.parse_args()
    checked = 0
    public_rows = []
    failures = []
    for line in MANIFEST.read_text().splitlines():
        if not line or line.startswith("#"):
            continue
        local_name, source_name, expected = line.split("\t")
        for prefix, revision in PUBLIC_REVISIONS.items():
            if source_name.startswith(prefix):
                relative = source_name.split("/", 1)[1]
                url = f"https://github.com/Sal7one/Hearth/blob/{revision}/common-jni/src/main/cpp/{relative}"
                public_rows.append(f"{local_name}\t{expected}\t{url}")
        local = ROOT / local_name
        if not local.is_file() or digest(local) != expected:
            failures.append(f"private copy differs: {local_name}")
        source_root = args.original if source_name.startswith("original/") else args.current
        if source_root:
            source = source_root / "common-jni/src/main/cpp" / source_name.split("/", 1)[1]
            if not source.is_file() or digest(source) != expected:
                failures.append(f"pinned source differs: {source_name}")
        checked += 1
    header = "editor_path\tsha256\tapache_2_0_source"
    if PUBLIC_INDEX.read_text(encoding="utf-8").splitlines() != [header, *sorted(public_rows)]:
        failures.append("Public Hearth attribution differs from the native source ledger")
    for failure in failures:
        print(failure, file=sys.stderr)
    print(f"Source copies checked: {checked}; public source links: {len(public_rows)}; mismatches: {len(failures)}")
    return 1 if failures else 0


if __name__ == "__main__":
    raise SystemExit(main())
