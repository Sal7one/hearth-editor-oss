#pragma once
#include "server-common.h"
#include <atomic>
#include <cstdint>
#include <vector>

// Experimental building block only: called by the opt-in JNI behind a disabled video gate.
// Each pair is one Qwen temporal patch. Native preflight bounds encoded inputs before decoding;
// decoder behavior and checkpoint parity have not yet been verified.
server_tokens d3_video_temporal_parts(
    mtmd_context *context,
    const std::vector<raw_buffer> &frames,
    const std::vector<int64_t> &source_indices,
    double source_fps,
    uint32_t width,
    uint32_t height,
    const std::atomic<bool> &cancelled);
