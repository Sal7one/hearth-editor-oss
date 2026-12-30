#!/usr/bin/env python3
"""Build the complete Craft libraries and their matching generated Kotlin bridge."""
from pathlib import Path
import argparse
import os
import shutil
import subprocess

ROOT = Path(__file__).resolve().parent.parent

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--ndk',required=True,type=Path)
    p.add_argument('--output',required=True,type=Path)
    p.add_argument('--profile', choices=('dev', 'release'), default='dev')
    p.add_argument('--target-dir',type=Path,default=Path(os.environ.get('CARGO_TARGET_DIR', ROOT/'build/craft-backends/bridge')))
    args=p.parse_args()
    subprocess.run(['python3',str(ROOT/'scripts/craft-backends.py'),'verify'],check=True)
    cargo=Path.home()/'.cargo/bin/cargo'
    env=os.environ.copy()
    target=args.target_dir.resolve()
    env.update({'ANDROID_NDK_HOME':str(args.ndk.resolve()),'RUSTUP_TOOLCHAIN':'1.99.0','CARGO_TARGET_DIR':str(target),
                'CARGO_BUILD_JOBS':env.get('CARGO_BUILD_JOBS','4'),'CARGO_INCREMENTAL':'0','CARGO_PROFILE_DEV_DEBUG':'0'})
    env['CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS']='-C link-arg=-Wl,-z,max-page-size=16384'
    manifest=str(ROOT/'backends/craft-native/Cargo.toml')
    build = [str(cargo), '+1.99.0', 'ndk', '-t', 'arm64-v8a', '--platform', '29',
             'build', '--locked', '--manifest-path', manifest, '-p', 'hearth-craft-native']
    if args.profile == 'release':
        build.append('--release')
    target_env = env.copy()
    if args.profile == "release":
        # Panic locations otherwise disclose absolute paths in the shipped engine.
        cargo_home = Path(env.get("CARGO_HOME", Path.home() / ".cargo")).resolve()
        target_env["CARGO_ENCODED_RUSTFLAGS"] = chr(31).join([
            "-C", "link-arg=-Wl,-z,max-page-size=16384",
            f"--remap-path-prefix={ROOT.resolve()}=/hearth",
            f"--remap-path-prefix={cargo_home}=/cargo",
        ])
    subprocess.run(build, env=target_env, cwd=ROOT/'backends/craft-native', check=True)
    subprocess.run([str(cargo),'+1.99.0','build','--locked','--manifest-path',manifest,'-p','hearth-craft-bindgen'],env=env,check=True)
    profile_dir = 'release' if args.profile == 'release' else 'debug'
    lib = target/'aarch64-linux-android'/profile_dir/'libhearth_craft.so'
    output=args.output.resolve();kotlin=output/'kotlin';jni=output/'jni/arm64-v8a'
    kotlin.mkdir(parents=True,exist_ok=True);jni.mkdir(parents=True,exist_ok=True)
    subprocess.run([str(target/'debug/hearth-craft-bindgen'),'generate',str(lib),'--language','kotlin','--out-dir',str(kotlin),'--no-format'],env=env,cwd=ROOT/'backends/craft-native',check=True)
    shutil.copy2(lib,jni/'libhearth_craft.so')

if __name__=='__main__':main()
