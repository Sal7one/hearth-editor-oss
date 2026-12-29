// JNI-free on-device baidu/Unlimited-SVG runtime built on Hearth's reusable AI core layer:
//   - Dynamic ARM64 Multi-ISA CPU (armv8.0 .. armv8.6+i8mm .. armv9.2+sme) + Arm KleidiAI v1.24.0
//   - Dynamic Vulkan 1.4 compute (OpSDot + KHR_cooperative_matrix) & Adreno OpenCL DP4A/MoE/XMEM
//   - Mobile UMA Hybrid MoE offload (dense attn + shared experts + vision on GPU; routed experts on CPU)
//   - KV-cache vision prefix reuse (repeat vectorize / temperature tweak = ~5 ms vision skip)
//   - On-device streaming multi-threaded mmproj F16 -> Q8_0 quantizer (< 32 MiB peak RAM)
//   - Built-in 3-stage hardware benchmark (Vision Encode ms · Prefill tok/s · MoE Decode tok/s)
#pragma once

#include <cstddef>
#include <cstdint>
#include <functional>
#include <memory>
#include <string>

#include "common/gpu_policy.h"

namespace hearth::svg {

struct VectorizeOptions {
    float temperature = 0.25f;
    int max_tokens = 8192;
    // Target square side before libmtmd deepseekocr preprocessing:
    //   640  -> single global overview pass (~273 vision tokens, fast & low RAM on mobile)
    //   1280 -> global overview + 2x2 tiles (higher detail for fine calligraphy / dense logos)
    int vision_side = 640;
    // If true (e.g. user explicitly continues after a repetition-guard pause), slightly elevates
    // sampling entropy on continuation to break local cycles while still guarding runaway loops.
    bool break_repetition = false;
};

using StreamDeltaCallback = std::function<void(const std::string &delta, int generated_tokens)>;
using QuantizeProgressCallback = std::function<void(int64_t done_bytes, int64_t total_bytes)>;

// Configures persistent on-device cache directory (used for Adreno OpenCL .clbin kernel cache).
void configure_cache_dir(const std::string &cache_dir);

// Lightweight process/CPU/GPU/backend diagnostics usable before any model is loaded.
std::string runtime_diagnostics_json();

// Fast (< 1 ms) header-only inspection of a vision projector GGUF (F16 vs Q8_0, estimated savings).
std::string inspect_projector_json(const std::string &projector_path);

// Streaming, multi-threaded F16/F32 -> Q8_0 GGUF vision projector quantizer.
std::string quantize_projector_q8_json(const std::string &input_path,
                                       const std::string &output_path,
                                       int threads,
                                       const QuantizeProgressCallback &on_progress);

class SvgSession {
public:
    SvgSession(const std::string &model_path,
               const std::string &projector_path,
               int threads,
               int n_ctx = 16384,
               hearth::ai::ComputeMode compute_mode = hearth::ai::ComputeMode::AUTO);
    ~SvgSession();
    SvgSession(const SvgSession &) = delete;
    SvgSession &operator=(const SvgSession &) = delete;

    // Verifies that the vision projector loads cleanly with this LLM and reports full telemetry.
    std::string verify_projector();

    // Runs anti-aliased NEON vision prep + deepseekocr encoding (or KV prefix cache hit) +
    // streaming autoregressive SVG decode.
    std::string vectorize(uint64_t request_id,
                          const unsigned char *png_bytes,
                          size_t png_size,
                          const VectorizeOptions &options,
                          const StreamDeltaCallback &on_delta);

    // Continues an incomplete SVG trace seamlessly:
    // - Fast path (~25 ms): live KV-cache hit when the prior pass paused on the same image/prefix.
    // - Fallback path: reuses cached vision prefix (or re-encodes image) and prefills the cleaned
    //   partial SVG prefix before resuming autoregressive decoding.
    std::string continue_vectorize(uint64_t request_id,
                                   const unsigned char *png_bytes,
                                   size_t png_size,
                                   const std::string &existing_raw_svg,
                                   const VectorizeOptions &options,
                                   const StreamDeltaCallback &on_delta);

    // Deterministic 3-stage hardware benchmark: synthetic 640px geometric image vision encode +
    // prompt prefill + 64-token MoE autoregressive decode.
    std::string benchmark(uint64_t request_id);

    // Releases cached vision projector memory if kept warm.
    void trim_memory();

    // JSON description of active GPU/CPU backend, Hybrid MoE tier, offload telemetry, ISA & RAM.
    std::string info() const;

    // Clean early-stop ("Keep So Far"): breaks cleanly after the current token and returns accumulated SVG.
    void stop_keep(uint64_t request_id);

    // Hard cancel: aborts graph evaluation / decoding immediately and throws a cancellation error.
    void cancel(uint64_t request_id);

    // Aborts active work and refuses new work while closing.
    void shutdown();

private:
    struct Impl;
    std::unique_ptr<Impl> impl_;
};

} // namespace hearth::svg
