"""Run reviewed, pinned local models. Emit a review suggestion; never execute edits."""
from __future__ import annotations

import argparse
import contextlib
import json
import math
import os
from pathlib import Path
import socket
import sys
import time

from download import manifest, sha256, verify
from protocol import Request, result

D1 = 'LiquidAI/d1-omni-600M'
GEMMA = 'google/embeddinggemma-2'


@contextlib.contextmanager
def deny_network():
    """A missing tokenizer/encoder dependency must fail, not contact a provider."""
    def denied(*args, **kwargs):
        raise RuntimeError('network is disabled during model inference')
    connect, connect_ex, create = socket.socket.connect, socket.socket.connect_ex, socket.create_connection
    socket.socket.connect = socket.socket.connect_ex = socket.create_connection = denied
    try:
        yield
    finally:
        socket.socket.connect, socket.socket.connect_ex, socket.create_connection = connect, connect_ex, create


def image_input(request: Request):
    if request.image_path is None:
        return None, None
    from PIL import Image, ImageOps
    path = request.image_path
    if path.stat().st_size > 4 * 1024 * 1024:
        raise ValueError('image preview exceeds 4 MiB')
    Image.MAX_IMAGE_PIXELS = 1024 * 1024
    with Image.open(path) as source:
        if source.format not in {'PNG', 'JPEG', 'WEBP'} or source.width * source.height > 1024 * 1024:
            raise ValueError('use one bounded PNG/JPEG/WebP preview up to 1 MP')
        if max(source.size) > 1024 or getattr(source, 'n_frames', 1) != 1:
            raise ValueError('preview longest edge must be <=1024 pixels; animated images refused')
        source.load()
        image = ImageOps.exif_transpose(source).convert('RGB')
    return image, sha256(path)


def d1_scores(model, request: Request, image):
    # Check upstream packing budgets; upstream silently truncates each component by default.
    from importlib import import_module
    prompt = import_module(model.__module__.rsplit('.', 1)[0] + '.prompt')
    question = prompt.Question('choice',
        'Choose the complete editing plan requested. Keep current for unsupported or ambiguous requests.',
        dict(request.candidates))
    tokenizer = model.tokenizer
    max_length = 896 if image is not None else 2048  # bounded Hearth profile, not advertised 16K
    budget = max(96, min(len(request.candidates) * 24 + 32, max_length // 2))
    per = max(2, (budget - 3 * len(request.candidates)) // len(request.candidates))
    enc = lambda value: tokenizer(prompt.escape(value), add_special_tokens=False)['input_ids']
    if len(enc(question.instructions)) + 1 > max(16, budget):
        raise ValueError('question would be truncated')
    for option in prompt.render_options(question):
        if len(enc(' ' + option)) > per:
            raise ValueError('candidate description exceeds D1 packing budget; shorten its wording')
    state = request.state()
    ids, _ = prompt.encode(tokenizer, state, question, max_length)
    # The state must fit in full. Check expected token count before the upstream encoder slices it.
    question_tokens = 2 + len(enc(question.instructions)) + sum(3 + len(enc(' ' + o)) for o in prompt.render_options(question))
    if 2 + len(enc(prompt.serialize(state))) + question_tokens > max_length:
        raise ValueError('state exceeds D1 profile; narrow the context instead of truncating')
    model.config.max_length = 4096
    if image is None:
        model.config.max_length = max_length
    output = model.system_one(state, {'editing_plan': question}, images=[image] if image is not None else None)
    return output['answers']['editing_plan']['probabilities'], output['usage']


def gemma_scores(model, request: Request, image):
    # Shared classification prefix, 768 dimensions, L2 normalization; no softmax pretending to be confidence.
    query = 'task: classification | query: ' + request.instruction.strip()
    if request.context:
        query += '\nEditor context: ' + json.dumps(request.context, ensure_ascii=False, sort_keys=True)
    inputs = ([{'text': query + ' <|image|>', 'image': [image]}] if image is not None else [query])
    inputs += ['task: classification | query: ' + description for _, description in request.candidates]
    for value in inputs:
        text = value if isinstance(value, str) else value['text']
        if len(model.tokenizer(text, add_special_tokens=False)['input_ids']) > 1024:
            raise ValueError('text exceeds Gemma2 bounded profile; narrow the context')
    vectors = model.encode(inputs, batch_size=1, normalize_embeddings=True, convert_to_numpy=True)
    if vectors.shape != (len(inputs), 768) or not all(math.isfinite(float(x)) for x in vectors.flat):
        raise ValueError('invalid embedding shape or nonfinite vector')
    scores = vectors[1:] @ vectors[0]
    return dict(zip((candidate[0] for candidate in request.candidates), map(float, scores))), {'inputCount': len(inputs), 'dimensions': 768}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--backend', choices=['d1', 'embeddinggemma2'], required=True)
    parser.add_argument('--request', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--model-dir', type=Path)
    parser.add_argument('--threads', type=int, default=4)
    args = parser.parse_args()
    if not 1 <= args.threads <= 8:
        raise ValueError('1 to 8 CPU threads required')
    request = Request.read(args.request)
    model_id = D1 if args.backend == 'd1' else GEMMA
    pin = manifest(model_id)
    folder = args.model_dir or Path(__file__).resolve().parents[2] / 'build/models/local-decision' / pin['directory']
    verify(folder, pin)  # Includes every reviewed executable Python source before trust_remote_code.
    os.environ.update(HF_HUB_OFFLINE='1', TRANSFORMERS_OFFLINE='1', HF_HUB_DISABLE_TELEMETRY='1',
                      TOKENIZERS_PARALLELISM='false')
    image, image_sha = image_input(request)
    with deny_network():
        import torch
        torch.set_num_threads(args.threads)
        load_start = time.perf_counter()
        if args.backend == 'd1':
            from transformers import AutoModel
            model = AutoModel.from_pretrained(folder, trust_remote_code=True, local_files_only=True,
                                               dtype=torch.float32).to('cpu').eval()
        else:
            from sentence_transformers import SentenceTransformer
            model = SentenceTransformer(str(folder), local_files_only=True, device='cpu',
                config_kwargs={'audio_config': None}, model_kwargs={'dtype': torch.float32})
        load_ms = (time.perf_counter() - load_start) * 1000
        started = time.perf_counter()
        with torch.inference_mode():
            scores, usage = d1_scores(model, request, image) if args.backend == 'd1' else gemma_scores(model, request, image)
        elapsed = (time.perf_counter() - started) * 1000
    weights = next(file for file in pin['files'] if file['path'] == 'model.safetensors')
    backend = {'modelId': model_id, 'revision': pin['revision'], 'weightsSha256': weights['sha256'],
               'runtime': 'pytorch-host', 'device': 'cpu'}
    output = result(request, scores, backend, 'probability' if args.backend == 'd1' else 'cosine_similarity',
                    elapsed, 0.60 if args.backend == 'd1' else 0.25, 0.15 if args.backend == 'd1' else 0.04, image_sha)
    measurement = {**output, 'hostMeasurement': {'coldLoadMs': load_ms, 'threads': args.threads, 'usage': usage,
                                 'networkDuringInference': 'blocked', 'deviceEvidence': False}}
    contract_keys = {'schemaVersion', 'requestId', 'projectId', 'baseRevision', 'backend', 'scoreKind',
                     'ranked', 'selectedCandidateId', 'abstentionReason', 'elapsedMs'}
    output = {key: value for key, value in output.items() if key in contract_keys}
    output['elapsedMs'] = round(elapsed)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    staging = args.output.with_name(args.output.name + '.partial')
    with staging.open('w', encoding='utf-8') as target:
        json.dump(output, target, ensure_ascii=False, indent=2, allow_nan=False)
        target.write('\n')
        target.flush()
        os.fsync(target.fileno())
    staging.replace(args.output)
    args.output.with_suffix('.measurement.json').write_text(json.dumps(measurement, ensure_ascii=False, indent=2, allow_nan=False) + '\n')
    print(json.dumps(output, ensure_ascii=False, indent=2))


if __name__ == '__main__':
    try:
        main()
    except Exception as exc:
        print(type(exc).__name__ + ': ' + str(exc), file=sys.stderr)
        sys.exit(1)
