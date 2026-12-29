"""Run real native host embeddings through the exact Android Java bridge, offline.

Runtime fetching is explicit (--download-runtime), pinned and separate from inference.
The JVM SDK contains native code from Google's official Maven distribution, never from a model.
"""
from __future__ import annotations

import argparse
import os
from pathlib import Path
import subprocess
import urllib.request

from download import manifest, sha256, verify

ROOT = Path(__file__).resolve().parents[2]
RUNTIME_DIR = ROOT / 'build/local-decision'
MODEL_ID = 'litert-community/embeddinggemma-2-text-vision-440m-litert-lm'
ARTIFACTS = (
    ('litertlm-jvm-0.19.1.jar', 134242100,
     'e0ec77de3a2c570af13045d0d514ecea5f5d22463647b1c52584934e16687bbe',
     'https://dl.google.com/dl/android/maven2/com/google/ai/edge/litertlm/litertlm-jvm/0.19.1/litertlm-jvm-0.19.1.jar'),
    ('kotlin-stdlib-2.2.0.jar', 1750373,
     '65d12d85a3b865c160db9147851712a64b10dadd68b22eea22a95bf8a8670dca',
     'https://repo.maven.apache.org/maven2/org/jetbrains/kotlin/kotlin-stdlib/2.2.0/kotlin-stdlib-2.2.0.jar'),
    ('kotlinx-coroutines-core-jvm-1.10.2.jar', 1479317,
     '5ca175b38df331fd64155b35cd8cae1251fa9ee369709b36d42e0a288ccce3fd',
     'https://repo.maven.apache.org/maven2/org/jetbrains/kotlinx/kotlinx-coroutines-core-jvm/1.10.2/kotlinx-coroutines-core-jvm-1.10.2.jar'),
    ('gson-2.14.0.jar', 313604,
     '2cbd119bf1961c28788310963dc80ba65f58cdeec1dd139c8bdb1240faa2c36f',
     'https://repo.maven.apache.org/maven2/com/google/code/gson/gson/2.14.0/gson-2.14.0.jar'),
)


def runtime_artifact(entry: tuple, allow_download: bool) -> Path:
    name, size, digest, url = entry
    possibilities = [RUNTIME_DIR / name]
    possibilities.extend((Path.home() / '.gradle/caches/modules-2/files-2.1').rglob(name))
    for file in possibilities:
        if file.is_file() and not file.is_symlink() and file.stat().st_size == size and sha256(file) == digest:
            return file
    if not allow_download:
        raise ValueError(f'Missing verified runtime {name}; install Gradle dependencies or pass --download-runtime explicitly')
    RUNTIME_DIR.mkdir(parents=True, exist_ok=True)
    file = RUNTIME_DIR / name
    temporary = RUNTIME_DIR / (name + '.partial')
    if file.is_symlink() or temporary.is_symlink():
        raise ValueError('Linked runtime path refused')
    try:
        print('Fetching official pinned runtime:', name, flush=True)
        request = urllib.request.Request(url, headers={'User-Agent': 'HearthEditorLocalModels/1.0'})
        count = 0
        with urllib.request.urlopen(request, timeout=30) as response, temporary.open('wb') as output:
            while block := response.read(1024 * 1024):
                count += len(block)
                if count > size:
                    raise ValueError('Runtime exceeds pinned length')
                output.write(block)
            output.flush()
            os.fsync(output.fileno())
        if count != size or sha256(temporary) != digest:
            raise ValueError('Official runtime failed integrity check')
        os.replace(temporary, file)
        return file
    finally:
        temporary.unlink(missing_ok=True)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--download-runtime', action='store_true')
    parser.add_argument('--image', type=Path, default=ROOT / 'app/src/main/assets/engine-bench/still.jpg')
    parser.add_argument('--java', default='java')
    parser.add_argument('--javac', default='javac')
    args = parser.parse_args()
    model = manifest(MODEL_ID)
    folder = ROOT / 'build/models/local-decision' / model['directory']
    verify(folder, model)
    artifacts = [runtime_artifact(item, args.download_runtime) for item in ARTIFACTS]
    classes = RUNTIME_DIR / 'java-classes'
    classes.mkdir(parents=True, exist_ok=True)
    bridge = ROOT / 'core-ai-models/src/main/java/dev/hearth/core/ai/models/LiteRtEmbeddingSession.java'
    smoke = ROOT / 'tools/local-decision/EmbeddingSmoke.java'
    subprocess.run([args.javac, '--release', '17', '-d', str(classes), str(bridge),
                    str(bridge.with_name('EmbeddingEditPrompt.java')), str(smoke)], check=True)
    classpath = os.pathsep.join(map(str, [classes, *artifacts]))
    subprocess.run([args.java, '-cp', classpath, 'EmbeddingSmoke',
                    str(folder / 'embeddinggemma-2-text-vision-440m.litertlm'),
                    str(RUNTIME_DIR / 'litert-cache'), str(args.image)], check=True)


if __name__ == '__main__':
    main()
