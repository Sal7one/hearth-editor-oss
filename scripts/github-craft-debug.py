#!/usr/bin/env python3
"""Build and test the Android UI with the verified ARM64 Craft library from GitHub.

Requires the pinned release APK, Cargo, a JDK and the Android SDK.
Use --with-d3 for the release's experimental ARM64 decision runtime. Model
weights are installed separately through Settings → AI models.
The normal source build and all release tasks remain separate.
"""
import argparse
import hashlib
import os
from pathlib import Path
import re
import shutil
import struct
import subprocess
import sys
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parents[1]
REPO = "Sal7one/hearth-editor-oss"
TAG = "v0.1.4-arm64"
ASSET = "hearth-editor-v0.1.4-arm64-release.apk"
SHA256 = "22a10c0970bd6a2e4e6c212f085f1b2c7b6c504d2ce8d3a88c5f9fef67216f3e"
SOURCE_REVISION = "0229650a921fbbcc4b786262fbbf938b5af4a3a4"
WORK = ROOT / ".gradle/github"
NATIVE = ROOT / "backends/craft-native"
MODELS = ROOT / "core-ai-models/src/main/kotlin/dev/hearth/core/ai/models"
D3_LIBRARIES = (
    "libhearth_d3.so", "libllama.so", "libllama-common.so", "libmtmd.so",
    "libggml-base.so", "libggml.so", "libggml-opencl.so", "libggml-vulkan.so",
    *(f"libggml-cpu-android_armv{isa}.so" for isa in
      ("8.0_1", "8.2_1", "8.2_2", "8.6_1", "9.0_1", "9.2_1", "9.2_2")),
)


def run(*args, cwd=ROOT):
    subprocess.run(args, cwd=cwd, check=True)


def verify_d3_jni(data):
    """Check the exported entry points of this pinned release against the local adapters."""
    table = struct.unpack_from("<Q", data, 40)[0]
    stride, count = struct.unpack_from("<HH", data, 58)
    sections = [struct.unpack_from("<IIQQQQIIQQ", data, table + i * stride) for i in range(count)]
    symbols = next(s for s in sections if s[1] == 11)  # SHT_DYNSYM
    names = sections[symbols[6]][4]
    exports = {}
    for offset in range(symbols[4], symbols[4] + symbols[5], symbols[9]):
        name, info, _, section, address, size = struct.unpack_from("<IBBHQQ", data, offset)
        if section == 0 or info != 0x12:  # Defined global functions
            continue
        start = names + name
        symbol = data[start:data.index(b"\0", start)].decode("ascii")
        text = sections[section]
        pos = text[4] + address - text[3]
        exports[symbol] = data[pos:pos + size]
    for source, owner in (("D3Session", "D3SessionNative"),
                          ("UnlimitedSvgLocalSession", "UnlimitedSvgNative"),
                          ("EmbeddingSimilarity", "HearthEmbeddingNative")):
        kotlin = (MODELS / f"{source}.kt").read_text()
        prefix = "Java_dev_hearth_core_ai_models_" + owner + "_"
        expected = set(re.findall(r"external fun (\w+)\(", kotlin))
        found = {name[len(prefix):] for name in exports if name.startswith(prefix)}
        if not expected or expected != found:
            raise SystemExit(f"JNI mismatch in {source}: {sorted(expected ^ found)}")
        if "protocolVersion" in expected:
            # Both getters in this exact APK are AArch64 MOV W0, #version followed by RET.
            version = re.search(r"const val PROTOCOL = (\d+)", kotlin)
            if not version or exports[prefix + "protocolVersion"] != struct.pack(
                    "<II", 0x52800000 | (int(version[1]) << 5), 0xD65F03C0):
                raise SystemExit(f"JNI protocol mismatch in {source}")


def extract_d3(archive):
    # A separate JNI root keeps opt-in libraries out of later plain debug builds.
    destination = WORK / "d3"
    for name in D3_LIBRARIES:
        member = "lib/arm64-v8a/" + name
        data = archive.read(member)
        if data[:6] != b"\x7fELF\x02\x01" or struct.unpack_from("<HH", data, 16) != (3, 183):
            raise SystemExit(f"Expected an ARM64 shared library: {name}")
        if name == "libhearth_d3.so":
            verify_d3_jni(data)
        path = destination / member
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)
    expected = {Path("arm64-v8a") / name for name in D3_LIBRARIES}
    root = destination / "lib"
    if {path.relative_to(root) for path in root.rglob("*.so")} != expected:
        raise SystemExit(f"Unexpected native libraries in {root}")


def release_library(with_d3=False):
    WORK.mkdir(parents=True, exist_ok=True)
    def verify(path):
        digest = hashlib.sha256()
        with path.open("rb") as stream:
            for block in iter(lambda: stream.read(1024 * 1024), b""):
                digest.update(block)
        if digest.hexdigest() != SHA256:
            raise SystemExit(f"Unexpected SHA-256 for {path}. Expected {ASSET} from {REPO}.")

    override = os.getenv("HEARTH_PINNED_APK")
    apk = Path(override).expanduser().resolve() if override else WORK / ASSET
    if not apk.is_file() and not override:
        with tempfile.TemporaryDirectory(dir=WORK) as tmp:
            download = Path(tmp) / ASSET
            if shutil.which("gh") and (os.environ.get("GH_TOKEN") or
                    subprocess.run(["gh", "auth", "status", "--active", "-h", "github.com"],
                                   stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL).returncode == 0):
                run("gh", "release", "download", TAG, "-R", REPO, "-p", ASSET, "-O", download)
            else:
                run("curl", "--fail", "--location", "--retry", "3", "--proto", "=https",
                    f"https://github.com/{REPO}/releases/download/{TAG}/{ASSET}", "-o", download)
            verify(download)
            download.replace(apk)
    if not apk.is_file():
        raise SystemExit(f"Missing pinned release APK at {apk}")
    verify(apk)
    # The prebuilt engine comes from the release tag even when compiling a newer checkout.
    run(sys.executable, ROOT / "scripts/check-android-apk.py", apk, SOURCE_REVISION)
    with zipfile.ZipFile(apk) as archive:
        if with_d3:
            extract_d3(archive)
        return Path(archive.extract("lib/arm64-v8a/libhearth_craft.so", WORK))


def generate_bindings(library):
    tool = WORK / "bindgen"
    shutil.copytree(NATIVE / "bindgen", tool, dirs_exist_ok=True, ignore=shutil.ignore_patterns("target"))
    # The standalone generator has a different dependency graph from the main workspace.
    shutil.copyfile(ROOT / "scripts/bindgen/Cargo.lock", tool / "Cargo.lock")
    run("cargo", "build", "--locked", cwd=tool)

    # UniFFI 0.32 reads SHT_SYMTAB only. The stripped APK retains its metadata in
    # SHT_DYNSYM. Relabel that section in a temporary parser input, never in the APK.
    data = bytearray(library.read_bytes())
    table = struct.unpack_from("<Q", data, 40)[0]
    stride, count = struct.unpack_from("<HH", data, 58)
    for index in range(count):
        field = table + index * stride + 4
        if struct.unpack_from("<I", data, field)[0] == 11:
            struct.pack_into("<I", data, field, 2)
    with tempfile.TemporaryDirectory(dir=WORK) as tmp:
        metadata = Path(tmp) / "metadata.so"
        metadata.write_bytes(data)
        config = Path(tmp) / "config.toml"
        config.write_text((NATIVE / "uniffi.toml").read_text().replace(
            "[bindings.kotlin]", "[crates.hearth_craft.bindings.kotlin]"))
        run(tool / "target/debug/hearth-craft-bindgen", "generate", metadata,
            "--language", "kotlin", "--config", config, "--out-dir", WORK / "kotlin",
            "--no-format", "--metadata-no-deps", cwd=tool)


def write_init(with_d3=False):
    """Generate an isolated init file for the selected debug build. Returns its path."""
    WORK.mkdir(parents=True, exist_ok=True)
    init = WORK / ("check-d3.gradle" if with_d3 else "check.gradle")
    script = """gradle.beforeProject { p ->
    if (p.path in [':app', ':core-craft']) p.ext.hearthPinnedCraft = true
    if (p.path == ':core-craft') {
        p.afterEvaluate {
            def github = p.rootProject.file('.gradle/github')
            p.android.sourceSets.debug.java.srcDir(new File(github, 'kotlin'))
            p.android.sourceSets.debug.jniLibs.srcDir(new File(github, 'lib'))
        }
    }
"""
    if with_d3:
        script += """    if (p.path == ':core-ai-models') {
        p.pluginManager.withPlugin('com.android.library') {
            if (p.findProperty('hearth.d3Prototype') == 'true') {
                throw new GradleException('Use either source-built D3 or the GitHub debug runtime.')
            }
            def debug = p.android.buildTypes.getByName('debug')
            debug.buildConfigField('boolean', 'D3_PROTOTYPE_BUILT', 'true')
            debug.buildConfigField('boolean', 'D3_EXPERIMENTAL_ENABLED', 'true')
            p.android.sourceSets.debug.jniLibs.srcDir(p.rootProject.file('.gradle/github/d3/lib'))
        }
    }
"""
    init.write_text(script + "}\n")
    return init


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--with-d3", action="store_true", help="include the experimental D3 runtime")
    args = parser.parse_args()
    generate_bindings(release_library(args.with_d3))
    init = write_init(args.with_d3)
    print(f"Debug only. Using the Craft binary from {TAG}. Engine sources are not compiled in this build.", flush=True)
    if args.with_d3:
        print("Experimental ARM64 D3 runtime enabled. Install model weights separately.", flush=True)
    run(ROOT / "gradlew", "-I", init, "-x", ":core-craft:buildCraftNative",
        ":feature-craft:testDebugUnitTest", ":app:testDebugUnitTest", ":app:assembleDebug")


if __name__ == "__main__":
    main()
