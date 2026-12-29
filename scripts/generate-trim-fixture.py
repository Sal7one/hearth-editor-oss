#!/usr/bin/env python3
"""Generate a synthetic, non-keyframe trim fixture; no downloaded media needed."""
import hashlib
from pathlib import Path
import subprocess

root = Path(__file__).resolve().parents[1]
output = root / "app/build/generated/trim-test-assets/trim-source.mp4"
output.parent.mkdir(parents=True, exist_ok=True)
subprocess.run([
    "ffmpeg", "-hide_banner", "-loglevel", "error", "-y",
    "-f", "lavfi", "-i", "testsrc2=size=160x90:rate=30",
    "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000",
    "-t", "3", "-c:v", "libx264", "-g", "60", "-bf", "2",
    "-pix_fmt", "yuv420p", "-c:a", "aac", str(output),
], check=True)
print(f"{output}\nSHA-256 {hashlib.sha256(output.read_bytes()).hexdigest()}")
