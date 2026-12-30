#!/usr/bin/env python3
"""Compare the Android release SDK dependency report with the reviewed JVM notices."""
import argparse
import ast
import csv
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
INVENTORY = ROOT / "third_party/notices/android/JVM-ARTIFACTS.tsv"
REPORT = ROOT / "app/build/outputs/sdk-dependencies/release/sdkDependencies.txt"


def record(entries, coordinate, digest):
    if not re.fullmatch(r"[^:\s]+:[^:\s]+:[^:\s]+", coordinate or ""):
        raise ValueError(f"Invalid Maven coordinate {coordinate!r}")
    if not re.fullmatch(r"[0-9a-f]{64}", digest or ""):
        raise ValueError(f"Invalid SHA-256 for {coordinate}")
    if coordinate in entries:
        raise ValueError(f"Duplicate Maven coordinate {coordinate}")
    entries[coordinate] = digest


def inventory(path):
    entries = {}
    with path.open(encoding="utf-8", newline="") as stream:
        for row in csv.DictReader(stream, delimiter="\t"):
            record(entries, row.get("maven_coordinate"), row.get("artifact_sha256"))
    if not entries:
        raise ValueError(f"Empty inventory {path}")
    return entries


def release(path):
    # AGP writes protobuf text. Top-level blocks end at column zero.
    report = path.read_text(encoding="utf-8")
    entries = {}
    for block in re.findall(r"^library \{\n(.*?)^\}", report, re.M | re.S):
        if "digests {" not in block:
            continue  # Metadata-only dependencies have no artifact to check.
        fields = dict(re.findall(r'^\s*(groupId|artifactId|version): "([^"]+)"$', block, re.M))
        coordinate = ":".join(fields.get(key, "") for key in ("groupId", "artifactId", "version"))
        hashes = re.findall(r'^\s*sha256: (".*")$', block, re.M)
        if len(hashes) != 1:
            raise ValueError(f"Expected one SHA-256 for {coordinate}")
        # Decode the escaped binary string, including three-digit octal byte escapes.
        digest = ast.literal_eval("b" + hashes[0])
        if not isinstance(digest, bytes):
            raise ValueError(f"Invalid digest for {coordinate}")
        record(entries, coordinate, digest.hex())
    if not entries or len(entries) != len(re.findall(r"^\s*sha256:", report, re.M)):
        raise ValueError(f"Unrecognized SDK dependency report {path}")
    return entries


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--report", type=Path, default=REPORT, help="AGP report from :app:assembleRelease")
    parser.add_argument("--inventory", type=Path, default=INVENTORY, help="Reviewed JVM-ARTIFACTS.tsv")
    args = parser.parse_args()
    try:
        expected = inventory(args.inventory)
        actual = release(args.report)
    except (OSError, ValueError, SyntaxError, csv.Error) as error:
        raise SystemExit(str(error)) from error

    errors = []
    for key in sorted(actual.keys() - expected.keys()):
        errors.append(f"Undeclared release dependency {key} ({actual[key]})")
    for key in sorted(expected.keys() - actual.keys()):
        errors.append(f"Missing from release {key}")
    for key in sorted(expected.keys() & actual.keys()):
        if expected[key] != actual[key]:
            errors.append(f"SHA-256 mismatch for {key}, expected {expected[key]}, found {actual[key]}")
    if errors:
        raise SystemExit("\n".join(errors))
    print(f"Verified {len(actual)} Android release dependency coordinates and SHA-256 digests")


if __name__ == "__main__":
    main()
