#!/usr/bin/env python3
"""Reproduce a pinned source inventory; never fetch, build, or execute upstream."""
import argparse
import csv
import hashlib
import json
from pathlib import Path
import re
import subprocess


def write_csv(path, rows):
    if not rows:
        raise ValueError(f"Empty inventory: {path}")
    with path.open("w", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=list(rows[0]))
        writer.writeheader()
        writer.writerows(rows)


def write_table(path, title, rows, columns):
    text = [f"# Image Toolbox {title} inventory", "",
            "Source pin `236244c4d941c79f8fc33cd253cdf41ac2d9feef`; source declarations/advertised bullets are not tested parity. A variant row is not necessarily an independent algorithm or user job.", "",
            "| " + " | ".join(label for key, label in columns) + " |",
            "|" + "|".join("---" for _ in columns) + "|"]
    for row in rows:
        values = [(f"[Source]({row[key]})" if key == "source" else row[key]).replace("|", "/").replace("\n", " ")
                  for key, label in columns]
        text.append("| " + " | ".join(values) + " |")
    path.write_text("\n".join(text) + "\n")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--clone", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    clone = args.clone.resolve()
    output = args.output
    output.mkdir(parents=True, exist_ok=True)
    pin = subprocess.check_output(["git", "-C", str(clone), "rev-parse", "HEAD"], text=True).strip()
    expected = "236244c4d941c79f8fc33cd253cdf41ac2d9feef"
    if pin != expected:
        raise ValueError(f"Review mappings target {expected}, found {pin}")
    if subprocess.check_output(["git", "-C", str(clone), "status", "--porcelain"], text=True).strip():
        raise ValueError("Upstream checkout has changes; preserve it and audit a clean pin")
    config = json.loads((Path(__file__).parent / "imagetoolbox-parity.json").read_text())
    hearth = Path(__file__).resolve().parent.parent
    for value in config["modules"].values():
        if value[2] and not (hearth / value[2]).exists():
            raise ValueError(f"Mapped Hearth consumer does not exist: {value[2]}")
    base = f"https://github.com/T8RIN/ImageToolbox/blob/{pin}/"
    def url(path, line=None):
        return base + str(path) + (f"#L{line}" if line else "")
    def row_status(slug):
        return config["modules"][slug]
    files = {}
    def read(relative):
        raw = (clone / relative).read_bytes()
        files[str(relative)] = hashlib.sha256(raw).hexdigest()
        return raw.decode()
    (output / "LICENSE-ImageToolbox.txt").write_text(read(Path("LICENSE")))
    settings_path = Path("settings.gradle.kts")
    modules = re.findall(r'include\(":feature:([^"\n]+)"\)', read(settings_path))
    if set(modules) != set(config["modules"]):
        raise ValueError(f"Unmapped/missing modules: {set(modules) ^ set(config['modules'])}")
    module_rows = []
    for slug in sorted(modules):
        info = row_status(slug)
        components = sorted((clone / "feature" / slug).rglob("*Component.kt"))
        for component in components:
            read(component.relative_to(clone))
        module_rows.append({"module": slug, "hearth_status": info[0], "batch": info[1],
                            "hearth_path": info[2], "remaining_scope": info[3],
                            "source_components": " ; ".join(url(c.relative_to(clone)) for c in components),
                            "evidence_scope": "Upstream source only; no competitor runtime measurement"})
    write_csv(output / "modules.csv", module_rows)
    screen_path = Path("core/ui/src/main/kotlin/com/t8rin/imagetoolbox/core/ui/utils/navigation/Screen.kt")
    screens = read(screen_path)
    matches = list(re.finditer(r"^    (?:data class|data object|object|class) (\w+)", screens, re.M))
    route_rows = []
    resources = Path("core/resources/src/main/res/values/strings.xml")
    strings = read(resources)
    labels = dict(re.findall(r'<string name="([^"]+)"[^>]*>(.*?)</string>', strings, re.S))
    for i, match in enumerate(matches):
        name = match.group(1)
        block = screens[match.start():matches[i+1].start() if i+1 < len(matches) else len(screens)]
        number = re.search(r"id = (-?\d+)", block)
        key = re.search(r"title = R.string.(\w+)", block)
        slug = config["routes"][name]
        info = row_status(slug)
        line = screens[:match.start()].count("\n") + 1
        route_rows.append({"route": name, "id": number.group(1) if number else "",
                           "title": re.sub(r"<[^>]+>", "", labels.get(key.group(1), name)) if key else name,
                           "upstream_module": slug, "hearth_status": info[0], "batch": info[1],
                           "hearth_path": info[2], "remaining_scope": info[3], "source": url(screen_path, line)})
    if set(config["routes"]) != {row["route"] for row in route_rows}:
        raise ValueError("Route mapping coverage differs from source")
    write_csv(output / "routes.csv", route_rows)
    filter_dir = Path("core/filters/src/main/java/com/t8rin/imagetoolbox/core/filters/presentation/model")
    filter_rows = []
    for file in sorted((clone / filter_dir).glob("Ui*Filter.kt")):
        source = read(file.relative_to(clone))
        key = re.search(r"title = R.string.(\w+)", source)
        group = re.search(r"group = UiFilterInject.Groups.(\w+)", source)
        name = file.stem.removeprefix("Ui").removesuffix("Filter")
        analogue = config["filter_analogues"].get(name)
        filter_rows.append({"filter": name, "title": re.sub(r"<[^>]+>", "", labels.get(key.group(1), name)) if key else name,
                            "group": group.group(1) if group else "Unspecified",
                            "hearth_status": "⏳ Partial analogue" if analogue else "⏳ Missing",
                            "hearth_kind": analogue or "", "batch": "B0" if analogue else "B4",
                            "limit": "Similar user effect only; backend/defaults/parameters are not equivalent" if analogue else "No corresponding Hearth filter implementation identified",
                            "source": url(file.relative_to(clone))})
    unknown = set(config["filter_analogues"]) - {row["filter"] for row in filter_rows}
    if unknown:
        raise ValueError(f"Invented filter analogue: {unknown}")
    write_csv(output / "filters.csv", filter_rows)
    readme = read(Path("README.md"))
    readme_rows, stack = [], []
    section = None
    for line_number, line in enumerate(readme.splitlines(), 1):
        if line.startswith("# ✨ Features"):
            section, stack = "Features", []
        elif line.startswith("# 🌟 UI tweaks"):
            section, stack = "UI tweaks", []
        elif line.startswith("# "):
            section = None
        if not section:
            continue
        item = re.match(r"^(\s*)[-*] (?:\[[xX ]\] )?(.*\S)\s*$", line)
        if not item:
            # Preserve wrapped bullet text as part of the same claim.
            if readme_rows and line.strip() and not line.lstrip().startswith(("<", "![", "**")) and line.startswith(" "):
                readme_rows[-1]["claim"] += " " + line.strip()
            continue
        indent = len(item.group(1))
        text = item.group(2).strip()
        if text.startswith("<"):
            continue  # A list-wrapped HTML details tag is markup, not a feature.
        while stack and stack[-1][0] >= indent:
            stack.pop()
        chain = [p[1] for p in stack] + [text]
        stack.append((indent, text))
        normalized = re.sub(r"\*|`", "", text).lower()
        match_info = config["readme_analogues"].get(normalized)
        readme_rows.append({"section": section, "line": line_number, "family": chain[0],
                            "hierarchy": " > ".join(chain), "claim": text,
                            "hearth_status": "⏳ Partial analogue" if match_info else "⏳ No exact equivalent verified",
                            "hearth_path": match_info or "",
                            "next_step": "Close corresponding source/host/device acceptance; no numerical parity claim" if match_info else "Research a narrow consumer if prioritized; variants are not separate jobs",
                            "source": url(Path("README.md"), line_number)})
    write_csv(output / "readme-features.csv", readme_rows)
    state_path = Path("core/settings/src/main/java/com/t8rin/imagetoolbox/core/settings/domain/model/SettingsState.kt")
    state = read(state_path)
    setting_rows = []
    constructor = state.split("data class SettingsState(", 1)[1].split("\n)", 1)[0]
    for match in re.finditer(r"^    val (\w+): ([^\n]+)", constructor, re.M):
        name = match.group(1)
        supported = config["settings_analogues"].get(name)
        setting_rows.append({"setting": name, "type": match.group(2).rstrip(","),
                             "hearth_status": "⏳ Partial analogue" if supported else "⏳ No equivalent verified",
                             "hearth_path": supported or "", "batch": "B0" if supported else "B5",
                             "note": "Storage/internal counters are not individual end-user capabilities",
                             "source": url(state_path)})
    write_csv(output / "settings.csv", setting_rows)
    format_path = Path("core/domain/src/main/kotlin/com/t8rin/imagetoolbox/core/domain/image/model/ImageFormat.kt")
    formats = read(format_path)
    format_rows = []
    for match in re.finditer(r'^\s*title = "([^"]+)"', formats, re.M):
        title = match.group(1)
        analogy = config["formats_analogues"].get(title)
        format_rows.append({"format_variant": title, "hearth_status": "⏳ Partial analogue" if analogy else "⏳ Missing output backend",
                            "hearth_path": analogy or "", "scope": "Output/backend declaration, not input decoder or measured profile",
                            "source": url(format_path, formats[:match.start()].count("\n") + 1)})
    write_csv(output / "formats.csv", format_rows)
    for stem, rows in [("modules", module_rows), ("filters", filter_rows),
                       ("readme-features", readme_rows), ("settings", setting_rows), ("formats", format_rows)]:
        if stem == "readme-features":
            columns = [("hierarchy", "Advertised feature / variant"), ("hearth_status", "Hearth"), ("hearth_path", "Existing analogue"), ("source", "Pinned source")]
        elif stem == "filters":
            columns = [("title", "Filter"), ("filter", "Source type"), ("group", "Group"), ("hearth_status", "Hearth"), ("hearth_kind", "Hearth analogue"), ("source", "Pinned source")]
        elif stem == "modules":
            columns = [("module", "Module"), ("hearth_status", "Hearth"), ("batch", "Batch"), ("remaining_scope", "Remaining scope")]
        else:
            columns = [(key, key.replace("_", " ").capitalize()) for key in rows[0] if key != "source"] + [("source", "Pinned source")]
        write_table(output / (stem + ".md"), stem.replace("-", " "), rows, columns)
    manifest = {"date": "2026-10-12", "upstream": "https://github.com/T8RIN/ImageToolbox", "pin": pin,
                "metadata_refresh": False, "competitor_build_or_device_test": False,
                "counts": {"feature_modules": len(module_rows), "top_level_routes": len(route_rows),
                           "filter_ui_classes": len(filter_rows), "readme_claim_bullets": len(readme_rows),
                           "settings_fields": len(setting_rows), "output_format_titles": len(format_rows)},
                "inputs_sha256": files,
                "mapping_sha256": hashlib.sha256((Path(__file__).parent / "imagetoolbox-parity.json").read_bytes()).hexdigest()}
    (output / "manifest.json").write_text(json.dumps(manifest, indent=2) + "\n")
    markdown = ["# Image Toolbox: every top-level route against Hearth", "", f"Pin `{pin}`. Source comparison only; ⏳ never means phone-tested parity.", "",
                "| Upstream route | Hearth status | Next batch | Existing Hearth path / remaining scope |", "|---|---|---|---|"]
    for row in route_rows:
        scope = (f"`{row['hearth_path']}` · " if row["hearth_path"] else "") + row["remaining_scope"]
        markdown.append(f"| [{row['title']}]({row['source']}) (`{row['route']}`) | {row['hearth_status']} | {row['batch']} | {scope.replace('|', '/')} |")
    (output / "routes.md").write_text("\n".join(markdown) + "\n")
    print(json.dumps(manifest["counts"], indent=2))


if __name__ == "__main__":
    main()
