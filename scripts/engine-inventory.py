#!/usr/bin/env python3
"""Compare command IDs from source, an Android library and an optional device report.

    python3 scripts/engine-inventory.py                       # source and binary only
    python3 scripts/engine-inventory.py --runtime REPORT.json # plus what the phone's engine reported
    python3 scripts/engine-inventory.py --runtime REPORT.json --write  # refresh device TSV

1. Source: the PhotoCraft install manifest and a scan of FilmCraft registrations. The scan
   is heuristic. Use audit-craft-coverage.py with the host export to verify all IDs.
2. Binary: whether each name is compiled into the arm64 libhearth_craft.so the APK packages.
3. Runtime: the list each engine returned through the bridge on the phone, written by the
   Engine bench screen (Settings → Engine bench). This one is the reference.

No AI and no guessing is involved: every row comes from a file or from the engine itself, and
a name that appears in one source and not in another is printed, not reconciled.
"""
import json
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
ENGINES = {
    "video": ROOT / "third_party/craft/filmcraft/crates/engine/src",
    "photo": ROOT / "third_party/craft/photocraft/crates/engine/src",
}
LIBRARY = ROOT / "core-craft/build/generated/craft/jni/arm64-v8a/libhearth_craft.so"
OUTPUT = ROOT / "docs/proof/engine-inventory.tsv"
ID = r'[a-z][a-zA-Z0-9]*(?:\.[a-zA-Z0-9_]+)+'
# FilmCraft keyboard.rs uses tt! to generate spec() calls for track targeting.
COMMAND_MACROS = ["cmd", "query", "spec", "sc", "section", "kind_spec", "key_cmd", "filter_cmd",
                  "label_cmd", "align_cmd", "arrange_cmd", "tt"]
DECLARED = [
    re.compile(r'\b(?:' + "|".join(COMMAND_MACROS) + r')!\(\s*"(' + ID + r')"'),
    # Local helper functions have literal IDs and labels as their first two arguments.
    re.compile(r'(?<![\w.!])(?:spec|query|cmd|c|q)\(\s*"(' + ID + r')"\s*,\s*"'),
    re.compile(r'Command(?:Spec|Definition)\s*\{[^}]{0,200}?\bid:\s*"(' + ID + r')"', re.S),
]


def from_source(root):
    found = {}
    if not root.is_dir():
        raise ValueError(f"Missing engine sources at {root}. Initialize the submodules first.")
    if root == ENGINES["photo"]:
        # The registry spans multiple crates and includes generated IDs. PhotoCraft tests
        # this file against the installed command list, including Hearth's extensions.
        manifest = root / "install/command_ids.txt"
        for line, name in enumerate(manifest.read_text(encoding="utf-8").splitlines(), 1):
            if not re.fullmatch(ID, name) or name in found:
                raise ValueError(f"{manifest}:{line}: invalid or duplicate ID {name!r}")
            found[name] = f"{manifest.relative_to(ROOT)}:{line}"
        if not found:
            raise ValueError(f"Empty manifest {manifest}")
        return found
    for path in sorted(root.rglob("*.rs")):
        if "test" in path.name:
            continue
        text = path.read_text(encoding="utf-8", errors="replace")
        for pattern in DECLARED:
            for match in pattern.finditer(text):
                line = text.count("\n", 0, match.start()) + 1
                found.setdefault(match.group(1), f"{path.relative_to(ROOT)}:{line}")
        # multicam.rs builds each camera ID with concat!(prefix, $n).
        if path.name == "multicam.rs":
            prefixes = re.findall(r'id:\s*concat!\("(' + ID + r')",\s*\$n\)', text)
            for call in re.finditer(r'camera_keys!\(([\d,\s]+)\)', text):
                line = text.count("\n", 0, call.start()) + 1
                for number in re.findall(r"\d+", call[1]):
                    for prefix in prefixes:
                        found[prefix + number] = f"{path.relative_to(ROOT)}:{line}"
    # project_tools::apply_layout removes this declaration from the pool and places its
    # handler and parameters on the existing Trim Monitor ID before registration.
    layout = (root / "project_tools.rs").read_text(encoding="utf-8")
    if 'c.id == "trim.applyDefaultTransition"' in layout and \
            'c.id == "sequence.applyDefaultTransitionsToSelection"' in layout:
        found.pop("sequence.applyDefaultTransitionsToSelection", None)
    if not found:
        raise ValueError(f"No commands found under {root}")
    return found


def from_binary(path):
    """The library's bytes. Rust stores string literals back to back without separators, so a
    name is looked up as a substring, not as a word."""
    return path.read_bytes() if path.exists() else None


def from_runtime(report_path):
    """The bench report: {"photo": {"commands": [...]}, "video": {...}} as the engine returned it."""
    report = json.loads(pathlib.Path(report_path).read_text(encoding="utf-8"))
    if report.get("source") == "hearth-host-empty-session-v1":
        raise ValueError("Use audit-craft-coverage.py --host for a host inventory")
    runtime = {}
    for engine in ("photo", "video"):
        section = report.get(engine) or {}
        for item in section.get("commands", []):
            runtime[(engine, item["id"])] = item
    return report, runtime


def main():
    args = sys.argv[1:]
    write = "--write" in args
    runtime_path = args[args.index("--runtime") + 1] if "--runtime" in args else None
    if write and not runtime_path:
        raise SystemExit("Pass a device report with --runtime REPORT.json to refresh device evidence")
    binary = from_binary(LIBRARY)
    report, runtime = from_runtime(runtime_path) if runtime_path else (None, {})
    rows = []
    for engine, root in ENGINES.items():
        source = from_source(root)
        names = set(source) | {name for (e, name) in runtime if e == engine}
        # One pass over the library for all names, longest first so a name is not found inside a longer one.
        compiled = set()
        if binary is not None and names:
            pattern = re.compile(b"|".join(re.escape(n.encode()) for n in sorted(names, key=len, reverse=True)))
            compiled = {m.group(0).decode() for m in pattern.finditer(binary)}
        for name in sorted(names):
            item = runtime.get((engine, name), {})
            result = item.get("bench", {})
            rows.append({
                "engine": engine,
                "id": name,
                "source": source.get(name, ""),
                "binary": "" if binary is None else ("yes" if name in compiled else "no"),
                "runtime": "yes" if item else ("" if not runtime else "no"),
                "enabled": "" if not item else ("yes" if item.get("enabled") else "no"),
                "previewable": "" if not item else ("yes" if item.get("previewable") else "no"),
                "bench": result.get("outcome", ""),
                "changed": "" if "changed" not in result else ("yes" if result["changed"] else "no"),
                "ms": "" if "ms" not in result else str(result["ms"]),
                "engine_says": (result.get("message") or item.get("disabledReason") or "").replace("\t", " ").replace("\n", " ")[:200],
                "label": (item.get("label") or "").replace("\t", " "),
            })

    print("Engine commands, by source")
    for engine in ENGINES:
        mine = [r for r in rows if r["engine"] == engine]
        in_source = sum(1 for r in mine if r["source"])
        line = f"  {engine}: {in_source} declared in source"
        if binary is not None:
            line += f", {sum(1 for r in mine if r['source'] and r['binary'] == 'yes')} of those found in the phone library"
        if runtime:
            on_phone = [r for r in mine if r["runtime"] == "yes"]
            line += (f"; the phone's engine reported {len(on_phone)}, "
                     f"{sum(1 for r in on_phone if r['enabled'] == 'yes')} enabled, "
                     f"{sum(1 for r in on_phone if r['previewable'] == 'yes')} previewable")
        print(line)
        if runtime:
            only_runtime = [r["id"] for r in mine if r["runtime"] == "yes" and not r["source"]]
            only_source = [r["id"] for r in mine if r["source"] and r["runtime"] == "no"]
            if only_runtime:
                # Typically built at runtime from a list (PhotoCraft's filter gallery names come from
                # an enum), so there is no literal to find. The runtime list stays the reference.
                print(f"    reported at runtime, not found by the source scan ({len(only_runtime)}): {', '.join(only_runtime[:12])}{' …' if len(only_runtime) > 12 else ''}")
                prefixes = {}
                for name in only_runtime:
                    head = name.rsplit(".", 1)[0]
                    prefixes[head] = prefixes.get(head, 0) + 1
                print("      by prefix: " + ", ".join(f"{k} {v}" for k, v in sorted(prefixes.items(), key=lambda kv: -kv[1])[:10]))
            if only_source:
                print(f"    in source, not reported at runtime ({len(only_source)}): {', '.join(only_source[:12])}{' …' if len(only_source) > 12 else ''}")
            outcomes = {}
            for r in mine:
                if r["bench"]:
                    outcomes[r["bench"]] = outcomes.get(r["bench"], 0) + 1
            if outcomes:
                print("    bench on the phone: " + ", ".join(f"{count} {name}" for name, count in sorted(outcomes.items(), key=lambda kv: -kv[1])))
    if report:
        device = report.get("device", {})
        print(f"Runtime report: {device.get('model', '?')} · {device.get('abi', '?')} · engine build {report.get('engineBuild', '?')} · {report.get('finishedAt', '?')}")
    if write:
        OUTPUT.parent.mkdir(parents=True, exist_ok=True)
        columns = list(rows[0].keys())
        with OUTPUT.open("w", encoding="utf-8") as out:
            out.write("\t".join(columns) + "\n")
            for r in rows:
                out.write("\t".join(r[c] for c in columns) + "\n")
        print(f"Wrote {OUTPUT.relative_to(ROOT)} ({len(rows)} rows)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
