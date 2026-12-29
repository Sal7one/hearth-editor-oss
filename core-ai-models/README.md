# Local decision runtimes

For installation, sample requests and on-device checks, see [Local models](../docs/LOCAL_MODELS.md). For Android build variants and native prerequisites, see [Build and test](../docs/BUILD_AND_TEST.md).

## How an edit reaches a runtime

1. The editor inspects the active document and builds a list of eligible choices or a toolbox. [CraftAssistantDecision](../app/src/main/java/com/sal7one/heartheditor/CraftAssistantDecision.kt) resolves the installed model and selected accelerator. Model downloads happen separately.
2. For **ranking**, the caller supplies a [DecisionRequest](../core-automation/src/commonMain/kotlin/dev/hearth/core/automation/DecisionProtocol.kt). Both backends return a ranked list and either a chosen ID or a reason for abstaining. The request includes 2–20 unique IDs, one of which is `keep_current`. Descriptions are limited to 384 UTF-8 bytes each. The request, project and base revision identify the result.
3. For **multi-step planning**, [CraftAgentToolbox](../core-automation/src/commonMain/kotlin/dev/hearth/core/automation/CraftAgentToolbox.kt) describes tools, targets and permitted parameters to D3. The same toolbox resolves each proposed step back to editor-owned operations. A single step can map to several engine commands.
4. The editor rechecks the target and revision, previews native edits, and asks for approval. The model has no document handle, destination URI or authority to execute an edit. See [AI review flow](../docs/architecture/AI_REVIEW_FLOW.md).

The choice budget leaves room for 19 edits. [CraftPhotoTools](../core-automation/src/commonMain/kotlin/dev/hearth/core/automation/CraftPhotoTools.kt) uses the instruction to prioritize relevant presets, levels and formats and removes duplicate operations. [CraftVideoPalette](../core-automation/src/commonMain/kotlin/dev/hearth/core/automation/CraftVideoPalette.kt) narrows video chat choices by selection and requested action. It binds a quoted title locally, then sends the available styles to the ranker. The grouped video tools also let either model compare choices in one category.

Project chat can supply one private PNG or JPEG, at most 1,024 pixels on each axis and 4 MiB encoded. The app owns the temporary preview and its lifetime. The image is optional. The [built-in English request handler](../core-automation/src/commonMain/kotlin/dev/hearth/core/automation/WorkshopShortcut.kt) can resolve an exact action before inference. Use the explicit ranking controls or **Test edits** to exercise model code.

## Model data

The Kotlin descriptors pin the file names, revisions, byte counts and hashes. The following values identify the data accepted by the Android installers.

| Artifact | SHA-256 |
| --- | --- |
| [EmbeddingGemma 2 portable 440M](src/main/kotlin/dev/hearth/core/ai/models/EmbeddingGemma2Model.kt) | `92dcbea108899e5d6e30d919b0744f90d9967e80c67a4ab5503ac16d54f62eb0` |
| [D3 Edge Q8_0](src/main/kotlin/dev/hearth/core/ai/models/D3EdgeModel.kt) | `bdffd3a44a2535d8672d3ca7cf110c61bf1fe95788a3d249f18b3310cc0f85cd` |
| [D3 vision projector Q8_0](src/main/kotlin/dev/hearth/core/ai/models/D3EdgeModel.kt) | `496eef8fbecf31c35ad832061cabf8c6fc5638d0ad15385cf2aa1c49a4335769` |

- [AiModelInstaller](../app/src/main/java/com/sal7one/heartheditor/AiModelInstaller.kt) handles Android document-provider streams and chooses private directories. [ResumableModelDownloader](src/main/kotlin/dev/hearth/core/ai/models/ResumableModelDownloader.kt) handles pinned HTTPS downloads. Pausing a network transfer retains usable partial data for a later resume.
- Gemma publishes a verified file under `files/decision-models` by atomic move. D3 publishes a directory under `files/d3-models` only after both files pass verification. A ready marker allows discovery. The runtime checks the bundle before loading and remembers verified file identities within the process.
- Inference uses local model files. The app stores project chat history separately. The model guide links the [published licenses](../docs/LOCAL_MODELS.md#model-versions-and-evidence) and [exact downloadable files](../docs/LOCAL_MODELS.md#import-files-instead).

## EmbeddingGemma 2

[Gemma2LocalDecisionBackend](src/main/kotlin/dev/hearth/core/ai/models/Gemma2LocalDecisionBackend.kt) uses the 440M text-and-vision artifact with [LiteRT-LM](build.gradle.kts). The Android SDK and [desktop smoke test](../tools/local-decision/litert_smoke.py) are pinned to **0.19.1**. Model generation, conversion revision and runtime version are independent.

- [LiteRtEmbeddingSession](src/main/java/dev/hearth/core/ai/models/LiteRtEmbeddingSession.java) uses reflection for the SDK's public embedding APIs, keeping its Kotlin metadata off the compile classpath. The bridge requests 768 dimensions and 140 vision tokens. GPU uses FP16 and CPU uses FLOAT32. A recoverable GPU failure can fall back to CPU. A CPU compatibility check guards affected `ranchu` emulators that expose SME2 without SME.
- The backend serializes work and keeps the session resident across requests. It applies the same classification prefix to both the instruction and the alternatives. The instruction takes priority over optional editor hints within a 1,024-byte query budget. Oversize instructions fail explicitly.
- Candidate vectors are normalized, batched where supported, and reused through [CandidateEmbeddingCache](src/main/kotlin/dev/hearth/core/ai/models/CandidateEmbeddingCache.kt). The app-private cache keys depend on the model, SDK and precision. Query embeddings and preview images are excluded from that cache. Cancellation prevents publishing a late result. A running native call may still take time to return.
- A cosine score measures similarity. The current rule abstains on `keep_current`, a best score below 0.25 or a lead below 0.04 over the runner-up. Those thresholds are heuristic. Evaluate them against editing examples before changing them.

## D3 Edge

[D3EdgeRuntime](src/main/kotlin/dev/hearth/core/ai/models/D3EdgeRuntime.kt) requires ARM64 and a build with experimental D3 enabled. For the prebuilt route use the [GitHub debug helper](../docs/BUILD_AND_TEST.md#github-debug-build) with `--with-d3`. A [source build](../docs/BUILD_AND_TEST.md#optional-source-built-d3) also needs the pinned llama.cpp tree.

| Component | Responsibility |
| --- | --- |
| [D3SystemOneCodec](../core-automation/src/commonMain/kotlin/dev/hearth/core/automation/D3SystemOneCodec.kt) | Projects bounded editor facts into a choice question. Rejects missing or invented IDs, invalid probability vectors and inconsistent winners. Ties and `keep_current` leave the selection empty. |
| [D3Session](src/main/kotlin/dev/hearth/core/ai/models/D3Session.kt) | Checks the native protocol and verified file pair, owns the session handle and links cancellation to a single request. The projector loads when an image is needed. |
| [JNI bridge](src/main/cpp/d3_jni.cpp) | Leases a native session for a call. Closing the handle retires it while allowing an in-flight call to exit safely. |
| [Native session](src/main/cpp/d3_session.cpp) | Runs typed decisions and ordered plans, reuses image embeddings, supports cancellation and enforces a 120-second request deadline. |
| [Native smoke runner](src/main/cpp/d3_smoke.cpp) | Exercises the session with a local model and request file outside the APK. |

The runtime serializes access to a resident session. Compute options include ARM64 CPU kernels, Vulkan and Adreno OpenCL. Automatic mode can recover on CPU. Record the actual backend from the result when comparing runs. D3 choice probabilities are relative to that particular list of options. Comparing them numerically to Gemma cosine scores is misleading.

## Verification

- **Host contracts** — Use the [Gradle and C++ checklists](../docs/BUILD_AND_TEST.md#host-checks). Include `:core-ai-models:testDebugUnitTest`, `:core-automation:jvmTest` and `:app:testDebugUnitTest` when changing selection, installation or routing. Contract tests can pass without installed model weights.
- **Real Gemma host inference** — Run the following from the repository root on a supported host. The 0.19.1 JVM SDK requires JDK 21 or newer. The macOS CPU check used JDK 21. Set `java` and `javac` on PATH for this shell or pass `--java` and `--javac` explicitly. Keep the Android Gradle toolchain as described in the build guide.

```sh
python3 tools/local-decision/download.py --model litert-community/embeddinggemma-2-text-vision-440m-litert-lm
python3 tools/local-decision/litert_smoke.py --download-runtime --image app/src/main/assets/engine-bench/still.jpg
```

The first command fetches the pinned model. The second verifies or downloads the desktop dependencies and exercises the same Java bridge on text and a local image. Once the artifacts are cached, omit `--download-runtime` for an offline rerun. A host run exercises neither the Android driver nor the editor's approval flow.

- **Android** — Follow [Install and test](../docs/LOCAL_MODELS.md#install-and-test), repeat ranking with and without an image, then preview, apply, undo and reopen a project. Record the APK hash, hardware, model revision, requested and actual accelerator, selected choice or abstention, and elapsed time. Verify the exported file separately.
- **Recorded evidence** — See [validation](../docs/validation.md) for current checks. The October Gemma host report and November D3 video test on an S22 describe earlier builds.

[LiquidAI D1](../tools/local-decision/README.md) remains a host research path. The two local decision options in the Android editor are EmbeddingGemma 2 and D3 Edge. Unlimited-SVG has a separate vector tracing runtime.
