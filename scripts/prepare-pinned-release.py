#!/usr/bin/env python3
"""Prepare Craft and D3 for the optional ARM64 release with pinned prebuilt engines."""
from pathlib import Path
import runpy

if __name__ == "__main__":
    helper = runpy.run_path(str(Path(__file__).with_name("github-craft-debug.py")))
    library = helper["release_library"](True)
    helper["generate_bindings"](library)
    print("Verified Craft and D3 libraries and regenerated Kotlin bindings for pinned-release.gradle.")
