#!/usr/bin/env python3
"""Check the Git index, including forced additions, without inspecting private local files."""
import hashlib
import json
from pathlib import Path
import re
import subprocess

ROOT = Path(__file__).resolve().parents[1]
WRAPPER = "81a82aaea5abcc8ff68b3dfcb58b3c3c429378efd98e7433460610fecd7ae45f"
WRAPPERS = {"gradle/wrapper/gradle-wrapper.jar", "bindings/kmp/gradle/wrapper/gradle-wrapper.jar"}
BLOCK = re.compile(
    r"(^|/)(?:build|target|\.gradle|\.idea|\.kotlin|\.cxx|captures|screenshots|"
    r"docs/(?:evidence|releases|handover)|init_design|reference)(?:/|$)"
    r"|(^|/)(?:\.env(?:\..*)?|google-services\.json|local\.properties|"
    r"[^/]*(?:signing|keystore|secrets)\.properties|id_(?:rsa|ed25519))$"
    r"|\.(?:aab|apk|apks|so|dylib|p12|pfx|pem|jks|key|keystore|hprof|log|"
    r"logcat|hearthproj|gguf|safetensors|onnx|zip|tar|gz|7z)$", re.IGNORECASE)
BINARY = re.compile(r"(?:app/src/main/assets/(?:brag/daybreak\.wav|engine-bench/(?:clip\.mp4|still\.jpg)|"
                    r"fonts/[^/]+\.ttf)|core-ui/(?:font-sources|src/commonMain/composeResources/font)/[^/]+\.ttf|"
                    r"docs/images/(?:photocraft|filmcraft|timeline-chat|home|agentic|agent-review|svg-creator)\.png|"
                    r"tests/fixtures/(?:chart|portrait|landscape)\.png)")


def git(*args):
    return subprocess.check_output(["git", *args], cwd=ROOT)


def main():
    index = {}
    for row in git("ls-files", "--stage", "-z").split(b"\0"):
        if row:
            fields, name = row.decode().split("\t", 1)
            mode, oid, stage = fields.split()
            if stage != "0":
                raise SystemExit("Resolve Git conflicts before running the inventory check")
            index[name] = (mode, oid)
    problems = []
    pins = {s["path"]: ("160000", s["revision"]) for s in
            json.loads(git("show", ":backends/craft/sources.lock.json"))["sources"]}
    if pins != {k: v for k, v in index.items() if v[0] == "160000"}:
        problems.append("Craft submodules differ from the source lock")
    for name in WRAPPERS:
        if name not in index or hashlib.sha256(git("show", ":" + name)).hexdigest() != WRAPPER:
            problems.append("Unexpected Gradle wrapper checksum in " + name)
    # Batch reads keep the scan fast even on a checkout with many small files.
    files = [(name, oid) for name, (mode, oid) in index.items() if mode != "160000"]
    data = subprocess.check_output(["git", "cat-file", "--batch"], cwd=ROOT,
                                   input="".join(oid + "\n" for _, oid in files).encode())
    offset = 0
    for name, oid in files:
        end = data.index(b"\n", offset)
        size = int(data[offset:end].split()[2])
        content = data[end + 1:end + 1 + size]
        offset = end + 2 + size
        if BLOCK.search(name) and Path(name).name != ".env.example":
            problems.append("Local or private material in " + name)
        if index[name][0] not in ("100644", "100755"):
            problems.append("Unexpected file type in " + name)
        if b"\0" in content and name not in WRAPPERS and not BINARY.fullmatch(name):
            problems.append("Review this binary and update the inventory before adding " + name)
    if problems:
        raise SystemExit("\n".join(problems))
    print(f"Verified {len(files)} indexed files, {len(pins)} engine pins and {len(WRAPPERS)} wrappers")


if __name__ == "__main__":
    main()
