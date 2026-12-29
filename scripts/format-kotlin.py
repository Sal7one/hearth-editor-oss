#!/usr/bin/env python3
"""Format the application/UI modules with a pinned, checksum-verified ktfmt tool."""
from pathlib import Path
import argparse
import hashlib
import subprocess
import urllib.request

ROOT = Path(__file__).resolve().parents[1]
VERSION = "0.63"
SHA256 = "a015521ddb1c7a80c41edb56b91b4a231439592ffd2e85ac866ff8134c37c112"
MODULES = ("app", "core-common", "core-navigation", "core-model", "core-data", "core-ui",
           "feature-home", "feature-photo", "feature-video", "feature-intake", "feature-export",
           "feature-settings", "feature-workflows", "feature-compare")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="Check without modifying Kotlin files")
    args = parser.parse_args()
    jar = ROOT / "build" / "tools" / f"ktfmt-{VERSION}.jar"
    jar.parent.mkdir(parents=True, exist_ok=True)
    if not jar.is_file():
        url = f"https://repo.maven.apache.org/maven2/com/facebook/ktfmt/{VERSION}/ktfmt-{VERSION}-with-dependencies.jar"
        with urllib.request.urlopen(url, timeout=60) as response:
            payload = response.read(128 * 1024 * 1024 + 1)
        if len(payload) > 128 * 1024 * 1024 or hashlib.sha256(payload).hexdigest() != SHA256:
            raise SystemExit("Formatter download failed integrity verification")
        jar.write_bytes(payload)
    if hashlib.sha256(jar.read_bytes()).hexdigest() != SHA256:
        raise SystemExit("Formatter checksum mismatch; refusing to execute")
    files = sorted(str(path) for module in MODULES for path in (ROOT / module / "src").rglob("*.kt"))
    options = ["--dry-run", "--set-exit-if-changed"] if args.check else ["--quiet"]
    return subprocess.run(["java", "-jar", str(jar), "--kotlinlang-style", *options, *files], check=False).returncode


if __name__ == "__main__":
    raise SystemExit(main())
