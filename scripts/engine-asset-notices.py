#!/usr/bin/env python3
"""Verify Craft asset notices against the pinned sources and optional release APK.

Uses only the Python 3.9+ standard library and the existing Cargo cache. See
third_party/notices/engine-assets/README.md for the scope and build commands.
"""
import argparse
from hashlib import sha256
import json
import os
from pathlib import Path
import re
import struct
import subprocess
import tarfile
import zipfile

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "third_party/notices/engine-assets"
CARGO = Path(os.environ.get("CARGO_HOME", Path.home() / ".cargo")).expanduser()
LIBRARY = "lib/arm64-v8a/libhearth_craft.so"
PACKAGED = "assets/notices/hearth/engine-assets/"
REV = "a7a019e1a4b923a2cd3d75f367214e3d56f92c6f"
JPEG = "jpeg-encoder-0.7.1"
CC_HASH = "9ba9550ad48438d0836ddab3da480b3b69ffa0aac7b7878b5a0039e7ab429411"


def require(ok, message):
    if not ok:
        raise ValueError(message)


def checkout(path, revision):
    head = subprocess.check_output(["git", "-C", str(path), "rev-parse", "HEAD"], text=True).strip()
    require(head == revision, f"Expected {revision} at {path}, found {head}")
    return path


def sources():
    pins = json.loads((ROOT / "backends/craft/sources.lock.json").read_text())["sources"]
    readme = (OUT / "README.md").read_text(encoding="utf-8")
    projects = {}
    for pin in pins:
        if pin["id"] in ("photocraft", "filmcraft"):
            require(pin["revision"] in readme, f"Review asset links for {pin['id']}")
            projects[pin["id"]] = checkout(ROOT / pin["path"], pin["revision"])
    require(REV in readme and JPEG in readme, "Review craft-libs and JPEG asset credits")
    lock = (ROOT / "backends/craft-native/Cargo.lock").read_text()
    require(f'craft-libs?rev={REV}#{REV}"' in lock, "Review new craft-libs assets")
    paths = sorted(CARGO.glob(f"git/checkouts/craft-libs-*/{REV[:7]}"))
    require(len(paths) == 1, f"Expected craft-libs {REV} under {CARGO}/git/checkouts")
    projects["craft-libs"] = checkout(paths[0], REV)
    return projects, lock


def jpeg_notices(lock):
    # The craft-libs repository retains older 0.6.1 notices. Read the locked
    # encoder's actual notices from its integrity-checked crates.io archive.
    match = re.search(r'name = "jpeg-encoder"\nversion = "0\.7\.1"\nsource = "[^"]+"\nchecksum = "(\w+)"', lock)
    require(match, "Review new JPEG encoder")
    archives = sorted(CARGO.glob(f"registry/cache/*/{JPEG}.crate"))
    require(archives and sha256(archives[0].read_bytes()).hexdigest() == match[1],
            "Missing or mismatched JPEG encoder archive in Cargo cache")
    with tarfile.open(archives[0]) as archive:
        def read(name):
            return archive.extractfile(f"{JPEG}/{name}").read()
        copies = {f"{JPEG}-{name}.txt": read(name) for name in ("LICENSE-APACHE", "LICENSE-MIT", "LICENSE-IJG")}
        for name, source in (("IJG", "src/fdct.rs"), ("SIMD", "src/avx2/fdct.rs")):
            data = read(source)
            require(data.startswith(b"/*"), f"Review {source} header")
            copies[f"{JPEG}-{name}-NOTICE.txt"] = data[:data.index(b"*/") + 2] + b"\n"
        return copies


def notices(projects, lock):
    photo, film, libs = (projects[name] for name in ("photocraft", "filmcraft", "craft-libs"))
    result = jpeg_notices(lock)
    for name in ("LICENSE-DE-MORPHY.txt", "LICENSE-SCOWL.txt"):
        result[name] = (photo / "assets/dict" / name).read_bytes()
    result["LICENSE-libfacedetection.txt"] = (photo / "crates/algo/data/LICENSE-libfacedetection.txt").read_bytes()
    for item in sorted((film / "assets/fonts").glob("OFL-*.txt")):
        result[item.name] = item.read_bytes()
    for item in (photo / "assets/fonts").glob("OFL-*.txt"):
        require(result.get(item.name) == item.read_bytes(), f"Review additional font license {item}")
    for name, path in {
        "craft-libs-NOTICE.txt": "NOTICE",
        "craft-libs-LICENSE-MIT.txt": "LICENSE-MIT",
        "craft-libs-LICENSE-APACHE.txt": "LICENSE-APACHE",
        "craft-text-LICENSE-SCOWL.txt": "crates/text/assets/spell/LICENSE-SCOWL.txt",
        "PDF-Fonts-LICENSE.txt": "vendor/hayro-interpret/assets/LICENSE_FOXIT",
        "PDF-CMaps-LICENSE.txt": "vendor/hayro-cmap/assets/LICENSE.txt",
        "CC0-1.0.txt": "vendor/hayro-interpret/assets/CGATS_LICENSE.txt",
    }.items():
        result[name] = (libs / path).read_bytes()
    # Keep the original descriptions of each conversion, credits and source URLs.
    rows = []
    for project, terms in {
        "photocraft": ("assets/dict/", "libfacedetection.bin", "temperature_tint.bin", "vibrance_modern.bin"),
        "craft-libs": ("font-store/index/", "spectral_table.rs", "cms/profiles/", "Foxit", "cmaps.brotli", "CGATS001Compat"),
    }.items():
        text = (projects[project] / "ATTRIBUTION.md").read_text()
        for term in terms:
            require(any(term in line and line.startswith("|") for line in text.splitlines()), f"Missing credit for {term}")
        rows.append(f"{project} / ATTRIBUTION.md\n")
        rows.extend(line for line in text.splitlines() if line.startswith("|") and any(term in line for term in terms))
        rows.append("")
    for item in sorted((film / "assets/fonts").glob("*.ttf.attribution")):
        rows.append(item.read_text())
    result["Asset-credits.txt"] = "\n".join(rows).encode()
    return result


def asset_files(projects):
    files = {
        "filmcraft": ["assets/fonts/*.ttf"],
        "photocraft": ["assets/dict/*.gz", "crates/algo/data/*.bin", "crates/compose/src/adjust/*.bin"],
        "craft-libs": ["crates/font-store/index/sources.json", "crates/font-store/index/indexes/*.gz",
                       "crates/cms/profiles/*.icc", "crates/text/assets/spell/*.deflate",
                       "vendor/hayro-interpret/assets/*.pfb", "vendor/hayro-interpret/assets/*.icc",
                       "vendor/hayro-cmap/assets/*.brotli"],
    }
    for project, patterns in files.items():
        folder = projects[project]
        for pattern in patterns:
            paths = sorted(folder.glob(pattern))
            require(paths, f"No matches for {project}/{pattern}")
            for path in paths:
                yield project + "/" + path.relative_to(folder).as_posix(), path.read_bytes()
    for item in (projects["photocraft"] / "assets/fonts").glob("*.ttf"):
        require(item.read_bytes() == (projects["filmcraft"] / "assets/fonts" / item.name).read_bytes(),
                f"Review changed PhotoCraft font {item}")


def audit_library(blob, projects):
    for name, asset in asset_files(projects):
        require(asset in blob, f"Expected embedded asset missing from {LIBRARY}: {name}")
    # First ARRI D21 color matrix from craft-develop's generated spectral_table.rs.
    require(struct.pack("<ddd", 0.933065, -0.03997, 0.042177) in blob, "Recheck camera table attribution")
    for path in ("crates/proof/data/en-words.dic", "crates/proof/data/en-extra.txt",
                 "crates/cms/tests/data/FOGRA39.txt", "crates/cms/data/FOGRA51.txt", "crates/cms/data/FOGRA52.txt"):
        require((projects["craft-libs"] / path).read_bytes() not in blob, f"Review newly bundled data {path}")
    # Distinct file prefixes from the optional craft-i18n inputs in PhotoCraft's
    # craft-i18n.rev. Detect a change of packaging without downloading dictionaries.
    for prefix in (b"% title: German Hy", b"% title: Hyphenati", b"% title: DesignCra",
                   b"# Affix file for e", b"# English spelling", b"# Russian spelling",
                   bytes.fromhex("9cfdcb92e3da92250896917891f6703fe7de")):
        require(prefix not in blob, "Review optional spelling or hyphenation data before redistribution")
    print(f"Checked {LIBRARY}, {len(blob)} bytes, SHA-256 {sha256(blob).hexdigest()}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--write", action="store_true", help="refresh the copies after license review")
    mode.add_argument("--check", action="store_true", help="compare checked-in notices (default)")
    parser.add_argument("--apk", type=Path, help="also verify native assets and bundled notices in the release APK")
    parser.add_argument("--library", type=Path, help="also verify an extracted libhearth_craft.so")
    args = parser.parse_args()
    projects, lock = sources()
    copies = notices(projects, lock)
    manifest = ["source\tbytes\tsha256"]
    for name, data in asset_files(projects):
        manifest.append(f"{name}\t{len(data)}\t{sha256(data).hexdigest()}")
    copies["Assets.tsv"] = ("\n".join(manifest) + "\n").encode()
    require(sha256((OUT / "CC-BY-4.0.txt").read_bytes()).hexdigest() == CC_HASH,
            "Restore https://creativecommons.org/licenses/by/4.0/legalcode.txt")
    for name, data in copies.items():
        path = OUT / name
        if args.write:
            path.write_bytes(data)
        require(path.read_bytes() == data, f"Outdated {name}")
    expected = set(copies) | {"README.md", "CC-BY-4.0.txt"}
    require(expected == {p.name for p in OUT.iterdir()}, "Unexpected or missing engine asset notice files")
    if args.apk:
        with zipfile.ZipFile(args.apk) as apk:
            names = apk.namelist()
            require(names.count(LIBRARY) == 1, f"Expected exactly one {LIBRARY}")
            blob = apk.read(LIBRARY)
            audit_library(blob, projects)
            if args.library:
                require(blob == args.library.read_bytes(), "APK and stripped library differ")
            for name in sorted(expected):
                require(names.count(PACKAGED + name) == 1, f"APK missing or duplicate notice: {name}")
                require(apk.read(PACKAGED + name) == (OUT / name).read_bytes(), f"APK notice mismatch: {name}")
    elif args.library:
        audit_library(args.library.read_bytes(), projects)
    print(f"Verified {len(expected)} notice files and {len(manifest)-1} source assets")


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, KeyError, zipfile.BadZipFile, subprocess.CalledProcessError) as error:
        raise SystemExit(f"Asset notice check failed: {error}")
