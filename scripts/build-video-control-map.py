#!/usr/bin/env python3
"""Render Hearth's traced video controls and the pinned FilmCraft Browse registry."""
from __future__ import annotations

import argparse
import csv
import json
import re
from collections import Counter, defaultdict
from functools import lru_cache
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DOCS = ROOT / "docs" / "architecture"
INPUT = DOCS / "video-control-sources.tsv"
OUTPUT = DOCS / "VIDEO_CONTROL_MAP.md"
FILMCRAFT = ROOT / "third_party" / "craft" / "filmcraft"
CATALOG = DOCS / "filmcraft-commands.json"
SOURCES = {
    "ui": "feature-craft/src/commonMain/kotlin/dev/hearth/feature/craft",
    "workshop": "feature-workshop/src/commonMain/kotlin/dev/hearth/feature/workshop",
    "app": "app/src/main/java/com/sal7one/heartheditor",
    "engine": "core-craft/src/main/kotlin/dev/hearth/craft",
    "agent": "core-automation/src/commonMain/kotlin/dev/hearth/core/automation",
    "bridge": "backends/craft-native/src",
    "fc": "third_party/craft/filmcraft/crates",
}
HEADERS = (
    "Area", "Control", "Kotlin route", "Native command", "Rust implementation",
    "Decision status", "Scope and availability",
)
COMMAND_FORM = "ui/CraftContextTools.kt:207 + ui/CraftCommandForm.kt:281 + app/CraftViewModel.kt:~fun stage("
REGISTRY = "bridge/video.rs:501"
DEDICATED = {
    "clip.audioGain", "clip.enable", "clip.frameHoldOptions", "clip.link", "clip.rename",
    "clip.scaleToFrameSize", "clip.speedDuration", "edit.clear", "effects.remove",
    "effects.reset", "effects.toggleEnabled", "sequence.applyAudioTransition",
    "sequence.applyVideoTransition", "sequence.removeTransition", "sequence.setTransition",
    "timeline.move", "timeline.roll", "timeline.setTrack", "timeline.slip", "timeline.trim",
}
DECISIONS = {
    "timeline.razor": "Conditional · reviewed split or effect then split",
    "timeline.trim": "Conditional · one frame from start or end",
    "clip.speedDuration": "Conditional · 0.5× or 2×",
    "effects.apply": "Conditional · black and white or full RGB inversion",
}


def read_controls() -> list[list[str]]:
    rows = []
    for row in csv.DictReader(INPUT.open(encoding="utf-8"), delimiter="\t"):
        if set(row) != set(HEADERS) or any(value is None for value in row.values()):
            raise ValueError(f"Invalid control record: {row}")
        # Choices from a single generated Compose row have the same source and command.
        for label in row["Control"].split(" ~ "):
            rows.append([row[header] if header != "Control" else label for header in HEADERS])
    names = Counter((row[0], row[1]) for row in rows)
    if any(count != 1 for count in names.values()):
        raise ValueError(f"Duplicate control rows: {[name for name, count in names.items() if count > 1]}")
    return rows


@lru_cache(maxsize=None)
def file_lines(path: str) -> list[str]:
    return (ROOT / path).read_text().splitlines()


@lru_cache(maxsize=None)
def source_links(spec: str) -> str:
    if spec == "—":
        return spec
    parts = []
    for ref in spec.split(" + "):
        path, line = ref.strip().split(":", 1)
        alias, rest = path.split("/", 1)
        path = f"{SOURCES[alias]}/{rest}"
        lines = file_lines(path)
        if line.startswith("~"):
            matches = [n for n, text in enumerate(lines, 1) if line[1:] in text]
            if not matches:
                raise ValueError(f"Source marker missing: {ref}")
            line = str(matches[0])
        if not 1 <= int(line) <= len(lines):
            raise ValueError(f"Invalid source anchor: {ref}")
        label = f"{Path(path).name}:{line}"
        parts.append(f"[{label}](../../{path}#L{line})")
    return ", ".join(parts)


def browse_disposition(entry: dict) -> str:
    command = entry["id"]
    params = entry["params"].lower()
    # Mirrors video_command_allowed and the general previewable/direct-command policy.
    paths = ('"paths"', '"folder"', '"dir"', '"destination"', '"url"', '"uri"', '"deletefiles"')
    banned = ("file.", "jobs.", "prefs.", "updates.", "actions.", "tts.", "speech.", "print.", "history.", "edit.undo", "edit.redo")
    always = {"jobs.list", "jobs.cancel", "edit.undo", "edit.redo", "history.undo", "history.redo"}
    external = (
        command.startswith(("export.", "mediaBrowser.", "audio.voiceover.", "sequence.deleteRenderFiles"))
        or command.startswith("sequence.render") and command != "sequence.renderBar"
        or command in {"sequence.transcribe", "transcript.downloadModel", "transcript.generate", "mediaCache.clean",
                       "media.makeOffline", "media.autoRelink", "media.search", "edit.pasteMedia"}
        or any(key in params for key in paths)
        or ('"path"' in params and not command.startswith("masks."))
    )
    if external or (command.startswith(banned) and command not in always):
        return "Visible in All tools; Rust marks direct execution unavailable. A separately traced control may use a scoped bridge."
    if command in DEDICATED:
        return "Visible in All tools; the dedicated route below or above has stricter typed guards. Raw form usability is unverified."
    if not entry["journal"] or command in always:
        return "Registry-backed Run when enabled. Android/mobile parity and parameter semantics are unverified here."
    return "Registry-backed preview form when enabled. The engine validates the target and parameters. Android/mobile parity is unverified here."


def registry_sites(ids: set[str]) -> dict[str, str]:
    sites = defaultdict(list)
    definitions = {"align_cmd", "arrange_cmd", "c", "cmd", "label_cmd", "q", "query", "sc", "spec", "tt"}
    for file in sorted((FILMCRAFT / "crates" / "engine" / "src").rglob("*.rs")):
        if "tests" in file.parts or file.name.endswith("tests.rs"):
            continue
        lines = file.read_text().splitlines()
        for index, line in enumerate(lines):
            hit = re.search(r'"([a-zA-Z][A-Za-z0-9_.]+)"', line)
            if hit is None or hit[1] not in ids:
                continue
            command = hit[1]
            prefix = line[:hit.start()]
            stripped = line.strip()
            previous = lines[index - 1].strip() if index else ""
            assignment = re.search(r"\bid\s*:\s*$", prefix)
            call = re.search(r"\b(\w+)!?\(\s*$", prefix or previous)
            if not call and not prefix.strip():
                call = re.search(r"\b(\w+)!?\(\s*$", previous)
            primary = bool(assignment or (call and call[1] in definitions))
            shortcuts = file.name in {"shortcut_presets.rs", "keyboard.rs"}
            quoted_first = stripped.startswith(f'"{command}"') and stripped.endswith((",", "=>"))
            priority = 3 if primary else 2 if quoted_first and not shortcuts else 0 if shortcuts else 1
            sites[command].append((priority, file, index + 1))
    result = {}
    for command in ids:
        if command not in sites:
            raise ValueError(f"No pinned Rust source for {command}")
        priority, file, line = max(sites[command], key=lambda match: (match[0], -match[2]))
        path = file.relative_to(FILMCRAFT / "crates")
        result[command] = f"fc/{path}:{line}"
        if priority < 3:
            # This is a literal source clue, independently backed by the measured host inventory.
            result[command] += " + fc/engine/src/commands.rs:49"
    return result


def render() -> str:
    controls = read_controls()
    entries = json.loads(CATALOG.read_text())
    ids = {entry["id"] for entry in entries}
    if len(ids) != len(entries):
        raise ValueError("Duplicate FilmCraft registry IDs")
    sites = registry_sites(ids)
    out = [
        "# Video controls and FilmCraft implementations",
        "",
        "For the current command inventory, mobile picker and Workshop menu checks, see the [Craft capability audit](CRAFT_CAPABILITIES.md). The historical tables below describe earlier builds.",
        "",
        "See the [source lock](../../backends/craft/sources.lock.json) for the pinned revision "
        "and the [validation record](../validation.md) for the checks performed.",
        "",
        f"The first table traces **{len(controls)} controls and paths**, including exact native parameter/effect IDs. "
        f"The second includes **{len(entries)} registry rows** because All tools derives its rows from FilmCraft at runtime. "
        "Each rendered label in a repeated control group uses the same handler. Rows described as isolated or blocked explain intentional gaps. "
        "A registry route is source visibility and dispatch only. The engine may reject a particular selection, platform or option.",
        "",
        "**Decision model coverage.** The video planner supplies nine possible edit candidates plus `keep_current`, depending on the selected clip and the native catalog. "
        "Hearth binds command IDs, clip IDs, parameters and timeline ticks before ranking. D3 Edge or EmbeddingGemma ranks the shortlist and may receive one frame when selected by the user. "
        "The same user can choose a candidate manually. Only enabled, freshly reviewed steps are dispatched on Apply. "
        "Export, file picks, track audio actions and general command-browser tools stay outside this offer. "
        "The bridge and model runtime can impose additional limits.",
        "",
        "## Reachable controls and nearby gaps",
        "",
        "| " + " | ".join(HEADERS) + " |",
        "| " + " | ".join("---" for _ in HEADERS) + " |",
    ]

    def append(row: list[str]) -> None:
        safe = [cell.replace("|", "\\|").replace("\n", " ") for cell in row]
        out.append("| " + " | ".join(safe) + " |")

    for area, label, kotlin, command, rust, decision, scope in controls:
        append([area, label, source_links(kotlin), command, source_links(rust), decision, scope])

    out.extend([
        "", "## All tools and context shelves", "",
        "These IDs come from the [pinned host-captured registry](filmcraft-commands.json). "
        "The menu shown below is native metadata. Timeline takes Clip, Sequence and Markers. Audio matches audio, mixer, TTS, volume or gain identifiers. "
        "Text takes Graphics and Titles, captions and transcript identifiers. Adjust matches effect, filter or transition identifiers. All tools shows the unfiltered returned list. "
        "Tapping a row opens the shared form even when its operation is disabled. "
        "Rust links point to a registration or literal source clue and the bridge catalog. "
        "See the dedicated controls above for exact dispatched variants.",
        "", "| " + " | ".join(HEADERS) + " |", "| " + " | ".join("---" for _ in HEADERS) + " |",
    ])
    form = source_links(COMMAND_FORM)
    for entry in sorted(entries, key=lambda value: (value["menu"] or ["Catalog"], value["id"])):
        command = entry["id"]
        area = "Registry · " + (" / ".join(entry["menu"]) or "Context/service")
        append([
            area, entry["label"], form, f"`{command}`",
            source_links(sites[command] + " + " + REGISTRY),
            DECISIONS.get(command, "Not offered"),
            browse_disposition(entry),
        ])
    out.append("")
    return "\n".join(out)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="Fail when the generated map differs")
    args = parser.parse_args()
    content = render()
    if args.check:
        if OUTPUT.read_text() != content:
            raise SystemExit(f"Regenerate {OUTPUT.relative_to(ROOT)}")
    else:
        OUTPUT.write_text(content, encoding="utf-8")
    print(f"{OUTPUT.relative_to(ROOT)} · {len(read_controls())} traced controls and {len(json.loads(CATALOG.read_text()))} registry IDs")
