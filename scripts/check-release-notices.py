#!/usr/bin/env python3
"""Compare reviewed notices with source files and the actual release APK."""
import argparse
from collections import Counter
from hashlib import sha256
import json
from pathlib import Path
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
INVENTORY = ROOT / "scripts/release-notices.sha256"
HEARTH = "assets/notices/hearth/"
COMPOSE = "assets/composeResources/dev.hearth.core.ui.resources/files/licenses/"


def notices():
    for name in ("LICENSE", "THIRD_PARTY_NOTICES.md", "TRADEMARKS.md"):
        yield HEARTH + name, ROOT / name
    for prefix, directory, pattern in (
        (HEARTH, "third_party/notices", "**/*"),
        ("assets/notices/", "app/src/main/assets/notices", "**/*"),
        ("assets/fonts/", "app/src/main/assets/fonts", "*-OFL.txt"),
        (COMPOSE, "core-ui/src/commonMain/composeResources/files/licenses", "**/OFL.txt"),
    ):
        base = ROOT / directory
        for source in base.glob(pattern):
            if source.is_file() and not source.name.startswith("."):
                yield prefix + source.relative_to(base).as_posix(), source


def inventory():
    entries = {}
    for name, source in notices():
        if name in entries or source.is_symlink() or not source.stat().st_size:
            raise SystemExit(f"Invalid or duplicate notice {source}")
        entries[name] = sha256(source.read_bytes()).hexdigest()
    return entries


def check_apk(apk, expected):
    with ZipFile(apk) as archive:
        counts = Counter(archive.namelist())
        for name, digest in expected.items():
            if counts[name] != 1:
                raise SystemExit(f"Expected one copy of {name}, found {counts[name]}")
            if sha256(archive.read(name)).hexdigest() != digest:
                raise SystemExit(f"Changed APK notice {name}")
        extra = [n for n in counts if n.startswith(HEARTH) and not n.endswith("/") and n not in expected]
        if extra:
            raise SystemExit(f"Unexpected Hearth notices {extra}")
    print(f"Verified {len(expected)} packaged notices in {apk}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--write", action="store_true", help="Refresh digests after reviewing license changes")
    mode.add_argument("--apk", type=Path)
    mode.add_argument("--apk-dir", type=Path, help="Use the APK named by AGP output-metadata.json")
    args = parser.parse_args()
    expected = inventory()
    contents = "".join(f"{h}  {name}\n" for name, h in sorted(expected.items()))
    if args.write:
        INVENTORY.write_text(contents, encoding="utf-8")
    elif INVENTORY.read_text(encoding="utf-8") != contents:
        raise SystemExit("Notice inventory changed. Review the distribution terms before updating release-notices.sha256.")
    print(f"Checked {len(expected)} source notices")
    if args.apk_dir:
        metadata = json.loads((args.apk_dir / "output-metadata.json").read_text())
        if metadata["variantName"] != "release" or not metadata["elements"]:
            raise SystemExit("Expected release APK metadata")
        for item in metadata["elements"]:
            check_apk(args.apk_dir / item["outputFile"], expected)
    elif args.apk:
        check_apk(args.apk, expected)


if __name__ == "__main__":
    main()
