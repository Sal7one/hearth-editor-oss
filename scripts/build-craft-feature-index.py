#!/usr/bin/env python3
"""Index explicit command-ID references in the current Hearth/Craft source tree.

This is a navigation aid, not a call-graph or a feature-completion detector.
It intentionally does not execute the application, a compiler, or tests.
"""
from __future__ import annotations

import re
import subprocess
from collections import defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUTPUT = ROOT / "docs/architecture"


def source_files(*roots: str, extension: str) -> list[Path]:
    present = [p for p in roots if (ROOT / p).exists()]
    if not present:
        return []
    result = subprocess.run(
        ["rg", "--files", "--glob", f"*.{extension}", *present],
        cwd=ROOT, text=True, capture_output=True, check=False,
    )
    if result.returncode not in (0, 1):
        raise RuntimeError(result.stderr.strip() or "rg failed")
    return [ROOT / p for p in result.stdout.splitlines()
            if not any(part in p for part in ("/test/", "/tests/", "/commonTest/", "/jvmTest/", "/androidTest/", "/iosTest/"))
            and "Test.kt" not in p and not p.endswith("tests.rs")]


def rows(kind: str) -> list[tuple[str, str, str]]:
    text = (ROOT / "docs/backends" / f"{kind.upper()}_ROADMAP.md").read_text()
    if kind == "photo":
        return [("✅" if mark == "x" else "⏳", command, label)
                for mark, command, label in re.findall(
                    r"^- \[([ x])\] `([^`]+)` — (.+)$", text, re.MULTILINE)]
    return [(mark.strip(), command, label.strip())
            for mark, command, label in re.findall(
                r"^\|\s*([^|]+?)\s*\|\s*`([^`]+)`\s*\|\s*([^|]+?)\s*\|",
                text, re.MULTILINE)]


def index_files(paths: list[Path], identifiers: set[str]) -> dict[str, list[tuple[str, int]]]:
    found: dict[str, list[tuple[str, int]]] = defaultdict(list)
    # Guard the ends so a prefix like clip.move is not credited for clip.moveToTrack.
    pattern = re.compile(r"(?<![A-Za-z0-9_.])(?:" + "|".join(
        re.escape(s) for s in sorted(identifiers, key=len, reverse=True)
    ) + r")(?![A-Za-z0-9_.])")
    for path in paths:
        try:
            content = path.read_text(encoding="utf-8")
        except (UnicodeError, OSError):
            continue
        relative = path.relative_to(ROOT).as_posix()
        seen: set[str] = set()
        for match in pattern.finditer(content):
            command = match.group()
            if command not in seen:
                found[command].append((relative, content.count("\n", 0, match.start()) + 1))
                seen.add(command)
    return found


def links(matches: list[tuple[str, int]], limit: int = 3) -> str:
    if not matches:
        return "—"
    chosen = matches[:limit]
    result = ", ".join(f"[{Path(path).name}:{line}](../../{path}#L{line})" for path, line in chosen)
    if len(matches) > limit:
        result += f" (+{len(matches) - limit})"
    return result


def write_index(kind: str, entries: list[tuple[str, str, str]]) -> None:
    identifiers = {identifier for _, identifier, _ in entries}
    kotlin_roots = [p.name for p in ROOT.iterdir() if p.is_dir() and (
        p.name == "app" or p.name == "editor-core" or p.name.startswith("core-")
        or p.name.startswith("feature-"))]
    kotlin = index_files(source_files(*kotlin_roots, extension="kt"), identifiers)
    bridge = index_files(source_files("backends/craft-native/src", extension="rs"), identifiers)
    upstream_name = "photocraft" if kind == "photo" else "filmcraft"
    upstream = index_files(source_files(f"third_party/craft/{upstream_name}/crates", extension="rs"), identifiers)
    lines = [
        f"# {kind.title()} command source index",
        "",
        "Generated from the current working tree by `python3 scripts/build-craft-feature-index.py`. "
        "Rows follow the corresponding Craft roadmap registry; roadmap markers are planning status, "
        "not proof of execution. Kotlin, bridge and upstream columns show **literal ID occurrences** "
        "in production source, not a proven call chain or an enabled UI. A dash means no literal "
        "occurrence was found; dynamic dispatch, generated IDs and aliases may still exist. "
        "See the [feature map](" + kind + "-feature-map.md) for traced paths and limitations.",
        "",
        f"{len(entries)} roadmap command rows. At most three file links per layer are shown; "
        "the number in parentheses counts additional matching files.",
        "",
        "| Roadmap | Feature / command | Kotlin reference | Hearth Rust bridge | Craft Rust source |",
        "|---|---|---|---|---|",
    ]
    for marker, command, label in entries:
        clean = label.replace("|", "\\|")
        lines.append(f"| {marker} | `{command}` · {clean} | {links(kotlin.get(command, []))} | "
                     f"{links(bridge.get(command, []))} | {links(upstream.get(command, []))} |")
    (OUTPUT / f"{kind}-command-index.md").write_text("\n".join(lines) + "\n")
    print(f"{kind}: {len(entries)} rows; Kotlin {len(kotlin)}, bridge {len(bridge)}, upstream {len(upstream)} literal IDs")


if __name__ == "__main__":
    OUTPUT.mkdir(parents=True, exist_ok=True)
    for feature_kind in ("photo", "video"):
        write_index(feature_kind, rows(feature_kind))
