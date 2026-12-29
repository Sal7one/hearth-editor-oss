#!/usr/bin/env python3
"""List Kotlin code that touches pixels, samples or media streams itself.

Hearth's rule is that photo and video editing runs in the Rust Craft engines and Kotlin is
UI and glue. This script cannot prove that a feature runs in Rust; it finds the places where
Kotlin has the means to do the work itself, so each one is either a known display or transport
step listed in docs/proof/kotlin-editing-allowlist.tsv, or a finding.

    python3 scripts/kotlin-editing-audit.py            # summary, exit 1 when there are findings
    python3 scripts/kotlin-editing-audit.py --all      # also print the allowed hits
    python3 scripts/kotlin-editing-audit.py --tsv      # findings as path<TAB>line<TAB>api

It reads source text only. It runs no build and no test.
"""
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
ALLOWLIST = ROOT / "docs" / "proof" / "kotlin-editing-allowlist.tsv"

# What each pattern means if Kotlin uses it on the way to an edited result.
APIS = [
    (r"\bColorMatrix(ColorFilter)?\b", "colour maths on pixels"),
    (r"\bRenderScript\b|\bScriptIntrinsic\w+", "RenderScript image processing"),
    (r"\bRenderEffect\b", "GPU image effect"),
    (r"\.(get|set)Pixels?\(", "reads or writes pixel values"),
    (r"\bcopyPixels(To|From)Buffer\(", "copies raw pixel buffers"),
    (r"\bBitmap\.createScaledBitmap\(|\bBitmap\.createBitmap\(", "creates or transforms a bitmap"),
    # Compose's on-screen Canvas(Modifier…) composable is drawing UI, not a bitmap.
    (r"\bCanvas\(\s*(?!Modifier|modifier)\w+", "draws onto a bitmap"),
    (r"\bPorterDuff\w*\b|\bBlendMode\b", "blends pixels"),
    (r"\bMediaCodec\b", "decodes or encodes media"),
    (r"\bMediaMuxer\b", "writes a media container"),
    (r"\bMediaExtractor\b", "reads media samples"),
    (r"\bMediaMetadataRetriever\b", "decodes video frames"),
    (r"\bAudioRecord\b", "captures audio samples"),
    (r"\bandroid\.media\.effect\b", "platform media effects"),
    (r"\bImageDecoder\b|\bBitmapFactory\.decode\w+\(", "decodes an image in Kotlin"),
    (r"\bhearth_media_run\b|\bMediaEditKit\b|\bPhotoNative\b|\bHearthPhoto\w*Native\b", "calls the old non-Craft native engine"),
]
SKIP_PARTS = {"build", "test", "androidTest", "commonTest", "jvmTest", "third_party", "research", "reference", "generated"}


def load_allowlist():
    """Rows: path prefix, api description, reason. '#' starts a comment."""
    rows = []
    if ALLOWLIST.exists():
        for line in ALLOWLIST.read_text(encoding="utf-8").splitlines():
            if not line.strip() or line.startswith("#"):
                continue
            parts = line.split("\t")
            if len(parts) >= 3:
                rows.append((parts[0].strip(), parts[1].strip(), parts[2].strip()))
    return rows


def main():
    show_all = "--all" in sys.argv
    tsv = "--tsv" in sys.argv
    allow = load_allowlist()
    compiled = [(re.compile(pattern), meaning) for pattern, meaning in APIS]
    findings, allowed = [], []
    for path in sorted(ROOT.rglob("*.kt")):
        relative = path.relative_to(ROOT)
        if SKIP_PARTS.intersection(relative.parts) or relative.parts[0].startswith("."):
            continue
        try:
            lines = path.read_text(encoding="utf-8").splitlines()
        except (OSError, UnicodeDecodeError):
            continue
        for number, line in enumerate(lines, 1):
            code = line.split("//", 1)[0]
            if code.lstrip().startswith(("import ", "*", "/*")):
                continue
            for pattern, meaning in compiled:
                if not pattern.search(code):
                    continue
                reason = next((r for prefix, api, r in allow if str(relative).startswith(prefix) and api in (meaning, "*")), None)
                (allowed if reason else findings).append((str(relative), number, meaning, reason, code.strip()[:110]))
    if tsv:
        for path, number, meaning, _, _ in findings:
            print(f"{path}\t{number}\t{meaning}")
        return 1 if findings else 0
    by_file = {}
    for path, number, meaning, _, code in findings:
        by_file.setdefault(path, []).append((number, meaning, code))
    print(f"Kotlin that can touch pixels, samples or media itself: {len(findings)} places in {len(by_file)} files "
          f"({len(allowed)} more are on the allowlist).")
    for path, hits in sorted(by_file.items(), key=lambda item: -len(item[1])):
        kinds = sorted({meaning for _, meaning, _ in hits})
        print(f"\n{path}  ·  {len(hits)} places  ·  {'; '.join(kinds)}")
        for number, meaning, code in hits[:6]:
            print(f"    {number}: {code}")
        if len(hits) > 6:
            print(f"    … {len(hits) - 6} more")
    if show_all and allowed:
        print("\nAllowed:")
        for path, number, meaning, reason, _ in allowed:
            print(f"    {path}:{number}  {meaning}  ({reason})")
    return 1 if findings else 0


if __name__ == "__main__":
    sys.exit(main())
