#!/usr/bin/env python3
"""Inventory Android Rust software without building it. Python 3.9+.

Run after checking out both engine submodules. The default checks the committed
notices. --write refreshes them after license review. --mpl-archive PATH creates
a separate ZIP for the release from verified, unmodified Cargo source packages.
"""
import argparse
import hashlib
import html
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import zipfile

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "third_party/notices/rust"
TARGET = "aarch64-linux-android"
RUST = "1.99.0"
REGISTRY = "registry+https://github.com/rust-lang/crates.io-index"
PROJECT = "https://github.com/Sal7one/hearth-editor-oss"
NOTICE = re.compile(r"^(?:licen[cs]e|copyright|copying|notice|authors|unlicense|patents)(?:\b|_)", re.I)
# SPDX identifiers in the current reviewed graph, including the legacy slash
# notation. Any new terms require review even during --write.
APPROVED = set("""
0BSD Apache-2.0 BSD-2-Clause BSD-3-Clause BSL-1.0 CC0-1.0 CDLA-Permissive-2.0
IJG ISC MIT MIT-0 MPL-2.0 Unicode-3.0 Unlicense Zlib
""".split())
SOURCES = json.loads((ROOT / "backends/craft/sources.lock.json").read_text())["sources"]


def require(condition, message):
    if not condition:
        raise ValueError(message)


def cargo(manifest, *args):
    command = [shutil.which("cargo") or "cargo", *args, "--locked", "--manifest-path", str(manifest)]
    return subprocess.check_output(command, cwd=manifest.parent, text=True,
                                   env=dict(os.environ, RUSTUP_TOOLCHAIN=RUST))


def graph():
    packages = {}
    checksums = {}
    for backend, tag in [("craft-extras", "E"), ("craft-native", "N")]:
        manifest = ROOT / "backends" / backend / "Cargo.toml"
        # Cargo metadata also resolves dev/build edges and the bindgen workspace
        # member. Select only the target's normal edges using Cargo's resolver.
        metadata = json.loads(cargo(manifest, "metadata", "--format-version=1", "--filter-platform", TARGET))
        tree = cargo(manifest, "tree", "--target", TARGET, "-p", "hearth-" + backend,
                     "--edges", "normal,no-proc-macro", "--prefix", "none", "--format", "{p}")
        for line in sorted(set(tree.splitlines())):
            name, version, *_ = line.split()
            matches = [p for p in metadata["packages"] if p["name"] == name and p["version"] == version[1:]
                       and (not (p["source"] or "").startswith("git+") or p["source"].split("#")[-1][:8] in line)]
            require(len(matches) == 1, "Cannot identify resolved package " + line)
            p = matches[0]
            entry = packages.setdefault(p["id"], dict(p, tags=set()))
            entry["tags"].add(tag)
        if backend == "craft-native":
            # Templates and macros emit Rust scaffolding and Kotlin in this APK.
            for p in metadata["packages"]:
                if p["name"].startswith("uniffi_") and p["id"] not in packages:
                    packages[p["id"]] = dict(p, tags={"G"})
        # Read the three scalar fields of Cargo's generated lockfile without
        # requiring Python 3.11's tomllib on the macOS release machine.
        for block in manifest.with_name("Cargo.lock").read_text().split("[[package]]")[1:]:
            row = dict(re.findall(r'^(name|version|checksum|source) = "([^"]+)"$', block, re.M))
            if row.get("source") == REGISTRY:
                key = (row["name"], row["version"])
                require(checksums.setdefault(key, row["checksum"]) == row["checksum"], "Conflicting Cargo locks")
    return sorted(packages.values(), key=lambda p: (p["name"], p["version"], p["source"] or "")), checksums


def text_files(folder):
    return [q for q in sorted(folder.iterdir()) if q.is_file() and NOTICE.match(q.name)]


def normalize(body):
    return "\n".join(line.rstrip() for line in body.strip().splitlines())


class Notices:
    def __init__(self, prefix):
        self.references = {}
        self.bodies = {}
        self.prefix = prefix

    def add(self, body):
        text = normalize(body)
        require(text and "\0" not in text, "Invalid notice text")
        # Keep one complete upstream copy of notices differing only in layout.
        key = " ".join(text.split())
        if key not in self.references:
            ref = f"{self.prefix}{len(self.references) + 1:03}"
            self.references[key] = ref
            self.bodies[ref] = text
        return self.references[key]

    def render(self):
        return "".join(f"\n[{ref}]\n{body}\n" for ref, body in self.bodies.items())


def source_info(folder, p, checksums):
    name, version, source = p["name"], p["version"], p["source"]
    if source == REGISTRY:
        return (f"https://static.crates.io/crates/{name}/{name}-{version}.crate",
                checksums[name, version], None)
    if source:
        require(source.startswith("git+https://github.com/"), f"Review external source {source}")
        url = source[4:].split("?")[0].split("#")[0].removesuffix(".git")
        revision = source.split("#")[-1]
        require(re.fullmatch("[a-f0-9]{40}", revision), f"Unpinned Git revision {revision}")
        top = next(d for d in [folder, *folder.parents] if (d / ".git").exists())
        return f"{url}/tree/{revision}/{folder.relative_to(top)}", "-", top
    for engine in SOURCES:
        top = ROOT / engine["path"]
        if folder.is_relative_to(top):
            url = engine["url"].removesuffix(".git")
            return f"{url}/tree/{engine['revision']}/{folder.relative_to(top)}", "-", top
    require(folder in (ROOT / "backends/craft-native", ROOT / "backends/craft-extras"),
            f"Review local dependency {folder}")
    return f"{PROJECT}/releases • {folder.relative_to(ROOT)}", "-", None


def supplements(folder, p, packages):
    # A few published .crate archives omit their workspace license. The
    # following files were checked against the release commits in .cargo_vcs_info.json.
    version = p["version"]
    name = p["name"]
    if name == "accesskit":
        # https://github.com/AccessKit/accesskit/blob/f3026222559c7f5f46d8f25cb7404de68eb149f0/LICENSE.chromium
        license_path = OUT / f"accesskit-{version}-chromium.LICENSE"
        require(hashlib.sha256(license_path.read_bytes()).hexdigest() ==
                "845022e0c1db1abb41a6ba4cd3c4b674ec290f3359d9d3c78ae558d4c0ed9308", "AccessKit license changed")
        yield license_path
    if name == "rmcp":
        # src/model/extension.rs adapts http's extension map.
        yield packages["http", "1.5.0"] / "LICENSE-MIT"
    if name == "alloc-stdlib":
        sibling = "alloc-no-stdlib", {"0.2.4": "2.0.4", "0.3.0": "3.0.0"}[version]
        yield packages[sibling] / "LICENSE"
    if name == "pulp-wasm-simd-flag":
        yield packages["pulp", "0.22.3"] / "LICENSE"
    if name == "wuff":
        # https://github.com/nicoburns/wuff/blob/0bb77cb3448100b8f560abf796014c8b85d75e23/LICENSE
        license_path = OUT / f"wuff-{version}.LICENSE"
        require(hashlib.sha256(license_path.read_bytes()).hexdigest() ==
                "4b373ba4395e35d44ba1f41202c179b57ca3c5ba5e4a1aaafa1547aede7e1eb7", "Wuff license changed")
        yield license_path
    # These packages include third-party implementations below the crate root.
    for sub in ("src", "third_party", "assets"):
        for path in sorted((folder / sub).rglob("*")):
            if path.is_file() and (NOTICE.match(path.name) or path.name.endswith("_LICENSE.txt")):
                if path.suffix.lower() not in {".rs", ".h", ".c"}:
                    yield path


def source_notices(folder, name):
    # A crate-level SPDX expression can omit per-file credits and license
    # terms in embedded code (notably IJG's FDCT and the MPSC queue).
    embedded = {
        "image": "src/codecs/jpeg/transform.rs",
        "futures-channel": "src/mpsc/queue.rs",
    }
    if name in embedded:
        source = (folder / embedded[name]).read_text()
        require(source.startswith("/*") and "*/" in source, f"Check embedded license for {name}")
        yield source[2:source.index("*/")].strip()
    copyrights = set()
    for sub in ("src", "crypto", "third_party", "include"):
        for f in (folder / sub).rglob("*"):
            if f.suffix not in {".c", ".cpp", ".h", ".rs", ".S", ".inl"} or not f.is_file():
                continue
            with f.open("rb") as file:
                header = file.read(4096).decode("utf-8", "ignore")
            for line in header.splitlines():
                credit = line.strip(" */!\t")
                if re.match(r"Copyright (?:\([Cc]\)|©|[12][09]|The |Mozilla )", credit):
                    copyrights.add(re.sub(r"\s+See the(?: COPYRIGHT)?$", "", credit))
            if re.search("Incompatible With Secondary Licenses", header, re.I):
                raise ValueError(f"Review secondary licensing of {name}")
    if copyrights:
        yield "\n".join(sorted(copyrights))


def license_files(folder, p, top, packages):
    files = text_files(folder) + list(supplements(folder, p, packages))
    if top:
        files.extend(text_files(top))
        if p["name"] in ("craft-jpeg", "craft-pdf"):
            group = "jpeg-encoder-0.6.1" if p["name"] == "craft-jpeg" else "pdf-backend"
            files.extend(q for q in sorted((top / "licenses" / group).rglob("*")) if q.is_file())
    license_id = p["license"]
    if license_id == "MPL-2.0":
        files.append(packages["symphonia", "0.6.1"] / "LICENSE")
    if "Apache-2.0" in license_id:
        files.append(OUT.parent / "Apache-2.0.txt")
    require(files, "Missing license text for " + p["name"])
    return files


def generate(packages, checksums):
    folders = {(p["name"], p["version"]): Path(p["manifest_path"]).parent for p in packages}
    notices = Notices("R")
    rows = []
    mpl = []
    for p in packages:
        folder = Path(p["manifest_path"]).parent
        url, checksum, top = source_info(folder, p, checksums)
        declared = p["license"]
        refs = ["../LICENSE"]
        if declared is None and url.startswith(PROJECT + "/releases"):
            declared = "GPL-3.0-only"
        else:
            require(declared, f"Missing license for {p['name']}")
            terms = re.split(r"[\s()/]+", declared.replace(" WITH LLVM-exception", ""))
            require(set(terms) <= APPROVED | {"AND", "OR", ""}, f"Review {p['name']} license {declared}")
            refs = []
            for q in license_files(folder, p, top, folders):
                ref = notices.add(q.read_text(encoding="utf-8-sig"))
                if ref not in refs:
                    refs.append(ref)
            if p["source"] is not None:
                for body in source_notices(folder, p["name"]):
                    refs.append(notices.add(body))
            if "MPL-2.0" in terms:
                require(p["source"] == REGISTRY, "Review MPL source distribution")
                mpl.append((p, checksum))
        rows.append("\t".join(["".join(sorted(p["tags"])), p["name"], p["version"], declared,
                               ",".join(refs), url, checksum]))
    intro = f"""Hearth Editor • Rust dependency notices
Android arm64 • {TARGET} • Rust {RUST}

The matching release, source and build scripts are at {PROJECT}/releases.
Use the release matching the app version. Cargo.lock in each backend pins the
packages, checksums and Git revisions. Unpack .crate files as gzip tar archives.

N   libhearth_craft.so
E   libhearth_craft_extras.so
G   UniFFI binding generators (included for the generated Kotlin and Rust code)

These are the resolved target dependencies. Some functions can be removed by
link-time optimization. Upstream notices can describe additional platforms and
optional features. A slash in a legacy Cargo license expression denotes OR.
Hearth uses the permissive option where alternative terms are offered.
Hearth's GPL-3.0-only license is in ../LICENSE in the APK and in LICENSE
at the source root. Rust standard library notices are in rust-std.txt.
See also the engine and asset notices.

MPL-2.0 covered source is available, unchanged, from the direct package links
in the table and the MPL source archive with the matching release. You may
obtain, use and redistribute that source under the Mozilla Public License 2.0.
See the referenced MPL terms, including section 3.3 on larger works.

This software is based in part on the work of the Independent JPEG Group.

Library\tPackage\tVersion\tDeclared license\tNotices\tSource\tCargo SHA-256
"""
    return intro + "\n".join(rows) + "\n" + notices.render(), mpl


def archive(dest, mpl):
    entries = {}
    for p, digest in mpl:
        folder = Path(p["manifest_path"]).parent
        file = folder.name + ".crate"
        data = (folder.parents[2] / "cache" / folder.parent.name / file).read_bytes()
        require(hashlib.sha256(data).hexdigest() == digest, "Cargo checksum mismatch for " + file)
        entries[file] = data
    entries["SHA256SUMS"] = "".join(f"{hashlib.sha256(data).hexdigest()}  {file}\n"
                                   for file, data in entries.items()).encode()
    terms = next(Path(p["manifest_path"]).parent / "LICENSE" for p, _ in mpl
                 if p["name"] == "symphonia" and p["version"] == "0.6.1")
    entries["MPL-2.0.txt"] = terms.read_bytes()
    entries["README.txt"] = (
        "Hearth Editor • MPL-2.0 source code\n\n"
        "The .crate files are original crates.io source tarballs. Extract each with tar -xzf.\n"
        "Both Cargo.lock files in the matching Hearth source release identify the versions.\n"
        "Includes UniFFI binding generators. Source is provided under MPL-2.0.\n"
    ).encode()
    with zipfile.ZipFile(dest, "w") as z:
        for file, data in sorted(entries.items()):
            z.writestr(zipfile.ZipInfo(file), data)
    print(f"{dest}: {len(mpl)} MPL source packages, SHA-256 {hashlib.sha256(dest.read_bytes()).hexdigest()}")


def standard_library():
    """Condense rustc's multi-platform COPYRIGHT-library report without dropping distinct notices."""
    rustc = os.environ.get("RUSTC", "rustc")
    env = dict(os.environ, RUSTUP_TOOLCHAIN=RUST)
    sysroot = subprocess.check_output([rustc, "--print", "sysroot"], text=True, env=env).strip()
    docs = Path(sysroot) / "share/doc/rust"
    if not (docs / "COPYRIGHT-library.html").is_file():
        # Some distributions split rust-docs from rustc.
        return None
    report = (docs / "COPYRIGHT-library.html").read_text()
    summary, deps = report.split('<h2 id="out-of-tree-dependencies">')
    summary = html.unescape(re.sub("<[^>]+>", "", summary.split('<h2 id="short-version">')[1]))
    summary = "\n".join(line.strip() for line in summary.splitlines() if line.strip())
    notices = Notices("S")
    rows = []
    for name in ("MIT", "Apache-2.0", "Unicode-3.0", "BSD-2-Clause", "LLVM-exception"):
        ref = notices.add((docs / "licenses" / f"{name}.txt").read_text())
        rows.append(f"{name} [{ref}]")
    for entry in deps.split("<h3>")[1:]:
        source = re.search(r'<a href="([^"]+)"', entry)[1]
        license_id = html.unescape(re.search(r"<b>License:</b> ([^<]+)", entry)[1])
        refs = [notices.add(html.unescape(body)) for body in re.findall(r"<pre>(.*?)</pre>", entry, re.S)]
        rows.append(f"{source}\t{license_id}\t{','.join(refs)}".rstrip())
    return f"""Rust standard library {RUST}
https://github.com/rust-lang/rust/tree/{RUST}/library

Condensed from the Rust distribution's COPYRIGHT-library.html. Its package list
covers all platforms, including Windows, WASM and Fortanix SGX. Hearth targets
Android arm64. Where optional LGPL terms appear, Hearth uses the MIT alternative.

{summary}

Source and license references
""" + "\n".join(rows) + "\n" + notices.render()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    action = parser.add_mutually_exclusive_group()
    action.add_argument("--write", action="store_true", help="Refresh checked-in notices after review")
    action.add_argument("--check", action="store_true", help="Fail if notices are stale (default)")
    parser.add_argument("--mpl-archive", type=Path, metavar="FILE.zip", help="Write matching MPL source bundle")
    parser.add_argument("--offline", action="store_true", help="Use only cached Cargo sources")
    args = parser.parse_args()
    if args.offline:
        os.environ["CARGO_NET_OFFLINE"] = "true"
    tool = subprocess.check_output(["cargo", "--version"], env=dict(os.environ, RUSTUP_TOOLCHAIN=RUST), text=True)
    require(tool.split()[1] == RUST, f"Use Cargo {RUST}")
    packages, checksums = graph()
    notice, mpl = generate(packages, checksums)
    std = standard_library()
    for path, body in [(OUT / "NOTICE.txt", notice), (OUT / "rust-std.txt", std)]:
        if body is None:
            require(path.exists() and path.read_text().startswith("Rust standard library " + RUST + "\n")
                    and hashlib.sha256(path.read_bytes()).hexdigest() ==
                    "198192c9650bf56989fd39a27356be98554a55cb26eeec5050d5415bdab94431",
                    "Install the complete Rust " + RUST + " toolchain to regenerate standard library notices.")
            print("Standard library notices checked against the reviewed toolchain digest.")
        elif args.write:
            path.write_text(body)
        else:
            require(path.is_file() and path.read_text() == body, f"Stale {path.name}. Review and run with --write.")
    generators = sum(p["tags"] == {"G"} for p in packages)
    print(f"Rust {RUST} {TARGET}: {len(packages) - generators} target packages and {generators} UniFFI generators")
    if args.mpl_archive:
        archive(args.mpl_archive, mpl)


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, subprocess.CalledProcessError) as exc:
        sys.exit(str(exc))
