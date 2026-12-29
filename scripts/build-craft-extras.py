#!/usr/bin/env python3
"""Build the ARM64 FilmCraft snapshot bridge independently of the UniFFI engine."""
import argparse
import os
import platform
import shutil
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CRATE = ROOT / "backends/craft-extras"
TARGET = "aarch64-linux-android"
LIBRARY = "libhearth_craft_extras.so"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ndk", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--profile", choices=("dev", "release"), default="dev")
    args = parser.parse_args()

    host = {"Darwin": "darwin-x86_64", "Linux": "linux-x86_64", "Windows": "windows-x86_64"}[platform.system()]
    toolchain = args.ndk.resolve() / "toolchains/llvm/prebuilt" / host / "bin"
    linker = toolchain / (f"{TARGET}29-clang.cmd" if os.name == "nt" else f"{TARGET}29-clang")
    if not linker.is_file():
        parser.error(f"Missing Android NDK linker at {linker}")
    cargo = shutil.which("cargo") or str(Path.home() / ".cargo/bin/cargo")
    target_dir = ROOT / "build/craft-backends/extras"
    env = os.environ.copy()
    # Keep local project and package-cache paths out of release binaries.
    if args.profile == "release":
        cargo_home = Path(env.get("CARGO_HOME", Path.home() / ".cargo")).resolve()
        flags = ["-C", "link-arg=-Wl,-z,max-page-size=16384",
                 f"--remap-path-prefix={ROOT.resolve()}=/hearth",
                 f"--remap-path-prefix={cargo_home}=/cargo"]
        env["CARGO_ENCODED_RUSTFLAGS"] = chr(31).join(flags)
    env.update({
        "CARGO_TARGET_DIR": str(target_dir),
        "CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER": str(linker),
        "CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS": "-C link-arg=-Wl,-z,max-page-size=16384",
        "CARGO_BUILD_JOBS": env.get("CARGO_BUILD_JOBS", "2"),
    })
    subprocess.run(
        [cargo, "build", "--locked", "--target", TARGET, "--profile", args.profile],
        env=env, cwd=CRATE, check=True,
    )
    output = args.output.resolve() / "arm64-v8a"
    output.mkdir(parents=True, exist_ok=True)
    profile_dir = "release" if args.profile == "release" else "debug"
    shutil.copy2(target_dir / TARGET / profile_dir / LIBRARY, output / LIBRARY)


if __name__ == "__main__":
    main()
