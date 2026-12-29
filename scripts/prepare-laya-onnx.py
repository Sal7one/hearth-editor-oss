#!/usr/bin/env python3
"""Export the pinned local Laya multilingual checkpoint and record artifact provenance.

Requires a populated checkout at the pinned commit and an already-provisioned Python environment.
Does not install dependencies or download model/code data. Run in a network-denied sandbox to
enforce offline execution; Hugging Face offline environment flags alone are not a firewall.
"""

from __future__ import annotations

import argparse
import datetime
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile


ROOT = Path(__file__).resolve().parent.parent
SOURCE_COMMIT = "970dc8c5f63d7b886a68409493f37d569424f933"
MODEL_REPOSITORY = "convaiinnovations/laya"
MODEL_REVISION = "55cf4c4ebb4ebe31b2550e8bdf3bd21b99753851"
INPUTS = {
    "model.safetensors": (643835514, "9d628fd971b700382ac6f65920a86f149777b2e748e0c955fb3b19695aa8f204"),
    "rl_agent_config.json": (472, "25061739243b617ad88d1219ba6f8a9c86c5881ca28df024fa2d9b3b2fcc30c6"),
    "encoder/config.json": (1938, "83f6916d13ef0f556ac461f28308dc2bffa7ebeadee8ec9e2db5812020ea5bb4"),
    "tokenizer/tokenizer.json": (34363188, "609d8f4c067cd3950f88594c5a802616cea245823836ef5848ee4fc40aab5b6f"),
    "tokenizer/tokenizer_config.json": (524, "6c6b2d8e3c84ce0e671c129cd6b374b235d6f9863042a5836358d00a89bbb5a1"),
}
REQUIRED_PACKAGES = ("torch", "transformers", "safetensors", "numpy", "onnx", "huggingface-hub", "tokenizers")


def digest(path: Path) -> str:
    value = hashlib.sha256()
    with path.open("rb") as stream:
        while chunk := stream.read(1024 * 1024):
            value.update(chunk)
    return value.hexdigest()


def regular_beneath(root: Path, relative: str) -> Path:
    path = root / relative
    # A symlink in any component could redirect reads outside the verified bundle.
    for parent in (path, *path.parents):
        if parent == root.parent:
            break
        if parent.is_symlink():
            raise ValueError(f"Symlink in input path: {relative}")
    if not path.is_file() or not path.resolve().is_relative_to(root.resolve()):
        raise ValueError(f"Missing or unsafe input: {relative}")
    return path


def checked_inputs(model: Path) -> list[dict]:
    result = []
    for name, (size, expected) in INPUTS.items():
        file = regular_beneath(model, name)
        if file.stat().st_size != size or digest(file) != expected:
            raise ValueError(f"Input size or SHA-256 mismatch: {name}")
        result.append({"path": name, "bytes": size, "sha256": expected})
    return result


def checked_source(source: Path) -> list[dict]:
    env = dict(os.environ, GIT_NO_LAZY_FETCH="1", GIT_TERMINAL_PROMPT="0")
    def git(*args: str) -> bytes:
        return subprocess.check_output(["git", "-C", str(source), *args], env=env)

    if git("rev-parse", "HEAD").decode().strip() != SOURCE_COMMIT:
        raise ValueError("Laya checkout is not at the pinned source commit")
    entries = git("ls-tree", "-rz", "--full-tree", "HEAD", "laya", "scripts/export_onnx.py")
    pinned = {}
    for entry in entries.split(b"\0"):
        if not entry:
            continue
        header, raw_path = entry.split(b"\t", 1)
        mode, kind, blob = header.decode().split(" ")
        name = raw_path.decode("utf-8")
        if kind != "blob" or mode not in ("100644", "100755"):
            raise ValueError(f"Unsupported source entry: {name}")
        pinned[name] = blob
    required = {"scripts/export_onnx.py", "laya/__init__.py", "laya/agent.py", "laya/common.py"}
    if not required.issubset(pinned):
        raise ValueError("Pinned source tree is incomplete")
    records = []
    for name, blob in sorted(pinned.items()):
        file = regular_beneath(source, name)
        actual = git("hash-object", "--", str(file)).decode().strip()
        if actual != blob:
            raise ValueError(f"Source differs from pinned Git blob: {name}")
        records.append({"path": name, "git_blob": blob, "sha256": digest(file)})
    # Avoid importing an injected untracked module even if it is ignored by the checkout.
    extra = {
        str(path.relative_to(source)) for path in (source / "laya").rglob("*.py")
        if str(path.relative_to(source)) not in pinned
    }
    if extra:
        raise ValueError(f"Unpinned Python files in Laya package: {sorted(extra)}")
    return records


def environment(python: Path, env: dict[str, str], lock: dict) -> dict:
    code = """import importlib.metadata as m, json, platform, re, sys
packages = {}
for distribution in m.distributions():
    name = re.sub(r'[-_.]+', '-', distribution.metadata['Name'].lower())
    if name in packages: raise RuntimeError('duplicate distribution ' + name)
    packages[name] = distribution.version
print(json.dumps({'python': sys.version, 'pythonVersion': platform.python_version(),
                  'executable': sys.executable, 'platform': platform.platform(), 'packages': packages}))
"""
    value = json.loads(subprocess.check_output([str(python), "-B", "-c", code], env=env))
    missing = [name for name in REQUIRED_PACKAGES if name not in value["packages"]]
    if missing:
        raise ValueError(f"Provision pinned conversion dependencies first: {', '.join(missing)}")
    if (lock.get("schemaVersion") != 1 or lock.get("pythonVersion") != value["pythonVersion"]
            or lock.get("packages") != value["packages"]):
        raise ValueError("Installed Python or package versions do not exactly match the environment lock")
    return value


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=Path, default=ROOT / "research/oss/ai_editors/NandhaKishorM--laya")
    parser.add_argument("--model", type=Path, default=ROOT / "research/oss/ai_editors/laya-multilingual-55cf4c4/multilingual")
    parser.add_argument("--python", type=Path, required=True, help="Already-provisioned Python interpreter")
    parser.add_argument("--environment-lock", type=Path, required=True,
                        help="JSON lock with schemaVersion, pythonVersion and exact installed packages")
    parser.add_argument("--output", type=Path, required=True, help="New artifact directory; never overwritten")
    args = parser.parse_args()
    source = args.source.absolute()
    model = args.model.absolute()
    python = args.python.absolute()
    lock_path = args.environment_lock.absolute()
    output = args.output.absolute()
    if not python.is_file():
        raise ValueError("Python interpreter is missing")
    if not lock_path.is_file() or lock_path.is_symlink():
        raise ValueError("A regular environment lock file is required")
    lock_bytes = lock_path.read_bytes()
    if len(lock_bytes) > 1024 * 1024:
        raise ValueError("Environment lock is too large")
    lock = json.loads(lock_bytes)
    if not isinstance(lock, dict):
        raise ValueError("Environment lock must be a JSON object")
    if output.exists() or output.is_symlink():
        raise ValueError("Output already exists; choose a new directory")
    if not output.parent.is_dir():
        raise ValueError("Output parent directory does not exist")
    if output.parent.resolve().is_relative_to(source.resolve()) or output.parent.resolve().is_relative_to(model.resolve()):
        raise ValueError("Output must be outside the source checkout and original model directory")
    original = checked_inputs(model)
    source_files = checked_source(source)

    # Staging and output share a filesystem. Original metadata never enters upstream's rewrite path.
    with tempfile.TemporaryDirectory(prefix=".hearth-laya-export-", dir=output.parent) as temporary:
        work = Path(temporary)
        staged_model = work / "model"
        staged_source = work / "source"
        artifact = work / "artifact"
        staged_model.mkdir()
        staged_source.mkdir()
        artifact.mkdir()
        for item in original:
            src = regular_beneath(model, item["path"])
            target = staged_model / item["path"]
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(src, target)
        checked_inputs(staged_model)  # Detect input replacement or corruption during copying.
        for item in source_files:
            src = regular_beneath(source, item["path"])
            target = staged_source / item["path"]
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(src, target)
            if digest(target) != item["sha256"]:
                raise ValueError(f"Pinned source changed during copying: {item['path']}")
        env = dict(os.environ)
        env.update({
            "PYTHONPATH": str(staged_source), "PYTHONNOUSERSITE": "1",
            "PYTHONDONTWRITEBYTECODE": "1", "PYTHONPYCACHEPREFIX": str(work / "pycache"),
            "PYTHONHASHSEED": "0", "LAYA_CPU_AMP": "", "TOKENIZERS_PARALLELISM": "false",
            "OMP_NUM_THREADS": "1", "MKL_NUM_THREADS": "1",
            "HF_HUB_OFFLINE": "1", "TRANSFORMERS_OFFLINE": "1", "HF_DATASETS_OFFLINE": "1",
            "HF_HUB_DISABLE_TELEMETRY": "1", "HF_HOME": str(work / "empty-hf-cache"),
        })
        versions = environment(python, env, lock)
        graph = artifact / "laya.onnx"
        launcher = ("import runpy,sys,torch; torch.manual_seed(0); "
                    "torch.use_deterministic_algorithms(True); sys.argv=sys.argv[1:]; "
                    "runpy.run_path(sys.argv[0],run_name='__main__')")
        command = [str(python), "-B", "-c", launcher, str(staged_source / "scripts/export_onnx.py"),
                   "--model", str(staged_model), "--output", str(graph)]
        subprocess.run(command, cwd=staged_source, env=env, check=True)
        if not graph.is_file() or graph.is_symlink() or graph.stat().st_size == 0:
            raise ValueError("Exporter did not produce a regular nonempty ONNX graph")
        # Preserve only explicit data artifacts; require review for any unexpected exporter output.
        files = []
        for file in sorted(artifact.iterdir()):
            if file.is_symlink() or not file.is_file() or not file.name.startswith("laya.onnx"):
                raise ValueError(f"Unexpected graph output: {file.name}")
            files.append({"path": file.name, "bytes": file.stat().st_size, "sha256": digest(file)})
        normalized = []
        for item in original:
            if item["path"] == "model.safetensors":
                continue
            src = regular_beneath(staged_model, item["path"])
            target = artifact / "model" / item["path"]
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(src, target)
            normalized.append({"path": "model/" + item["path"], "bytes": target.stat().st_size, "sha256": digest(target)})
        (artifact / "environment-lock.json").write_bytes(lock_bytes)
        manifest = {
            "schemaVersion": 1,
            "createdUtc": datetime.datetime.now(datetime.timezone.utc).isoformat(),
            "status": "unvalidated-conversion-no-inference-or-device-evidence",
            "source": {"repository": "https://github.com/NandhaKishorM/laya", "commit": SOURCE_COMMIT, "files": source_files},
            "checkpoint": {"repository": MODEL_REPOSITORY, "revision": MODEL_REVISION,
                           "subfolder": "multilingual", "inputs": original},
            "conversion": {"exporter": "scripts/export_onnx.py", "requestedOpset": 18,
                           "arguments": ["--model", "<verified-local-copy>", "--output", "laya.onnx"],
                           "torchSeed": 0, "deterministicAlgorithmsRequested": True,
                           "pythonEnvironment": versions,
                           "environmentLockSha256": hashlib.sha256(lock_bytes).hexdigest(),
                           "interpreterSha256": digest(python.resolve()), "offlineFlagsSet": True,
                           "networkIsolationVerified": False},
            "graphFiles": files,
            "normalizedModelData": normalized,
            "parityValidated": False,
        }
        (artifact / "manifest.json").write_text(json.dumps(manifest, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
        # mkdir and hard links never replace an existing path. Publish the manifest last: a
        # directory without it is an incomplete conversion, not an installable bundle. On failure
        # leave the new partial directory in place for inspection rather than deleting user data.
        output.mkdir(mode=0o700)
        for directory in sorted(path for path in artifact.rglob("*") if path.is_dir()):
            (output / directory.relative_to(artifact)).mkdir(mode=0o700)
        for file in sorted(path for path in artifact.rglob("*") if path.is_file() and path.name != "manifest.json"):
            os.link(file, output / file.relative_to(artifact), follow_symlinks=False)
        os.link(artifact / "manifest.json", output / "manifest.json", follow_symlinks=False)
    print(f"Wrote unvalidated Laya conversion to {output}")


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, subprocess.SubprocessError) as failure:
        print(f"Laya conversion refused: {failure}", file=sys.stderr)
        raise SystemExit(1)
