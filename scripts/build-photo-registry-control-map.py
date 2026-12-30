#!/usr/bin/env python3
"""Trace each captured PhotoCraft command row into Hearth's Browse picker and native registry."""

from __future__ import annotations

from collections import defaultdict
import json
from pathlib import Path
import re
import subprocess

ROOT = Path(__file__).resolve().parent.parent
CRATES = "third_party/craft/photocraft/crates"
ENGINE = f"{CRATES}/engine/src"
UI = "feature-craft/src/commonMain/kotlin/dev/hearth/feature/craft"
BRIDGE = "backends/craft-native/src"
ASSISTANT = "core-automation/src/commonMain/kotlin/dev/hearth/core/automation/CraftPhotoAgent.kt"
CAPTURE = "docs/architecture/photocraft-commands.json"
OUTPUT = ROOT / "docs/architecture/PHOTO_REGISTRY_CONTROL_MAP.md"

REGISTRATION_CALLS = {
    "cmd", "filter_cmd", "key_cmd", "kind_spec", "section", "size_key", "spec",
}
REGISTRATION = re.compile(
    r'\b(?P<call>\w+)!?\s*\(\s*"(?P<argument>[A-Za-z0-9_.-]+)"\s*,\s*"'
    r'|\bid:\s*"(?P<literal>[A-Za-z0-9_.-]+)"\s*,'
)
CONSTANT = re.compile(r'\bconst\s+(\w+)\s*:\s*&str\s*=\s*"([A-Za-z0-9_.-]+)"\s*;')


def link(path: str, line: int, label: str | None = None) -> str:
    if label is None:
        label = f"{Path(path).name}:{line}"
    return f"[{label}](../../{path}#L{line})"


def find_line(source: str, pattern: str, *, start: int = 0) -> int:
    match = re.search(pattern, source[start:], re.MULTILINE)
    if match is None:
        raise ValueError(f"Source anchor missing: {pattern}")
    return source.count("\n", 0, start + match.start()) + 1


def markdown_cell(value: str) -> str:
    return value.replace("|", r"\|").replace("\n", " ")


def rust_sources() -> dict[str, str]:
    paths = subprocess.check_output(
        ["rg", "--files", "-g", "*.rs", ENGINE], cwd=ROOT, text=True,
    ).splitlines()
    return {
        path: (ROOT / path).read_text(encoding="utf-8")
        for path in sorted(paths)
        if not {"tests", "fixtures"}.intersection(Path(path).parts)
        and not Path(path).stem.endswith("_tests")
    }


def explicit_registrations(sources: dict[str, str], ids: set[str]) -> dict[str, tuple[str, int]]:
    registrations: dict[str, list[tuple[str, int]]] = defaultdict(list)
    for path, source in sources.items():
        # Remove test bodies that are inline at the end of a production module.
        source = re.split(r"\n#\[cfg\(test\)\]\nmod tests\s*\{", source, maxsplit=1)[0]
        for match in REGISTRATION.finditer(source):
            identifier = match["literal"] or match["argument"]
            if identifier in ids and (match["literal"] or match["call"] in REGISTRATION_CALLS):
                registrations[identifier].append((path, source.count("\n", 0, match.start()) + 1))
        for match in CONSTANT.finditer(source):
            name, identifier = match.groups()
            if identifier not in ids or identifier in registrations:
                continue
            # Only credit constants actually used for registration in the same source module.
            declarations = [
                re.search(rf"\bid:\s*{name}\s*,", source),
                re.search(rf'\bspec!?\s*\(\s*{name}\s*,\s*"', source),
            ]
            declaration = next((value for value in declarations if value is not None), None)
            if declaration is not None:
                registrations[identifier].append((path, source.count("\n", 0, declaration.start()) + 1))
    duplicates = {identifier: paths for identifier, paths in registrations.items() if len(paths) != 1}
    if duplicates:
        raise ValueError(f"Ambiguous native declarations: {duplicates}")
    return {identifier: paths[0] for identifier, paths in registrations.items()}


def generated_registration(identifier: str, sources: dict[str, str]) -> list[str]:
    prefix, _, suffix = identifier.rpartition(".")
    entries = {
        "image.adjustments": ("cmd.rs", r'const ADJ:', r'\bid:\s*image_id,'),
        "layer.newAdjustmentLayer": ("cmd.rs", r'const ADJ:', r'\bid:\s*layer_id,'),
        "layer.layerStyle": ("layer_style.rs", r'^pub fn specs\(', r'\bid:\s*concat!\("layer.layerStyle.'),
        "layer.smartObjects.stackMode": ("cmd/layer_menu_cmds.rs", r'^pub fn specs\(', r'\bid:\s*concat!\("layer.smartObjects.stackMode.'),
    }
    if prefix in entries:
        file, relative_start, handler = entries[prefix]
        path = f"{ENGINE}/{file}"
        source = sources[path]
        match = re.search(relative_start, source, re.MULTILINE)
        if match is None:
            raise ValueError(f"Missing generator: {identifier}")
        line = find_line(source, rf'"{re.escape(suffix)}"\s*,', start=match.start())
        return [link(path, line), link(path, find_line(source, handler), "Generated handler")]
    if prefix == "filter.gallery":
        path = f"{CRATES}/algo/src/artistic.rs"
        params = (ROOT / path).read_text(encoding="utf-8")
        variant = re.search(rf'^\s*(\w+)\s*=\s*"{re.escape(suffix)}",', params, re.MULTILINE)
        if variant is None:
            raise ValueError(f"Missing GalleryFilter variant: {identifier}")
        registry = f"{ENGINE}/cmd/gallery_cmds.rs"
        return [
            link(registry, find_line(sources[registry], rf"^\s*{variant[1]},\s*$")),
            link(path, params.count("\n", 0, variant.start()) + 1, "Effect parameters"),
        ]
    if prefix in {"type.characterStyle", "type.paragraphStyle"}:
        path = f"{ENGINE}/cmd/type_styles_cmds.rs"
        source = sources[path]
        return [
            link(path, find_line(source, rf'\bid:\s*concat!\(\$prefix, "\.{re.escape(suffix)}"\)')),
            link(path, find_line(source, rf'style_specs!\((?:false|true), "{re.escape(prefix)}"'), "Registered family"),
        ]
    return []


def decision_status(identifier: str, offered: set[str]) -> str:
    if identifier not in offered:
        return "Not offered"
    if identifier == "image.crop":
        return "Conditional · fixed half-canvas regions"
    if identifier == "image.adjustments.brightnessContrast":
        return "Conditional · ±15 brightness or contrast"
    return "Conditional · app-owned photo proposal"


def main() -> None:
    registry = json.loads((ROOT / CAPTURE).read_text(encoding="utf-8"))
    ids = {entry["id"] for entry in registry}
    if len(ids) != len(registry):
        raise ValueError("The captured catalog contains duplicate IDs")
    sources = rust_sources()
    registrations = explicit_registrations(sources, ids)
    bridge_path = f"{BRIDGE}/lib.rs"
    bridge = (ROOT / bridge_path).read_text(encoding="utf-8")
    omit = re.search(r'fn previewable[^\n]*\n\s*!\[(.+)\]', bridge)
    allow = re.search(r'fn direct_command_allowed[^\n]*\n\s*if matches!\(id,(.+)\)', bridge)
    if omit is None or allow is None:
        raise ValueError("The Rust command gates changed; re-check registry rules")
    denied_prefixes = tuple(re.findall(r'"([^"]+)"', omit[1]))
    direct_exceptions = set(re.findall(r'"([^"]+)"', allow[1]))

    assistant = (ROOT / ASSISTANT).read_text(encoding="utf-8")
    permit = re.search(r"val permitted = setOf\((.*?)\)", assistant, re.DOTALL)
    if permit is None:
        raise ValueError("The assistant allowlist changed; re-check eligibility")
    offered = set(re.findall(r'"([^"]+)"', permit[1]))
    if not offered <= ids:
        raise ValueError(f"Assistant commands absent from capture: {offered - ids}")

    picker = link(f"{UI}/CraftContextTools.kt", 207, "Browse row")
    form = link(f"{UI}/CraftCommandForm.kt", 234, "Parameter form")
    gated = link(bridge_path, find_line(bridge, r"^fn direct_command_allowed"), "Bridge gate")
    draft_gate = link(bridge_path, find_line(bridge, r"^fn previewable"), "Preview gate")
    rows = [
        "# PhotoCraft Browse registry control map",
        "",
        "For the current command inventory, mobile picker and Workshop menu checks, see the [Craft capability audit](CRAFT_CAPABILITIES.md). The historical tables below describe earlier builds.",
        "",
        f"Source inventory of **{len(registry)} command rows** from the pinned 2 November PhotoCraft [catalog capture](photocraft-commands.json). "
        "The current Hearth More tab's Browse picker uses the live native list. Enabled state is determined by that session, so this table does not repeat the capture's empty-document availability. "
        "The [photo control map](PHOTO_CONTROL_MAP.md) traces the dedicated controls, buttons, and gestures.",
        "",
        "A Browse row selects a command and opens its inspector. Its eventual path depends on journal, previewable and enabled flags; mutating canvas edits generally preview and Apply, while non-previewable commands use Run. "
        "Dedicated target controls can narrow those routes. The native gate refuses prefixes listed as disabled below; the Undo/Redo and jobs exceptions remain direct-only when enabled. "
        "A generic row only establishes discovery and a command-ID path. Android availability, a usable workflow, and output parity remain separate.",
        "",
        "| Area | Control | Kotlin route | Native command | Rust implementation | Decision status | Scope and limits |",
        "|---|---|---|---|---|---|---|",
    ]
    unresolved = []
    for item in registry:
        identifier = item["id"]
        if identifier in registrations:
            native = [link(*registrations[identifier])]
        else:
            native = generated_registration(identifier, sources)
        if not native:
            unresolved.append(identifier)
        if identifier.startswith(denied_prefixes):
            scope = f"Direct only when enabled. {draft_gate}." if identifier in direct_exceptions else f"Row visible. Generic execution disabled by the {gated}."
        else:
            scope = "Generic route. The live Rust registry determines capability and draft support."
        menu = " / ".join(item["menu"]) or "Command palette"
        cells = [f"Browse · {menu}", item["label"], f"{picker} → {form}", f"`{identifier}`",
                 ", ".join(native), decision_status(identifier, offered), scope]
        rows.append("| " + " | ".join(map(markdown_cell, cells)) + " |")
    if unresolved:
        raise ValueError(f"Missing Rust declarations for {len(unresolved)} commands: {', '.join(unresolved)}")
    OUTPUT.write_text("\n".join(rows) + "\n", encoding="utf-8")
    print(f"Traced {len(registry)} registry controls to native declarations in {OUTPUT.relative_to(ROOT)}")


if __name__ == "__main__":
    main()
