"""Download pinned model DATA with resumable, length and SHA-256 verified publication."""
from __future__ import annotations
import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import time
import urllib.request

HERE = Path(__file__).resolve().parent


def manifest(model_id: str) -> dict:
    for model in json.loads((HERE / 'models.json').read_text())['models']:
        if model['id'] == model_id:
            return model
    raise ValueError('model ID is not in the reviewed manifest')


def sha256(path: Path) -> str:
    h = hashlib.sha256()
    with path.open('rb') as source:
        for block in iter(lambda: source.read(4 * 1024 * 1024), b''):
            h.update(block)
    return h.hexdigest()


def verify(folder: Path, model: dict) -> None:
    for entry in model['files']:
        path = folder / entry['path']
        if path.is_symlink() or not path.is_file() or path.stat().st_size != entry['bytes']:
            raise ValueError('missing, linked or wrong-size model file: ' + entry['path'])
        if sha256(path) != entry['sha256']:
            raise ValueError('model hash mismatch: ' + entry['path'])


def download(root: Path, model: dict) -> Path:
    folder = root / model['directory']
    folder.mkdir(parents=True, exist_ok=True)
    missing = sum(item['bytes'] for item in model['files'] if not (folder / item['path']).is_file())
    if shutil.disk_usage(folder).free < missing + 512 * 1024 * 1024:
        raise ValueError('insufficient space for verified model staging')
    for entry in model['files']:
        target = folder / entry['path']
        target.parent.mkdir(parents=True, exist_ok=True)
        if target.is_symlink():
            raise ValueError('refusing symbolic link')
        if target.is_file() and target.stat().st_size == entry['bytes'] and sha256(target) == entry['sha256']:
            print('Verified existing', entry['path'], flush=True)
            continue
        partial = target.with_name(target.name + '.part')
        if partial.is_symlink():
            raise ValueError('refusing linked staging file')
        for attempt in range(4):
            offset = partial.stat().st_size if partial.is_file() else 0
            if offset > entry['bytes']:
                partial.unlink()
                offset = 0
            headers = {'User-Agent': 'HearthEditorLocalModels/1.0'}
            if offset:
                headers['Range'] = f'bytes={offset}-'
            url = f"https://huggingface.co/{model['id']}/resolve/{model['revision']}/{entry['path']}"
            try:
                if offset != entry['bytes']:
                    with urllib.request.urlopen(urllib.request.Request(url, headers=headers), timeout=45) as response:
                        if offset and response.status != 206:
                            offset = 0
                        with partial.open('ab' if offset else 'wb') as output:
                            last = time.monotonic()
                            while block := response.read(1024 * 1024):
                                output.write(block)
                                offset += len(block)
                                if offset > entry['bytes']:
                                    raise ValueError('download exceeds declared size')
                                if time.monotonic() - last > 15:
                                    print(entry['path'], f'{offset / entry["bytes"]:.0%}', flush=True)
                                    last = time.monotonic()
                            output.flush()
                            os.fsync(output.fileno())
                if partial.stat().st_size != entry['bytes'] or sha256(partial) != entry['sha256']:
                    partial.unlink(missing_ok=True)
                    raise ValueError('download length or SHA-256 mismatch')
                partial.replace(target)
                print('Published verified', entry['path'], entry['bytes'], flush=True)
                break
            except Exception:
                if attempt == 3:
                    raise
                print('Resuming', entry['path'], 'attempt', attempt + 2, flush=True)
    verify(folder, model)
    return folder


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--model', required=True)
    parser.add_argument('--root', type=Path, default=HERE.parents[1] / 'build/models/local-decision')
    args = parser.parse_args()
    print(download(args.root, manifest(args.model)))
