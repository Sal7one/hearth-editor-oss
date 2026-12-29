#!/usr/bin/env python3
"""Fetch or inspect the exact llama.cpp source used by the disabled D3 prototype.

Fetch creates a new directory only; it never updates, resets or deletes an existing
checkout. This prepares source, not model weights, a native build, or inference.
"""
import argparse
import hashlib
from pathlib import Path
import re
import subprocess
import sys

URL = "https://github.com/ggml-org/llama.cpp.git"
REVISION = "efe3626b119ff81033e309c3ba07a770bef2c546"
FILES = {
    "LICENSE": "94f29bbed6a22c35b992c5c6ebf0e7c92f13b836b90f36f461c9cf2f0f1d010d",
    "tools/server/server-decision.cpp": "64991f78f9334996d7fa7d0897235e55a4133820c459f052b4424005a6991bf0",
    "tools/mtmd/mtmd.cpp": "d18dac9bf3b1fe4e0c907e842caddba6db0b815bbf264d1c67ad9b807ceb8cd2",
}


def git(path, *args):
    return subprocess.run(
        ["git", "-C", str(path), *args], check=True, text=True, capture_output=True
    ).stdout.strip()


def verify(path):
    if path.is_symlink() or not path.is_dir():
        raise ValueError("Source must be an existing non-symlink directory")
    if Path(git(path, "rev-parse", "--show-toplevel")).resolve() != path.resolve():
        raise ValueError("Source must be the root of its own Git checkout")
    if git(path, "rev-parse", "HEAD") != REVISION:
        raise ValueError("llama.cpp HEAD differs from the pinned D3 revision")
    if git(path, "remote", "get-url", "origin").removesuffix(".git") != URL.removesuffix(".git"):
        raise ValueError("llama.cpp origin differs from the pinned upstream URL")
    dirty = subprocess.run(
        ["git", "-C", str(path), "diff", "--no-ext-diff", "--ignore-submodules=none", "--quiet", "HEAD", "--"]
    )
    if dirty.returncode != 0:
        raise ValueError("Tracked llama.cpp changes or an unreadable index; checkout preserved")
    if re.search(r"(?m)^[a-zS] ", git(path, "ls-files", "-v")):
        raise ValueError("Index has assume-unchanged or skip-worktree files; checkout preserved")
    if git(path, "ls-files", "--others", "--directory"):
        raise ValueError("Extra untracked or ignored files in checkout; use a separate clean checkout")
    for name, expected in FILES.items():
        file = path / name
        if file.is_symlink() or hashlib.sha256(file.read_bytes()).hexdigest() != expected:
            raise ValueError(f"Pinned source or license hash differs: {name}")


def fetch(path):
    # mkdir is atomic and does not follow a pre-existing destination symlink.
    # An interrupted setup stays on disk for inspection rather than being deleted.
    path.mkdir()
    try:
        git(path, "init")
        git(path, "remote", "add", "origin", URL)
        git(path, "fetch", "--no-tags", "--depth=1", "origin", REVISION)
        if git(path, "rev-parse", "FETCH_HEAD") != REVISION:
            raise ValueError("Fetched commit does not match the D3 source pin")
        git(path, "-c", "advice.detachedHead=false", "checkout", "--detach", "FETCH_HEAD")
        verify(path)
    except (OSError, ValueError, subprocess.CalledProcessError) as error:
        raise ValueError(f"Setup failed; the new directory was preserved at {path}: {error}") from error


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=("fetch", "verify"))
    parser.add_argument("path", type=Path, help="checkout path; fetch requires a nonexistent destination")
    args = parser.parse_args()
    if args.action == "fetch":
        fetch(args.path)
    else:
        verify(args.path)
    print(f"Pinned D3 llama.cpp source verified: {REVISION}")


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, subprocess.CalledProcessError) as error:
        print(f"D3 source: {error}", file=sys.stderr)
        raise SystemExit(1)
