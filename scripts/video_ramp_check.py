#!/usr/bin/env python3
"""Check a 75% slow-to-fast export of the complete FilmCraft smoke fixture."""
import argparse
import json
from pathlib import Path

from video_smoke import CLIP, check, run, verify


def decode(movie, *options):
    return run("ffmpeg", "-nostdin", "-v", "error", "-xerror", "-i", str(movie), *options, "-")


def frames(movie):
    raw = decode(movie, "-an", "-vf", "scale=64:36:flags=area,format=gray", "-f", "rawvideo")
    size = 64 * 36
    check(len(raw) == 90 * size, "Expected 90 decoded frames")
    return [raw[i:i + size] for i in range(0, len(raw), size)]


def nearest(reference, sample):
    def distance(index):
        return sum(abs(x - y) for x, y in zip(reference[index], sample))
    index = min(range(len(reference)), key=distance)
    return index, round(distance(index) / len(sample), 2)


def check_ramp(path):
    info = verify(path, bench=False)
    for kind in ("video", "audio"):
        check(abs(float(info[kind]["duration"]) - 3) < 0.05, "Changed " + kind + " duration")
    reference, actual = frames(CLIP), frames(path)
    matches = []
    for index in range(0, 90, 9):
        # Independent integral of .25 + 1.5 * smoothstep(t), in source frames.
        t = index / 90
        expected = 90 * (0.25 * t + 1.5 * t ** 3 - 0.75 * t ** 4)
        source, error = nearest(reference, actual[index])
        matches.append([index, round(expected, 2), source, error])
    check(all(abs(estimate - source) <= 2 and error < 12 for _, estimate, source, error in matches),
          f"Video does not follow the speed curve: {matches}")

    # The linked fixture is a 440 Hz tone. Check each 200 ms interval away from priming and tail.
    pcm = decode(path, "-vn", "-ac", "1", "-ar", "8000", "-f", "u8")
    pitches = []
    for start in (1200, 4400, 7800, 11200, 14500, 17800, 21000):
        chunk = pcm[start:start + 1600]
        check(len(chunk) == 1600 and sum(abs(x - 128) for x in chunk) > 1600, "Missing or silent audio")
        pitches.append(5 * sum(a < 128 <= b for a, b in zip(chunk, chunk[1:])))
    check(pitches[0] < 180 and pitches[-1] > 690 and pitches == sorted(pitches),
          f"Expected a rising pitch across linked audio: {pitches}")
    return dict(info, output_expected_source_error=matches, pitch_hz=pitches)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("export", type=Path)
    print(json.dumps(check_ramp(parser.parse_args().export), indent=2))
