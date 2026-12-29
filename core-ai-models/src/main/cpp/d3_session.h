// JNI-free D3 decision runtime built on Hearth's reusable AI core:
// - Dynamic Vulkan 1.4 (CoopMat + DP4A) & Adreno OpenCL (Q8_0 DP4A) offload with auto CPU recovery
// - All 7 ARM64 CPU ISA variants + Arm KleidiAI v1.24.0 + Prime+Big cluster cpumask & active poll
// - Verified zero-decode cached vision splice across multi-step plan() and ask_balanced() passes
// - Built-in deterministic hardware benchmark (Vision Encode ms · Vision Pass ms · Text Pass ms)
#pragma once

#include <cstddef>
#include <cstdint>
#include <memory>
#include <string>
#include <vector>

#include "common/gpu_policy.h"

namespace hearth::d3 {

// Arms persistent OpenCL kernel binary caching in Android's app cache directory.
void configure_cache_dir(const std::string &cache_dir);

// Already sampled, same-size encoded frames for the gated temporal path.
struct VideoInput {
    std::vector<std::vector<unsigned char>> frames;
    std::vector<int64_t> source_indices;
    double source_fps = 0.0;
    uint32_t width = 0;
    uint32_t height = 0;
};

class Session {
public:
    // Loads the decision model on the planned GPU/CPU accelerator (threads <= 0 auto-selects Prime+Big).
    Session(const std::string &model_path,
            const std::string &projector_path,
            int threads,
            hearth::ai::ComputeMode compute_mode = hearth::ai::ComputeMode::AUTO);
    ~Session();
    Session(const Session &) = delete;
    Session &operator=(const Session &) = delete;

    // Typed questions about one state. The image is decoded & encoded once and reused with
    // verified zero-decode prompt splicing across every follow-up question.
    std::string answer(uint64_t request_id, const std::string &request,
                       const unsigned char *image, size_t image_size);

    // Composes an ordered plan from offered tools and sets parameters with follow-up questions.
    std::string plan(uint64_t request_id, const std::string &request,
                     const unsigned char *image, size_t image_size);

    // Pre-loads the image projector and caches this image's vision embeddings + splice layout.
    std::string warm(uint64_t request_id, const unsigned char *image, size_t image_size);

    // Deterministic hardware benchmark: 1 synthetic 512x512 vision encode + 1 vision decision pass
    // + 1 cached-vision follow-up pass + 1 text-only decision pass.
    std::string benchmark(uint64_t request_id);

    // One question over temporal video patches.
    std::string answer_video(uint64_t request_id, const std::string &request, const VideoInput &video);

    // What actually runs: GPU/CPU backend, offload layers/MiB, ISA variant, KleidiAI & threads.
    std::string info() const;

    // Aborts that request only. A late call for a finished request is ignored.
    void cancel(uint64_t request_id);

    // Aborts whatever runs now and refuses new work; used while closing.
    void shutdown();

private:
    struct Impl;
    std::unique_ptr<Impl> impl_;
};

} // namespace hearth::d3
