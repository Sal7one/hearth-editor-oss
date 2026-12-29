# Pinned local editing-model reference

These scripts run **real offline host inference**, outside the APK. Model files,
Python environments and downloads live under ignored `build/`. The Android
EmbeddingGemma 2 consumer is [core-ai-models](../../core-ai-models/README.md).
Nothing here runs editor commands or exports media. A result is an untrusted
review suggestion; the app revalidates candidates, project revision and capability.

## Setup and download

Use an isolated Python 3.12 environment; do not install into a global interpreter:

```sh
uv venv --python 3.12 build/local-decision/venv
uv pip install --python build/local-decision/venv/bin/python -r tools/local-decision/requirements.txt
python3 tools/local-decision/download.py --model LiquidAI/d1-omni-600M
python3 tools/local-decision/download.py --model google/embeddinggemma-2
python3 tools/local-decision/download.py --model litert-community/embeddinggemma-2-text-vision-440m-litert-lm
```

`models.json` pins repositories, immutable revisions, sizes and SHA-256 for
weights, tokenizers, config and reviewed Python source. The downloader resumes
partial downloads, hashes all files and publishes only complete verified data.
Weights occupy about 4.3 GB in total for both reference models plus the Android
text/vision conversion. No token or login is needed for these pinned ungated files.
D1 uses LFM Open License 1.0; Gemma2 and its listed conversion declare Apache-2.0.
Preserve their license/card metadata when redistributing artifacts.

## Request and result

Export the app's `DecisionRequest` JSON with 2–20 IDs, including `keep_current`.
The host CLI accepts the same fields; optional `imagePath` names an explicit
local preview, never a URL. Images must be PNG/JPEG/WebP, <=4 MiB, <=1 MP and
<=1,024 pixels per edge. The app owns the actual candidate geometry/commands.

```json
{
  "schemaVersion": 1,
  "requestId": "request-1",
  "projectId": "photo-1",
  "baseRevision": "revision-1",
  "instruction": "Make this photo black and white and keep the left half.",
  "context": {"kind": "photo", "width": 600, "height": 400},
  "candidates": [
    {"id": "keep_current", "description": "Keep unchanged; clarify unsupported request"},
    {"id": "bw_left_half", "description": "Black and white; crop left half"},
    {"id": "bw_right_half", "description": "Black and white; crop right half"}
  ]
}
```

```sh
build/local-decision/venv/bin/python tools/local-decision/selector.py \
  --backend d1 --request /path/to/request.json --output /path/to/result.json
build/local-decision/venv/bin/python tools/local-decision/selector.py \
  --backend embeddinggemma2 --request /path/to/request.json --output /path/to/result.json
python3 -m unittest discover -s tools/local-decision -p 'test_*.py' -v
```

`result.json` matches `core-automation/DecisionResult` exactly, with integer
`elapsedMs`. Runtime provenance is `pytorch-host`, not phone-local. Additional
hashes, timing, usage, experimental policy and network-denied evidence are
written separately to `result.measurement.json`. Never erase host provenance to
import a result as though it came from Android.

The inference CLI verifies every manifest file before loading. D1's five custom
Python modules were read and hashed before enabling its local code. It loads
only this verified directory and sets `local_files_only`, offline Hub flags and
a socket-connect denial during inference. No model-code download is permitted
by the inference path. D1 packing rejects descriptions/context that would be
silently truncated by the upstream formatter.

D1 returns choice probabilities. EmbeddingGemma2 returns normalized-vector
cosine rankings, **not probabilities**. Neither score is domain-calibrated.
The conservative score/margin policy can abstain; it never applies a result.
A complete instruction must match one complete, app-owned legal plan. A model
cannot turn a random string into a JNI function, shell command or new timestamp.

## Measured limitation

Both models understood one explicit **left-half + black-and-white** text example.
On a synthetic red-left/blue-right image, D1 confidently chose the wrong half
when asked to keep the red side; Gemma2 also ranked the wrong side first but
abstained because the margin was tiny. These failures are preserved in
the dated research/measurement report.
They are why crop geometry remains visibly reviewable and manually selectable.
No phone inference, quality benchmark, audio/video understanding, sustained
memory/thermal test or D1 Android runtime is claimed by these scripts.

## Reproduce the native LiteRT host bridge

This smoke uses the same `LiteRtEmbeddingSession.java` shipped by the Android
module, with Google's official **0.19.1 JVM** native distribution. All SDK and
runtime jars are SHA-256 pinned in `litert_smoke.py`. Use JDK 21 or newer and the mobile
model downloaded above:

```sh
python3 tools/local-decision/litert_smoke.py
```

It reuses verified jars already in `build/local-decision` or Gradle's cache.
If they are missing, explicit `--download-runtime` permits fetching only these
pinned Google/Maven runtime artifacts before inference. The inference path
does not fetch a model or contact a provider. The default image is the bundled engine benchmark still. Pass `--image` for another bounded local fixture. The check covers the real batch API on half-speed, mute and double-speed requests, a photo choice, image-only features and a text-plus-image embedding. The [Android tests](../../docs/LOCAL_MODELS.md#install-and-test) exercise the on-device delegates separately.
