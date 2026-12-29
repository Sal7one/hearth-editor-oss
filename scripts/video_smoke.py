#!/usr/bin/env python3
"""Exercise FilmCraft on an unlocked English Android test device with Hearth Home in front.

--bench creates a fresh project from the 3 s fixture in Movies, plays, exports
to local Downloads and verifies the decoded bytes. --project reopens a matching
Home Continue card. See docs/video-smoke.md for prerequisites and limitations.
"""
import argparse
from contextlib import suppress
import json
import os
from pathlib import Path
import re
import secrets
import shlex
import shutil
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
CLIP = ROOT / "app/src/main/assets/engine-bench/clip.mp4"
APP = "com.sal7one.heartheditor"
PICKERS = {"com.android.documentsui", "com.google.android.documentsui"}
TIMING = re.compile(r"\bplayback ms=(\d+) frames=(\d+)\b")


def check(valid, message):
    if not valid:
        raise RuntimeError(message)


def run(*args, timeout=60):
    return subprocess.run(args, stdout=subprocess.PIPE, check=True, timeout=timeout).stdout


def check_bench_content(path):
    """Catch blank pictures and silent AAC even when all stream metadata agrees."""
    def sample(movie, *options):
        return run("ffmpeg", "-nostdin", "-v", "error", "-xerror", "-i", str(movie),
                   "-t", "3", *options, "-")

    def pictures(movie):
        return sample(movie, "-an", "-vf", "fps=2,scale=32:18:flags=area,format=gray", "-f", "rawvideo")

    reference, actual = pictures(CLIP), pictures(path)
    check(len(reference) == len(actual) == 6 * 32 * 18, "Incomplete picture samples")
    error = sum(abs(x - y) for x, y in zip(reference, actual)) / len(reference)
    check(error < 12, "Decoded pictures differ from the fixture")
    # Unsigned PCM uses 128 for silence. Exclude the encoder priming and tail.
    tone = sample(path, "-vn", "-ac", "1", "-ar", "8000", "-f", "u8")[800:-800]
    check(tone and sum(abs(x - 128) for x in tone) / len(tone) > 1, "Unexpected silence")
    return round(error, 2)


def verify(path, bench=True):
    """Decode both streams. Check the known fixture's duration and video shape separately."""
    path = Path(path).resolve(strict=True)
    streams = json.loads(run(
        "ffprobe", "-v", "error", "-count_frames", "-show_entries",
        "stream=codec_type,codec_name,nb_read_frames,width,height,duration",
        "-of", "json", str(path),
    ))["streams"]
    video = [s for s in streams if s["codec_type"] == "video"]
    audio = [s for s in streams if s["codec_type"] == "audio"]
    check(len(video) == 1 and video[0]["codec_name"] == "h264", "Expected one H.264 stream")
    check(len(audio) == 1 and audio[0]["codec_name"] == "aac", "Expected one AAC stream")
    v, a = video[0], audio[0]
    check(int(v["nb_read_frames"]) > 0 and int(a["nb_read_frames"]) > 0, "Empty stream")
    if bench:
        check((v["width"], v["height"], int(v["nb_read_frames"])) == (640, 360, 90),
              "Expected 90 original-size bench frames")
        check(all(abs(float(s["duration"]) - 3) <= 0.05 for s in [v, a]),
              "Unexpected bench duration")
    run("ffmpeg", "-nostdin", "-v", "error", "-xerror", "-i", str(path),
        "-map", "0:v:0", "-map", "0:a:0", "-f", "null", "-", timeout=180)
    result = {"video": v, "audio": a, "bytes": path.stat().st_size}
    if bench:
        result["mean_luma_error"] = check_bench_content(path)
    return result


def matching(root, label):
    return [n for n in root.iter("node")
            if label in (n.get("resource-id"), n.get("text"), n.get("content-desc"))]


def find(root, label):
    matches = matching(root, label)
    check(len(matches) <= 1, f"Ambiguous UI target {label}")
    return matches[0] if matches else None


def rect(node):
    match = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds", ""))
    check(match, "Invalid UI bounds")
    x, y, r, b = map(int, match.groups())
    check(x < r and y < b, "Empty UI bounds")
    return x, y, r, b


def package(root):
    packages = {n.get("package") for n in root.iter("node")} - {None, "", "com.android.systemui"}
    check(len(packages) == 1 and packages <= (PICKERS | {APP}), "Unexpected foreground app")
    return packages.pop()


def save_button(root, name):
    check(package(root) in PICKERS, "Expected DocumentsUI")
    fields = [n for n in root.iter("node") if n.get("class") == "android.widget.EditText"]
    check(len(fields) == 1 and fields[0].get("text") == name, "Unexpected output filename")
    # A drawer row or child folder named Downloads is not evidence of the active location.
    def at_downloads(node):
        if node.get("resource-id", "").split("/")[-1] in {"roots_list", "drawer_roots", "dir_list"}:
            return False
        if node.get("text") == "Downloads":
            return True
        return any(at_downloads(child) for child in node)
    check(at_downloads(root), "Choose local Downloads on the test device")
    buttons = [n for n in root.iter("node")
               if n.get("text", "").lower() == "save" and n.get("clickable") == "true"]
    check(len(buttons) == 1, "Expected a single Save button")
    return buttons[0]


def new_timing(before, lines):
    fresh = [TIMING.search(line) for line in lines if line not in before]
    matches = [m for m in fresh if m]
    check(len(matches) <= 1, "Multiple playback sessions observed")
    if matches:
        ms, frames = map(int, matches[0].groups())
        check(ms and frames, "No playback frames delivered")
        return {"playback_ms": ms, "frame_callbacks": frames,
                "callbacks_per_second": round(frames * 1000 / ms, 2)}


def wait_for(get, message, timeout=35):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        result = get()
        if result is not None:
            return result
        time.sleep(0.35)
    raise RuntimeError(message)


class Phone:
    def __init__(self, serial):
        sdk = Path(os.getenv("ANDROID_HOME", Path.home() / "Library/Android/sdk"))
        self.command = [shutil.which("adb") or str(sdk / "platform-tools/adb"), "-s", serial]
        self.xml = "/data/local/tmp/hearth-" + secrets.token_hex(8) + ".xml"

    def adb(self, *args):
        return run(*self.command, *args).decode().strip()

    def shell(self, *args):
        return self.adb("shell", shlex.join(args))

    def ui(self):
        # Use a private per-run path. Never reuse stale UI or print an unrelated screen.
        try:
            output = self.shell("uiautomator", "dump", self.xml)
            check(self.xml in output, "Android UI dump failed")
            tree = ET.fromstring(self.shell("cat", self.xml))
            package(tree)
            return tree
        finally:
            with suppress(subprocess.CalledProcessError):
                self.shell("unlink", self.xml)

    def screen(self, *labels):
        def ready():
            tree = self.ui()
            if package(tree) == APP and all(
                any(n.get("enabled") == "true" for n in matching(tree, label))
                for label in labels
            ):
                return tree
        return wait_for(ready, "Missing Hearth screen: " + ", ".join(labels))

    def tap(self, node, expected=APP):
        check(node is not None and node.get("package") == expected and node.get("enabled") == "true",
              "Missing, disabled or unexpected target")
        x, y, r, b = rect(node)
        self.shell("input", "tap", str((x + r) // 2), str((y + b) // 2))

    def import_bench(self, name):
        path = "/sdcard/Movies/" + name
        self.shell("test", "!", "-e", path)
        self.shell("mkdir", "-p", "/sdcard/Movies")
        self.adb("push", str(CLIP), path)
        self.shell("am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE",
                   "-d", "file://" + path)

        def lookup():
            rows = self.shell("content", "query", "--uri", "content://media/external/video/media",
                              "--projection", "_id", "--where", "_display_name='" + name + "'")
            ids = re.findall(r"\b_id=(\d+)\b", rows)
            check(len(ids) <= 1, "Ambiguous fixture in MediaStore")
            if ids:
                return "content://media/external/video/media/" + ids[0]

        uri = wait_for(lookup, "MediaStore did not index fixture")
        self.shell("am", "start", "-W", "-n", APP + "/.MainActivity",
                   "-a", "android.intent.action.VIEW", "-t", "video/mp4",
                   "--grant-read-uri-permission", "-d", uri)

    def play(self, name, bench):
        # On a cold import the audio lane can appear after the toolbar. Resolve the
        # button again once the layout settles instead of tapping stale coordinates.
        tree = self.screen("screen.craft.video", name, "Play")
        for _ in range(3):
            previous = rect(find(tree, "Play"))
            tree = self.screen("screen.craft.video", name, "Play")
            if rect(find(tree, "Play")) == previous:
                break
        else:
            raise RuntimeError("Playback controls did not settle")
        if bench:
            check(matching(tree, "0:00.00"), "Fixture must start at zero")
        pid = self.shell("pidof", APP)
        check(pid.isdigit(), "Expected a single Hearth process")

        def timing_lines():
            return self.adb("logcat", "--pid=" + pid, "-d", "-v", "epoch", "-s", "CraftTiming:D").splitlines()
        before = set(timing_lines())
        self.tap(find(tree, "Play"))
        return wait_for(lambda: new_timing(before, timing_lines()),
                        "No completed playback. Check debug logs and audio focus.", timeout=120)

    def export(self, name, folder):
        remote = "/sdcard/Download/" + name
        self.shell("test", "!", "-e", remote)
        tree = self.screen("screen.craft.video", name, "Play", "Export")
        self.tap(find(tree, "Export"))
        for _ in range(4):
            tree = self.screen("screen.craft.export")
            button = find(tree, "craft.export.submit")
            if button is None:
                button = find(tree, "Export file…")
            if button is not None:
                break
            x, y, r, b = rect(find(tree, "screen.craft.export"))
            middle = str((x + r) // 2)
            self.shell("input", "swipe", middle, str(y + (b - y) * 3 // 4),
                       middle, str(y + (b - y) // 3), "400")
        start = time.monotonic()
        self.tap(button)

        def picker():
            tree = self.ui()
            if package(tree) in PICKERS:
                return tree
        tree = wait_for(picker, "Save picker did not appear", timeout=120)
        until_picker = round(1000 * (time.monotonic() - start))
        button = save_button(tree, name)
        self.shell("test", "!", "-e", remote)
        self.tap(button, package(tree))
        # The success notice can be above the fold after scrolling to Submit.
        tree = self.screen("screen.craft.export")
        if not matching(tree, "Export saved"):
            x, y, r, b = rect(find(tree, "screen.craft.export"))
            middle = str((x + r) // 2)
            self.shell("input", "swipe", middle, str(y + (b - y) // 3),
                       middle, str(y + (b - y) * 4 // 5), "300")
            self.screen("Export saved")
        local = folder / "export.mp4"
        self.adb("pull", remote, str(local))
        return {"submit_to_picker_ms": until_picker, "file": str(local)}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", help="Explicit adb serial for the unlocked QA device")
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument("--bench", action="store_true", help="Import the bundled three-second fixture")
    group.add_argument("--project", help="Exact Home Continue name, e.g. Clock.mp4")
    group.add_argument("--verify", type=Path, help="Verify a saved original-size bench MP4 offline")
    parser.add_argument("--playback-only", action="store_true", help="Skip export and decoding")
    args = parser.parse_args()
    if not args.playback_only or args.verify:
        check(shutil.which("ffmpeg") and shutil.which("ffprobe"), "Install FFmpeg and ffprobe")
    if args.verify:
        print(json.dumps(verify(args.verify), indent=2))
        return
    if not args.serial or args.serial.startswith("-"):
        parser.error("An explicit --serial is required")
    if args.project is not None and not re.fullmatch(r"[A-Za-z0-9_-]{1,100}\.mp4", args.project):
        parser.error("Use a simple fixture name ending in .mp4")
    name = args.project or ("QA" + secrets.token_hex(5) + ".mp4")
    phone = Phone(args.serial)
    tree = phone.screen("home.new_video")
    if args.bench:
        phone.import_bench(name)
    else:
        card = find(tree, "home.continue")
        check(card is not None and find(card, name) is not None, "Fixture must be the Continue project")
        phone.tap(card)
    result = phone.play(name, args.bench)
    result["api"] = phone.shell("getprop", "ro.build.version.sdk")
    result["model"] = phone.shell("getprop", "ro.product.model")
    result["fixture"] = name
    if args.bench:
        result["source_frames"] = 90
    print(json.dumps(result), flush=True)
    if not args.playback_only:
        output = ROOT / "build/qa"
        output.mkdir(parents=True, exist_ok=True)
        folder = Path(tempfile.mkdtemp(prefix="video-", dir=output))
        result.update(phone.export(name, folder))
        result.update(verify(result["file"], args.bench))
        report = json.dumps(result, indent=2)
        (folder / "report.json").write_text(report + "\n")
        print(report)


if __name__ == "__main__":
    try:
        main()
    except (RuntimeError, OSError, subprocess.SubprocessError, ValueError, KeyError, ET.ParseError) as error:
        sys.exit(f"Smoke check failed: {error}")
