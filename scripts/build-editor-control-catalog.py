#!/usr/bin/env python3
"""Build the offline editor control catalog from the reviewed Markdown tables."""

import argparse
import hashlib
import html
import json
import os
import re
import subprocess
from pathlib import Path
from urllib.parse import quote, unquote, urlsplit


ROOT = Path(__file__).resolve().parents[1]
DOCS = ROOT / "docs" / "architecture"
SOURCES = (
    ("photo", "controls", "PHOTO_CONTROL_MAP.md"),
    ("photo", "registry", "PHOTO_REGISTRY_CONTROL_MAP.md"),
    ("video", "controls", "VIDEO_CONTROL_MAP.md"),
)

CELL_BREAK = re.compile(r"(?<!\\)\|")
INLINE = re.compile(r"`([^`]+)`|\[([^\]]+)\]\(([^)]+)\)|\*\*([^*]+)\*\*|<br\s*/?>")
LINE_RANGE = re.compile(r"L(\d+)(?:-L?(\d+))?$")
COLUMNS = ("area", "control", "kotlin route", "native command", "rust implementation", "decision status")


def cells(line):
    return [value.strip().replace(r"\|", "|") for value in CELL_BREAK.split(line.strip()[1:-1])]


def table_rows(source):
    lines = source.read_text(encoding="utf-8").splitlines()
    for index, line in enumerate(lines[:-1]):
        if not line.startswith("|") or not line.endswith("|"):
            continue
        values = cells(line)
        if len(values) != 7 or tuple(value.lower() for value in values[:6]) != COLUMNS:
            continue
        if not all(re.fullmatch(r":?-+:?", field) for field in cells(lines[index + 1])):
            raise ValueError(f"{source.name}:{index + 2}: malformed control table separator")
        for number, row in enumerate(lines[index + 2 :], start=index + 3):
            if not row.startswith("|") or not row.endswith("|"):
                break
            fields = cells(row)
            if len(fields) != 7 or not all(fields):
                raise ValueError(f"{source.name}:{number}: expected seven populated control fields")
            yield number, fields


class SourceLinks:
    def __init__(self, output):
        self.directory = output.parent
        self.counts = {}
        self.pins = json.loads((ROOT / "backends/craft/sources.lock.json").read_text())["sources"]

    def target(self, reference, location):
        parts = urlsplit(reference)
        if parts.scheme in {"https", "http"} and parts.netloc:
            return reference, reference, None
        if parts.netloc or parts.scheme or parts.path.startswith("/") or parts.query:
            raise ValueError(f"{location}: unexpected source link {reference!r}")
        path = (DOCS / unquote(parts.path)).resolve()
        if not path.is_relative_to(ROOT) or not path.exists():
            raise ValueError(f"{location}: source link does not exist in the workspace: {reference}")
        relative = path.relative_to(ROOT).as_posix()
        suffix = f"#{parts.fragment}" if parts.fragment else ""
        target = quote(os.path.relpath(path, self.directory)) + suffix
        line_range = LINE_RANGE.fullmatch(parts.fragment)
        if line_range:
            if path not in self.counts:
                self.counts[path] = len(path.read_bytes().splitlines())
            first = int(line_range[1])
            last = int(line_range[2]) if line_range[2] else first
            if not 1 <= first <= last <= self.counts[path]:
                raise ValueError(f"{location}: line range outside {relative}: {parts.fragment}")
        for pin in self.pins:
            prefix = pin["path"] + "/"
            if relative.startswith(prefix) and path.is_file():
                upstream = pin["url"].removesuffix(".git")
                return target, relative + suffix, (
                    f"{upstream}/blob/{pin['revision']}/{quote(relative[len(prefix):])}{suffix}"
                )
        return target, relative + suffix, None

    def render(self, value, location):
        rendered, plain, references, offset = [], [], [], 0
        for match in INLINE.finditer(value):
            before = value[offset:match.start()]
            rendered.append(html.escape(before))
            plain.append(before)
            code, label, link, strong = match.groups()
            if code is not None:
                rendered.append(f"<code>{html.escape(code)}</code>")
                plain.append(code)
            elif label is not None:
                target, path, pinned = self.target(link, location)
                attributes = f'href="{html.escape(target)}" title="{html.escape(path)}"'
                rendered.append(f"<a {attributes}>{html.escape(label)}</a>")
                if pinned:
                    rendered.append(
                        f' <a class="pinned" href="{html.escape(pinned)}" '
                        f'aria-label="Pinned upstream source for {html.escape(label)}" '
                        f'title="{html.escape(pinned)}">pin&nbsp;↗</a>'
                    )
                if not path.startswith(("https://", "http://")):
                    references.append(path.replace("#L", ":"))
                plain.append(f"{label} {path}")
            elif strong is not None:
                rendered.append(f"<strong>{html.escape(strong)}</strong>")
                plain.append(strong)
            else:
                rendered.append("<br>")
                plain.append(" ")
            offset = match.end()
        rendered.append(html.escape(value[offset:]))
        plain.append(value[offset:])
        return "".join(rendered), "".join(plain), references


def read_catalog(output):
    links = SourceLinks(output)
    rows, counts = [], {}
    for editor, inventory, filename in SOURCES:
        source = DOCS / filename
        count = 0
        for number, fields in table_rows(source):
            rendered = [links.render(field, f"{filename}:{number}") for field in fields]
            status = rendered[5][1].casefold()
            decision = re.match(r"^(offered|conditional)\b", status) is not None
            group = "registry" if editor == "video" and fields[0].startswith("Registry") else inventory
            reference_paths = dict.fromkeys(path for _, _, refs in rendered for path in refs)
            references = "".join(f"<li><code>{html.escape(path)}</code></li>" for path in reference_paths)
            rows.append({
                "editor": editor,
                "inventory": group,
                "decision": decision,
                "area": fields[0],
                "cells": [markup for markup, _, _ in rendered],
                "references": references,
                "search": " ".join(plain for _, plain, _ in rendered).casefold(),
            })
            count += 1
            key = f"{editor}_{group}"
            counts[key] = counts.get(key, 0) + 1
        if not count:
            raise ValueError(f"{filename}: no control rows found")
    if not counts.get("video_registry"):
        raise ValueError("VIDEO_CONTROL_MAP.md: no FilmCraft registry rows found")
    return rows, counts


def embed_verified_diagram(diagram):
    receipt_path = diagram.with_suffix(".finalize-summary.json")
    receipt = json.loads(receipt_path.read_text(encoding="utf-8"))
    diagram_bytes = diagram.read_bytes()
    checksum = hashlib.sha256(diagram_bytes).hexdigest()
    gate_names = ("validate", "deliver", "check", "browser-check")
    if not receipt["ok"] or checksum != receipt["artifact"]["sha256"] or any(
        receipt["gates"].get(gate) != "pass" for gate in gate_names
    ):
        raise ValueError(f"Archify finalize did not verify these bytes: {diagram}")
    return html.escape(diagram_bytes.decode())


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path, help="standalone HTML output beside the Archify diagrams")
    parser.add_argument("--photo-diagram", type=Path, required=True)
    parser.add_argument("--video-diagram", type=Path, required=True)
    args = parser.parse_args()
    output = args.output.resolve()
    rows, counts = read_catalog(output)
    head = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip()
    rendered = (DOCS / "control-catalog.template.html").read_text(encoding="utf-8")
    for name, diagram in (("PHOTO", args.photo_diagram), ("VIDEO", args.video_diagram)):
        rendered = rendered.replace(f"@@{name}_DIAGRAM@@", embed_verified_diagram(diagram.resolve()))
    for editor, inventory, filename in SOURCES:
        href = html.escape(quote(os.path.relpath(DOCS / filename, output.parent)))
        rendered = rendered.replace(f"@@{editor.upper()}_{inventory.upper()}_SOURCE@@", href)
    payload = json.dumps({"rows": rows, "counts": counts}, ensure_ascii=False, separators=(",", ":"))
    rendered = rendered.replace("@@CATALOG@@", payload.replace("<", r"\u003c")).replace("@@HEAD@@", head)
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(rendered, encoding="utf-8")
    print(json.dumps({"output": str(output), "counts": counts, "rows": len(rows), "verifiedSourceFiles": True}))


if __name__ == "__main__":
    main()
