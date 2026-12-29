#!/usr/bin/env python3
"""Check the two pinned Kotlin library source baselines before API migration."""
import argparse
import hashlib
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[1]


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--original", required=True, type=Path)
    parser.add_argument("--current", required=True, type=Path)
    args = parser.parse_args()
    roots = {"original": args.original, "current": args.current}
    failures = []
    count = 0
    for line in (ROOT / "docs/kotlin-api-source-ledger.tsv").read_text().splitlines():
        if not line or line.startswith("#"):
            continue
        source, relative, expected, status = line.split("\t")
        path = roots[source] / relative
        if status != "pending-parity" and not status.startswith("verified-parity:"):
            failures.append(f"Unrecognized migration status: {status} ({relative})")
        if not path.is_file() or hashlib.sha256(path.read_bytes()).hexdigest() != expected:
            failures.append(f"Kotlin API source changed: {source}/{relative}")
        count += 1
    for failure in failures:
        print(failure, file=sys.stderr)
    print(f"Kotlin library source files: {count}; mismatches: {len(failures)}")
    return 1 if failures else 0


if __name__ == "__main__":
    raise SystemExit(main())
