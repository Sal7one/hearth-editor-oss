#!/usr/bin/env python3
"""Check audited command IDs against source, or replay a native export through JVM menus.

See docs/architecture/CRAFT_CAPABILITIES.md for build and capture instructions.
"""
import argparse
import csv
import io
import json
import os
from pathlib import Path
import re
import runpy
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
SOURCE = runpy.run_path(str(ROOT / "scripts/engine-inventory.py"))
ROUTES = ROOT / "docs/proof/command-routing.tsv"
EFFECTS = ROOT / "docs/proof/effect-routing.tsv"
EFFECT_FIELDS = ("kind", "id", "ui_picker", "picture_sliders", "workshop_example")
FIELDS = ("engine", "id", "journal", "previewable", "empty_enabled", "mobile_picker",
          "toolbox", "workshop_example")
ENGINES = ("photo", "video")


def ids(items, label):
    names = set()
    for item in items:
        name = item["id"]
        if not name or name in names:
            raise ValueError(f"{label} duplicate or empty ID {name!r}")
        names.add(name)
    if not names:
        raise ValueError(f"No commands in {label}")
    return names


def compare(engine, rows):
    expected = set(SOURCE["from_source"](SOURCE["ENGINES"][engine]))
    actual = ids(rows, engine)
    if expected != actual:
        raise ValueError(f"{engine} ID mismatch. Source only {sorted(expected - actual)[:20]}, "
                         f"report only {sorted(actual - expected)[:20]}")


def menus(host):
    modules = ("core-automation", "feature-craft", "core-common", "core-model", "editor-core")
    jars = [ROOT / name / "build/libs" / f"{name}-jvm.jar" for name in modules]
    for name, jar in zip(modules, jars):
        if not jar.is_file() or any(src.stat().st_mtime > jar.stat().st_mtime
                                    for src in (ROOT / name / "src/commonMain").rglob("*.kt")):
            raise ValueError(f"Build :{name}:jvmJar before checking coverage")
    cache = Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle"))
    libs = cache / "caches/modules-2/files-2.1/org.jetbrains.kotlinx"
    for kind in ("core", "json"):
        name = f"kotlinx-serialization-{kind}-jvm"
        options = list((libs / name / "1.9.0").glob(f"*/{name}-1.9.0.jar"))
        if len(options) != 1:
            raise ValueError(f"Expected one cached {name} 1.9.0 jar, found {len(options)}")
        jars.extend(options)
    cp = os.pathsep.join(map(str, jars))
    friends = ",".join(map(str, jars[:2]))
    with tempfile.TemporaryDirectory() as tmp:
        audit = Path(tmp) / "coverage.jar"
        subprocess.run(["kotlinc", "-jvm-target", "17", "-cp", cp, f"-Xfriend-paths={friends}",
                        str(ROOT / "scripts/CraftCoverage.kt"), "-d", str(audit)], check=True)
        output = subprocess.check_output(["kotlin", "-cp", cp + os.pathsep + str(audit),
                                          "CraftCoverageKt", str(host)], text=True)
        return json.loads(output)


def flag(value):
    if not isinstance(value, bool):
        raise ValueError(f"Expected boolean, received {value!r}")
    return "yes" if value else "no"


def replay(host):
    report = json.loads(host.read_text(encoding="utf-8"))
    if report.get("source") != "hearth-host-empty-session-v1":
        raise ValueError("Expected the engine_inventory host export")
    for engine in ENGINES:
        compare(engine, report[engine]["commands"])
    effects = report["video"]["effects"]
    ids(effects, "FilmCraft effects")
    resolved = menus(host)
    rows = []
    for engine in ENGINES:
        menu = resolved[engine]
        mobile = set(menu["mobile"])
        tools = set(menu["tools"])
        choices = menu["choices"]
        for item in sorted(report[engine]["commands"], key=lambda c: c["id"]):
            name = item["id"]
            row = (engine, name, flag(item["journal"]), flag(item["previewable"]),
                   flag(item["enabled"]), flag(name in mobile), flag(name in tools),
                   min(choices.get(name, ["-"])))
            rows.append(dict(zip(FIELDS, row)))
    effect_rows = []
    for item in sorted(effects, key=lambda e: (e["kind"], e["id"])):
        status = resolved["video"]["effects"][item["id"]]
        row = (item["kind"], item["id"], flag(status["picker"]),
               str(status["sliders"]), status["choice"])
        effect_rows.append(dict(zip(EFFECT_FIELDS, row)))
    return rows, effect_rows


def check_effects(rows):
    ids(rows, "FilmCraft effects")
    kinds = {"Video", "VideoTransition", "Audio", "AudioTransition"}
    if set(rows[0]) != set(EFFECT_FIELDS) or {r["kind"] for r in rows} != kinds:
        raise ValueError("Unexpected effect columns or kinds")
    for row in rows:
        if row["ui_picker"] not in ("yes", "no") or not row["workshop_example"] or int(row["picture_sliders"]) < 0:
            raise ValueError(f"Invalid effect flags for {row['id']}")
    gallery = {r["id"] for r in rows if r["kind"] == "Video" and r["ui_picker"] == "yes"}
    source = (ROOT / "backends/craft-extras/src/reorder.rs").read_text(encoding="utf-8")
    table = re.search(r"const MOVABLE:.*?= &\[(.*?)\];", source, re.S)
    movable = set(re.findall(r'"([a-zA-Z0-9_]+)"', table[1])) if table else set()
    if not gallery or gallery != movable:
        raise ValueError(f"Gallery and native reorder list differ on {sorted(gallery ^ movable)}")
    for kind in sorted(kinds):
        items = [r for r in rows if r["kind"] == kind]
        choices = sum(r["workshop_example"] != "-" for r in items)
        sliders = sum(int(r["picture_sliders"]) for r in items)
        shown = sum(r["ui_picker"] == "yes" for r in items)
        print(f"{kind} {len(items)} IDs, {shown} in picker, {choices} in Workshop samples, {sliders} picture sliders")


def check(rows):
    if not rows or set(rows[0]) != set(FIELDS) or {r["engine"] for r in rows} != set(ENGINES):
        raise ValueError("Unexpected command routing columns or engines")
    for engine in ENGINES:
        items = [r for r in rows if r["engine"] == engine]
        compare(engine, items)
        for item in items:
            if any(item[k] not in ("yes", "no") for k in FIELDS[2:-1]) or not item["workshop_example"]:
                raise ValueError(f"Invalid coverage flags for {item['id']}")
            if item["previewable"] == "yes" and item["journal"] != "yes":
                raise ValueError(f"Non-journaled preview {item['id']}")
            if item["previewable"] == "no" and (item["toolbox"] == "yes" or item["workshop_example"] != "-"):
                raise ValueError(f"Non-previewable AI choice {item['id']}")
        counts = {key: sum(r[key] == "yes" for r in items) for key in FIELDS[2:-1]}
        counts["workshop"] = sum(r["workshop_example"] != "-" for r in items)
        print(f"{engine} {len(items)} IDs", counts)


def save_or_compare(path, fields, rows, write):
    out = io.StringIO()
    writer = csv.DictWriter(out, fieldnames=fields, delimiter="\t", lineterminator="\n")
    writer.writeheader()
    writer.writerows(rows)
    if write:
        path.write_text(out.getvalue(), encoding="utf-8")
    elif path.read_text(encoding="utf-8") != out.getvalue():
        raise ValueError(f"{path.name} changed. Review the differences and refresh with --write.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--host", type=Path, help="replay engine_inventory JSON through built JVM jars")
    parser.add_argument("--write", action="store_true", help="update the routing table after replay")
    args = parser.parse_args()
    if not args.host:
        if args.write:
            parser.error("--write requires --host")
        print("Checking source IDs and recorded flags only. Pass --host to repeat the JVM checks.")
        with ROUTES.open(encoding="utf-8") as data:
            check(list(csv.DictReader(data, delimiter="\t")))
        with EFFECTS.open(encoding="utf-8") as data:
            check_effects(list(csv.DictReader(data, delimiter="\t")))
        return
    rows, effects = replay(args.host)
    check(rows)
    check_effects(effects)
    save_or_compare(ROUTES, FIELDS, rows, args.write)
    save_or_compare(EFFECTS, EFFECT_FIELDS, effects, args.write)


if __name__ == "__main__":
    try:
        main()
    except (ValueError, KeyError, OSError) as error:
        raise SystemExit(f"Audit failed: {error}")
