#!/usr/bin/env python3
"""Verify or restore Hearth's complete pinned Craft source dependencies."""
import argparse
import configparser
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys

ROOT = Path(__file__).resolve().parent.parent
LOCK = ROOT / "backends/craft/sources.lock.json"


def git(path, *args):
    return subprocess.check_output(["git", "-C", str(path), *args], text=True).strip()


def check_gitlink(source):
    stage = git(ROOT, "ls-files", "--stage", "--", source["path"]).split()
    if stage[:2] != ["160000", source["revision"]]:
        raise ValueError(f"{source['id']}: root gitlink does not match the source lock")


def incomplete_checkout(path):
    if not (path / ".git").exists():
        return True
    # A failed submodule clone leaves Git metadata but no index or worktree. An existing
    # index can contain local changes even when there are no files in the worktree.
    index = Path(git(path, "rev-parse", "--path-format=absolute", "--git-path", "index"))
    return not index.exists() and all(entry.name == ".git" for entry in path.iterdir())


def fetch(source):
    path = ROOT / source["path"]
    if not incomplete_checkout(path):
        return
    check_gitlink(source)
    update = ["git", "-C", str(ROOT), "submodule", "update", "--init", "--checkout", "--", source["path"]]
    if subprocess.run(update).returncode == 0:
        return
    merged = source.get("mergedCopy")
    if not merged:
        raise ValueError(f"{source['id']}: could not fetch the pinned submodule from origin")
    mirror = os.environ.get("HEARTH_CRAFT_MIRROR")
    if not mirror:
        raise ValueError(f"{source['id']}: set HEARTH_CRAFT_MIRROR to fetch the pinned merge commit")
    if not (path / ".git").exists() or not incomplete_checkout(path):
        raise ValueError(f"{source['id']}: could not initialize an empty submodule for mirror fetch")
    if git(path, "remote", "get-url", "origin").removesuffix(".git") != source["url"].removesuffix(".git"):
        raise ValueError(f"{source['id']}: unexpected origin; preserving checkout")
    url = f"{mirror.rstrip('/')}/{merged['repository']}.git"
    # A one-shot fetch keeps the mirror URL out of Git configuration and error output.
    result = subprocess.run(
        ["git", "-C", str(path), "fetch", "--no-tags", "--", url, f"refs/heads/{merged['branch']}"],
        capture_output=True,
    )
    if result.returncode:
        raise ValueError(f"{source['id']}: mirror fetch failed; check HEARTH_CRAFT_MIRROR and access")
    revision = source["revision"]
    if subprocess.run(
        ["git", "-C", str(path), "cat-file", "-e", f"{revision}^{{commit}}"], capture_output=True,
    ).returncode:
        raise ValueError(f"{source['id']}: the fetched branch does not contain the pinned commit")
    git(path, "checkout", "--detach", revision)


def verify(source, apply_missing_patch=False):
    path = ROOT / source["path"]
    if not (path / ".git").exists():
        raise ValueError(f"Missing source dependency: {source['path']}; run this script with fetch")
    head = git(path, "rev-parse", "HEAD")
    if head != source["revision"]:
        raise ValueError(f"{source['id']}: expected {source['revision']}, found {head}; preserving checkout")
    if git(path, "remote", "get-url", "origin").removesuffix(".git") != source["url"].removesuffix(".git"):
        raise ValueError(f"{source['id']}: unexpected origin")
    check_gitlink(source)
    tracked = git(path, "ls-files", "-z").split("\0")
    tracked = [name for name in tracked if name]
    missing = [name for name in tracked if not (path / name).exists()]
    if missing:
        raise ValueError(f"{source['id']}: incomplete checkout ({len(missing)} missing tracked paths)")
    patch = source.get("patch")
    status = "verified"
    if patch:
        patch_path = ROOT / patch["path"]
        if hashlib.sha256(patch_path.read_bytes()).hexdigest() != patch["sha256"]:
            raise ValueError(f"{source['id']}: pinned patch hash mismatch")
        if git(path, "ls-files", "--others", "--exclude-standard"):
            raise ValueError(f"{source['id']}: has untracked files; preserving checkout")
        # Only fetch may apply a patch, and only on a completely clean checkout.
        # In particular, never update an existing partial or locally edited patch.
        if apply_missing_patch and not git(path, "status", "--porcelain", "--untracked-files=normal"):
            for args in (("--check",), ()):
                result = subprocess.run(
                    ["git", "-C", str(path), "apply", *args, "--", str(patch_path)],
                    capture_output=True, text=True,
                )
                if result.returncode:
                    raise ValueError(
                        f"{source['id']}: cannot apply pinned patch; preserving checkout: "
                        f"{result.stderr.strip()}"
                    )
        diff = subprocess.check_output([
            "git", "-C", str(path), "diff", "--binary", "--full-index", "--no-ext-diff",
            "--no-renames", "--no-color", "--no-textconv", "--src-prefix=a/", "--dst-prefix=b/",
            "--no-indent-heuristic", "--diff-algorithm=myers", "--unified=3", "HEAD", "--",
        ])
        if diff.rstrip(b"\n") != patch_path.read_bytes().rstrip(b"\n"):
            raise ValueError(f"{source['id']}: checkout differs from its pinned patch; preserve changes and apply {patch['path']} only to a clean pinned checkout")
        status = "verified with pinned patch"
    elif git(path, "status", "--porcelain", "--untracked-files=normal"):
        raise ValueError(f"{source['id']}: has local changes; preserving them, not resetting")
    for relative, expected in source["filesSha256"].items():
        if hashlib.sha256((path / relative).read_bytes()).hexdigest() != expected:
            raise ValueError(f"{source['id']}: source/lock/license hash mismatch: {relative}")
    return {"id": source["id"], "revision": head, "trackedFilesPresent": len(tracked), "status": status}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=["verify", "fetch", "list"], nargs="?", default="verify")
    args = parser.parse_args()
    lock = json.loads(LOCK.read_text())
    config = configparser.ConfigParser()
    config.read(ROOT / ".gitmodules")
    registered = {config[s]["path"]: config[s]["url"] for s in config.sections()}
    results = []
    for source in lock["sources"]:
        if registered.get(source["path"]) != source["url"]:
            raise ValueError(f"Git submodule registration differs from lock: {source['id']}")
        if args.action == "fetch":
            fetch(source)
        results.append(verify(source, apply_missing_patch=args.action == "fetch"))
    payload = {"selectedAt": lock["selectedAt"], "sources": results,
               "scope": "full-source verification; runtime availability is not checked"}
    if args.action == "list":
        payload["androidSuiteApps"] = lock["androidSuiteApps"]
    print(json.dumps(payload, indent=2))


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, subprocess.CalledProcessError) as error:
        print(f"Craft sources: {error}", file=sys.stderr)
        raise SystemExit(1)
