// Host unit tests for Hearth's reusable AI core headers:
// - common/cpu_topology.h (tri-cluster Snapdragon 8 Gen 1/2/3, 8 Elite)
// - common/vision_resize.h (separable area-average anti-aliased downsampler)
// - common/svg_stream_guard.h (UTF-8 boundary split, </svg> detection, degenerate loop breaker)
// - common/gpu_policy.h (UMA Full GPU / Hybrid MoE / Adreno OpenCL / CPU planner & telemetry parser)
// - common/mmproj_quantizer.h (deepseekocr F16 -> Q8_0 tensor allowlist & preservation rules)
// - common/embedding_math.h (ARM64 NEON / scalar L2-norm, cosine & batched matrix cosine)
#include <cassert>
#include <cmath>
#include <cstdio>
#include <limits>
#include <string>
#include <vector>

#include "common/cpu_topology.h"
#include "common/embedding_math.h"
#include "common/gpu_policy.h"
#include "common/mmproj_quantizer.h"
#include "common/svg_stream_guard.h"
#include "common/vision_resize.h"

namespace {

void test_tri_cluster_snapdragon_8gen1() {
    std::vector<hearth::ai::CpuCoreSpec> cores = {
        {0, 1800000, true}, {1, 1800000, true}, {2, 1800000, true}, {3, 1800000, true},
        {4, 2500000, true}, {5, 2500000, true}, {6, 2500000, true},
        {7, 3000000, true},
    };
    std::vector<int> perf, eff;
    hearth::ai::classify_perf_cores(cores, perf, eff);
    assert(perf.size() == 4);
    assert(eff.size() == 4);
    assert(perf[0] == 7);
    for (int id : perf) assert(id >= 4);
    for (int id : eff) assert(id < 4);

    hearth::ai::CpuTopology topo;
    topo.total_cores = 8;
    topo.perf_cores = perf;
    topo.efficiency_cores = eff;
    assert(hearth::ai::recommended_perf_threads(topo) == 4);
    assert(hearth::ai::recommended_vision_threads(topo) == 4);
}

void test_snapdragon_8_elite_all_perf() {
    std::vector<hearth::ai::CpuCoreSpec> cores = {
        {0, 3530000, true}, {1, 3530000, true}, {2, 3530000, true},
        {3, 3530000, true}, {4, 3530000, true}, {5, 3530000, true},
        {6, 4320000, true}, {7, 4320000, true},
    };
    std::vector<int> perf, eff;
    hearth::ai::classify_perf_cores(cores, perf, eff);
    assert(perf.size() == 8);
    assert(eff.empty());
    assert(perf[0] == 7 && perf[1] == 6);

    hearth::ai::CpuTopology topo;
    topo.total_cores = 8;
    topo.perf_cores = perf;
    // Memory-bound decode stays at 4 cores; compute-bound SAM+CLIP vision scales to 6 Oryon cores
    // while leaving 2 full 3.53 GHz Oryon cores dedicated to Android 120 Hz UI/touch.
    assert(hearth::ai::recommended_perf_threads(topo) == 4);
    assert(hearth::ai::recommended_vision_threads(topo) == 6);
}

void test_vision_area_downsampler_preserves_solid_and_thin_line() {
    const int sw = 128, sh = 128, dw = 40, dh = 40;
    std::vector<unsigned char> solid(static_cast<size_t>(sw * sh * 3), 127);
    auto out_solid = hearth::ai::downsample_rgb_area(solid.data(), sw, sh, dw, dh);
    assert(out_solid.size() == static_cast<size_t>(dw * dh * 3));
    for (unsigned char v : out_solid) assert(v == 127);

    std::vector<unsigned char> line(static_cast<size_t>(sw * sh * 3), 255);
    for (int y = 0; y < sh; ++y) {
        const size_t idx = (static_cast<size_t>(y) * sw + 64) * 3;
        line[idx] = 0; line[idx + 1] = 0; line[idx + 2] = 0;
    }
    auto out_line = hearth::ai::downsample_rgb_area(line.data(), sw, sh, dw, dh);
    int min_mid = 255;
    for (int x = 0; x < dw; ++x) {
        const int v = out_line[(static_cast<size_t>(dh / 2) * dw + x) * 3];
        if (v < min_mid) min_mid = v;
    }
    assert(min_mid < 200);
}

void test_utf8_boundary_and_svg_guards() {
    std::string torn = "abc\xD8";
    assert(hearth::ai::valid_utf8_prefix_len(torn) == 3);
    std::string complete = "abc\xD8\xB4";
    assert(hearth::ai::valid_utf8_prefix_len(complete) == 5);
    std::string torn4 = "hi\xF0\x9F\x94";
    assert(hearth::ai::valid_utf8_prefix_len(torn4) == 2);
    std::string complete4 = "hi\xF0\x9F\x94\xA5";
    assert(hearth::ai::valid_utf8_prefix_len(complete4) == 6);

    assert(hearth::ai::contains_closing_svg_tail_ci("<svg><path d=\"M0 0\"/></SVG>"));
    assert(!hearth::ai::contains_closing_svg_tail_ci("<svg><path d=\"M0 0\"/>"));

    hearth::ai::SvgRepetitionGuard guard;
    std::string svg = "<svg viewBox=\"0 0 1024 1024\"><circle cx=\"50\" cy=\"50\" r=\"20\" fill=\"#f00\"/>";
    const std::string bad_tag = "<path d=\"M0 0 L1 1 Z\" fill=\"#000\"/>";
    // Up to 12 identical tags on dense foliage should NOT false-trigger.
    bool tripped_early = false;
    for (int i = 0; i < 12; ++i) {
        svg += bad_tag;
        if (guard.check_and_trim(svg)) {
            tripped_early = true;
            break;
        }
    }
    assert(!tripped_early);
    // Reaching >= 16 consecutive identical tags MUST still trip and trim cleanly.
    bool tripped = false;
    for (int i = 0; i < 8; ++i) {
        svg += bad_tag;
        if (guard.check_and_trim(svg)) {
            tripped = true;
            break;
        }
    }
    assert(tripped);
    assert(svg.find("<circle") != std::string::npos);
    assert(svg.size() < 200);

    // Test prefix trimmer & reset_from_prefix for Continue Tracing.
    const std::string partial = "<svg><path d=\"M0 0\"/><path d=\"M10 10";
    const std::string trimmed = hearth::ai::trim_svg_prefix_for_continue(partial);
    assert(trimmed == "<svg><path d=\"M0 0\"/>");
    const std::string closed = "<svg><path d=\"M0 0\"/></SVG>";
    assert(hearth::ai::trim_svg_prefix_for_continue(closed) == "<svg><path d=\"M0 0\"/>");
    hearth::ai::SvgRepetitionGuard cont_guard;
    cont_guard.reset_from_prefix(trimmed);
    std::string resumed = trimmed + "<path d=\"M20 20 L30 30\" fill=\"#0f0\"/>";
    assert(!cont_guard.check_and_trim(resumed));
}

void test_gpu_policy_planner_full_vs_hybrid_vs_opencl_vs_cpu() {
    using namespace hearth::ai;
    assert(is_adreno_8xx_description("Adreno (TM) 830"));
    assert(is_adreno_8xx_description("QUALCOMM Adreno(TM) 830"));
    assert(is_adreno_8xx_description("Adreno X1-85"));
    assert(!is_adreno_8xx_description("Adreno (TM) 740"));
    assert(!is_adreno_8xx_description("Mali-G715"));
    assert(filename_uses_q8_or_q4_0_quant("/data/Unlimited-SVG-Q8_0.gguf"));
    assert(!filename_uses_q8_or_q4_0_quant("/data/Unlimited-SVG-Q5_K_M.gguf"));

    GpuDeviceCapability vk_12g{true, "Vulkan0", "Adreno (TM) 830", 6000, 8192, 2048, true, "", true};
    GpuDeviceCapability vk_mali{true, "Vulkan0", "Mali-G720-Immortalis", 4500, 6144, 1536, false, "", false};
    GpuDeviceCapability vk_8g{true, "Vulkan0", "Adreno (TM) 730", 2900, 4096, 1024, true, "", false};
    GpuDeviceCapability ocl_a830{true, "GPUOpenCL", "QUALCOMM Adreno(TM) 830", 0, 8192, 2048, true, "", true};
    GpuDeviceCapability ocl_a730{true, "GPUOpenCL", "QUALCOMM Adreno(TM) 730", 0, 6144, 1536, true, "", false};

    // 1a. High-RAM Snapdragon 8 Elite (4096 MiB free) + K-quant Q5_K_M MoE + premade Q8_0 vision (439 MiB):
    //     With E17 quirks unlocked (llama.cpp #33013), AUTO picks FULL_GPU Adreno OpenCL (~94% GPU)
    //     AND accelerates 401M SAM+CLIP Vision on OpenCL GPU!
    {
        ComputePlanInput in;
        in.requested = ComputeMode::AUTO;
        in.model_mib = 2116;
        in.projector_mib = 439;
        in.sys_avail_mib = 4096;
        in.is_moe_model = true;
        in.uses_q8_or_q4_0_quant = false;
        in.vulkan = vk_12g;
        in.opencl = ocl_a830;
        const auto p = plan_compute_offload(in);
        assert(p.backend == BackendKind::OPENCL);
        assert(p.tier == OffloadTier::FULL_GPU);
        assert(p.n_gpu_layers == 99);
        assert(!p.offload_moe_experts_to_cpu);
        assert(p.vision_on_gpu);
        assert(p.vision_backend == BackendKind::OPENCL);

        // With legacy 787 MiB F16 projector on 4000 MiB free, Full GPU LLM fits (need 3886 MiB)
        // while simultaneous F16 GPU Vision needs 4423 MiB -> Full OpenCL LLM + safe CPU vision!
        in.projector_mib = 787;
        in.sys_avail_mib = 4000;
        const auto p_f16 = plan_compute_offload(in);
        assert(p_f16.backend == BackendKind::OPENCL);
        assert(p_f16.tier == OffloadTier::FULL_GPU);
        assert(!p_f16.vision_on_gpu);
    }

    // 1b. High-RAM Snapdragon 8 Elite (6000 MiB free) + Q8_0 MoE + Q8_0 vision:
    //     AUTO picks Adreno OpenCL FULL_GPU + OpenCL GPU Vision!
    {
        ComputePlanInput in;
        in.requested = ComputeMode::AUTO;
        in.model_mib = 2980;
        in.projector_mib = 439;
        in.sys_avail_mib = 6000;
        in.is_moe_model = true;
        in.uses_q8_or_q4_0_quant = true;
        in.vulkan = vk_12g;
        in.opencl = ocl_a830;
        const auto p = plan_compute_offload(in);
        assert(p.backend == BackendKind::OPENCL);
        assert(p.tier == OffloadTier::FULL_GPU);
        assert(p.n_gpu_layers == 99);
        assert(!p.offload_moe_experts_to_cpu);
        assert(p.vision_on_gpu);
        assert(p.vision_backend == BackendKind::OPENCL);
    }

    // 2. Typical Snapdragon 8 Elite with 2900 MiB free + Q5_K_M (2116 MiB) + Q8_0 Vision (439 MiB):
    //    AUTO keeps MoE LLM on fast 40+ tok/s mmap ARM64 Multi-ISA CPU (NEVER slow Hybrid MoE!)
    //    AND runs 401M SAM+CLIP Vision on Adreno OpenCL GPU (auto-freed right after encode)!
    {
        ComputePlanInput in;
        in.requested = ComputeMode::AUTO;
        in.model_mib = 2116;
        in.projector_mib = 439;
        in.sys_avail_mib = 2900;
        in.is_moe_model = true;
        in.vulkan = vk_12g;
        in.opencl = ocl_a830;
        const auto p = plan_compute_offload(in);
        assert(p.backend == BackendKind::CPU);
        assert(p.tier == OffloadTier::CPU_MULTI_ISA);
        assert(p.n_gpu_layers == 0);
        assert(!p.offload_moe_experts_to_cpu);
        assert(p.vision_on_gpu);
        assert(p.vision_backend == BackendKind::OPENCL);

        // On Mali/Immortalis (no OpenCL) with 2900 MiB free -> Hybrid Vulkan GPU Vision + CPU MoE!
        in.opencl = {};
        in.vulkan = vk_mali;
        const auto p_mali = plan_compute_offload(in);
        assert(p_mali.backend == BackendKind::CPU);
        assert(p_mali.vision_on_gpu);
        assert(p_mali.vision_backend == BackendKind::VULKAN);

        // Very tight RAM (1800 MiB free) -> pure CPU (both LLM and Vision) for LMK safety!
        in.sys_avail_mib = 1800;
        const auto p_tight = plan_compute_offload(in);
        assert(p_tight.backend == BackendKind::CPU);
        assert(!p_tight.vision_on_gpu);
        assert(p_tight.vision_backend == BackendKind::CPU);
    }

    // 3. Adreno 730 (A7X lacks native Q5_K MoE kernels in OpenCL) + Q5_K_M ->
    //    AUTO uses OpenCL GPU Vision + fast ARM64 CPU MoE!
    {
        ComputePlanInput in;
        in.requested = ComputeMode::AUTO;
        in.model_mib = 2116;
        in.projector_mib = 439;
        in.sys_avail_mib = 6000;
        in.is_moe_model = true;
        in.vulkan = vk_8g;
        in.opencl = ocl_a730;
        const auto p = plan_compute_offload(in);
        assert(p.backend == BackendKind::CPU);
        assert(p.tier == OffloadTier::CPU_MULTI_ISA);
        assert(p.vision_on_gpu);
        assert(p.vision_backend == BackendKind::OPENCL);
    }

    // 4. Explicit Vulkan GPU on tight RAM (2900 MiB free < 3616 MiB needed for Full Vulkan LLM) ->
    //    Falls cleanly to Vulkan GPU Vision + faster ARM64 CPU MoE (instead of slow 89 MiB Hybrid MoE)!
    {
        ComputePlanInput in;
        in.requested = ComputeMode::VULKAN_FULL;
        in.model_mib = 2116;
        in.projector_mib = 439;
        in.sys_avail_mib = 2900;
        in.is_moe_model = true;
        in.vulkan = vk_12g;
        const auto p = plan_compute_offload(in);
        assert(p.backend == BackendKind::CPU);
        assert(p.tier == OffloadTier::CPU_MULTI_ISA);
        assert(p.vision_on_gpu);
        assert(p.vision_backend == BackendKind::VULKAN);
    }

    // 5. Explicit OpenCL + IQ4_XS -> reroutes to Vulkan FULL_GPU + Vulkan GPU Vision when RAM fits.
    {
        assert(filename_uses_iq_quant("/data/Unlimited-SVG-IQ4_XS.gguf"));
        assert(!filename_uses_iq_quant("/data/Unlimited-SVG-Q5_K_M.gguf"));
        ComputePlanInput in;
        in.requested = ComputeMode::OPENCL_ADRENO;
        in.model_mib = 1565;
        in.projector_mib = 439;
        in.sys_avail_mib = 4500;
        in.is_moe_model = true;
        in.uses_iq_quant = true;
        in.vulkan = vk_12g;
        in.opencl = ocl_a830;
        const auto p = plan_compute_offload(in);
        assert(p.backend == BackendKind::VULKAN);
        assert(p.tier == OffloadTier::FULL_GPU);
        assert(p.vision_on_gpu);
        assert(p.vision_backend == BackendKind::VULKAN);
    }

    // 6. Explicit OpenCL + Q5_K_M on Adreno 830 with 4096 MiB free ->
    //    TRUE FULL_GPU OpenCL + OpenCL GPU Vision!
    //    With only 2900 MiB free -> OpenCL GPU Vision + faster ARM64 CPU MoE!
    {
        ComputePlanInput in;
        in.requested = ComputeMode::OPENCL_ADRENO;
        in.model_mib = 2116;
        in.projector_mib = 439;
        in.sys_avail_mib = 4096;
        in.is_moe_model = true;
        in.uses_iq_quant = false;
        in.vulkan = vk_12g;
        in.opencl = ocl_a830;
        const auto p_full = plan_compute_offload(in);
        assert(p_full.backend == BackendKind::OPENCL);
        assert(p_full.tier == OffloadTier::FULL_GPU);
        assert(!p_full.offload_moe_experts_to_cpu);
        assert(p_full.vision_on_gpu);
        assert(p_full.vision_backend == BackendKind::OPENCL);

        in.sys_avail_mib = 2900;
        const auto p_cpu = plan_compute_offload(in);
        assert(p_cpu.backend == BackendKind::CPU);
        assert(p_cpu.tier == OffloadTier::CPU_MULTI_ISA);
        assert(p_cpu.vision_on_gpu);
        assert(p_cpu.vision_backend == BackendKind::OPENCL);
    }

    // 7. Explicit CPU_ONLY -> Pure CPU Multi-ISA (0% GPU, vision_on_gpu=false) even when GPUs are available
    {
        ComputePlanInput in;
        in.requested = ComputeMode::CPU_ONLY;
        in.model_mib = 2116;
        in.projector_mib = 439;
        in.sys_avail_mib = 8000;
        in.is_moe_model = true;
        in.vulkan = vk_12g;
        in.opencl = ocl_a830;
        const auto p = plan_compute_offload(in);
        assert(p.backend == BackendKind::CPU);
        assert(p.n_gpu_layers == 0);
        assert(!p.vision_on_gpu);
        assert(p.vision_backend == BackendKind::CPU);
    }

    // 8. Dense D3 Edge (770 MiB Q8_0 + 111 MiB Q8_0 vision, is_moe_model = false):
    //    - On Adreno (3200 MiB free): AUTO prefers Adreno OpenCL FULL_GPU + GPU vision (smooth UI!).
    //    - On Mali/Immortalis (no OpenCL): AUTO picks Vulkan FULL_GPU + GPU vision!
    {
        ComputePlanInput in;
        in.requested = ComputeMode::AUTO;
        in.model_mib = 770;
        in.projector_mib = 111;
        in.sys_avail_mib = 3200;
        in.is_moe_model = false;
        in.uses_q8_or_q4_0_quant = true;
        in.vulkan = vk_8g;
        in.opencl = ocl_a730;
        const auto p_adreno = plan_compute_offload(in);
        assert(p_adreno.backend == BackendKind::OPENCL);
        assert(p_adreno.tier == OffloadTier::FULL_GPU);
        assert(p_adreno.vision_on_gpu);

        in.opencl = {};
        in.vulkan = vk_mali;
        const auto p_mali = plan_compute_offload(in);
        assert(p_mali.backend == BackendKind::VULKAN);
        assert(p_mali.tier == OffloadTier::FULL_GPU);
        assert(p_mali.vision_on_gpu);
    }

    // 9. Dense D3 Edge on low free RAM (2000 MiB free -> 400 MiB safe GPU budget < 1261 MiB) -> safe mmap CPU fallback!
    {
        ComputePlanInput in;
        in.requested = ComputeMode::AUTO;
        in.model_mib = 770;
        in.projector_mib = 111;
        in.sys_avail_mib = 2000;
        in.is_moe_model = false;
        in.vulkan = vk_8g;
        const auto p = plan_compute_offload(in);
        assert(p.backend == BackendKind::CPU);
        assert(p.tier == OffloadTier::CPU_MULTI_ISA);
    }
}

void test_embedding_math_and_batch_cosine() {
    using namespace hearth::ai;
    constexpr int D = 768;
    constexpr int K = 8;

    std::vector<float> q(D);
    for (int i = 0; i < D; ++i) {
        q[static_cast<size_t>(i)] = std::sin(0.13f * static_cast<float>(i + 1));
    }

    // Scale invariance & negation
    std::vector<float> q_scaled(D), q_neg(D);
    for (int i = 0; i < D; ++i) {
        q_scaled[static_cast<size_t>(i)] = 3.75f * q[static_cast<size_t>(i)];
        q_neg[static_cast<size_t>(i)] = -2.25f * q[static_cast<size_t>(i)];
    }
    const double c1 = cosine_similarity_f32(q.data(), q_scaled.data(), D);
    const double c2 = cosine_similarity_f32(q.data(), q_neg.data(), D);
    assert(std::fabs(c1 - 1.0) < 1e-6);
    assert(std::fabs(c2 + 1.0) < 1e-6);

    // Reject zero and NaN vectors
    std::vector<float> zeros(D, 0.0f);
    bool threw_zero = false;
    try { (void) cosine_similarity_f32(q.data(), zeros.data(), D); } catch (const std::invalid_argument &) { threw_zero = true; }
    assert(threw_zero);
    assert(!l2_normalize_f32(zeros.data(), D));
    std::vector<float> nan_vec = q;
    nan_vec[511] = std::numeric_limits<float>::quiet_NaN();
    bool threw_nan = false;
    try { (void) cosine_similarity_f32(q.data(), nan_vec.data(), D); } catch (const std::invalid_argument &) { threw_nan = true; }
    assert(threw_nan);
    assert(!l2_normalize_f32(nan_vec.data(), D));

    // Build K non-unit candidates and their normalized copies; verify batch_cosine_f32 parity.
    std::vector<float> raw_matrix(static_cast<size_t>(K * D));
    std::vector<float> unit_matrix(static_cast<size_t>(K * D));
    std::vector<double> expected(K);
    for (int k = 0; k < K; ++k) {
        float *row = raw_matrix.data() + static_cast<size_t>(k * D);
        float *urow = unit_matrix.data() + static_cast<size_t>(k * D);
        for (int i = 0; i < D; ++i) {
            const float v = std::cos(0.07f * static_cast<float>(i + 1) * static_cast<float>(k + 1))
                            + 0.2f * static_cast<float>((k % 3) - 1);
            row[i] = v * (1.5f + 0.3f * static_cast<float>(k));
            urow[i] = row[i];
        }
        assert(l2_normalize_f32(urow, D));
        assert(std::fabs(norm_sq_f32(urow, D) - 1.0) < 1e-5);
        expected[static_cast<size_t>(k)] = cosine_similarity_f32(q.data(), row, D);
    }

    std::vector<double> out_raw(K), out_unit(K);
    batch_cosine_f32(q.data(), raw_matrix.data(), K, D, /*rows_are_unit=*/false, out_raw.data());
    batch_cosine_f32(q.data(), unit_matrix.data(), K, D, /*rows_are_unit=*/true, out_unit.data());
    for (int k = 0; k < K; ++k) {
        assert(std::fabs(out_raw[static_cast<size_t>(k)] - expected[static_cast<size_t>(k)]) < 1e-5);
        assert(std::fabs(out_unit[static_cast<size_t>(k)] - expected[static_cast<size_t>(k)]) < 1e-5);
    }
}

void test_offload_telemetry_parser() {
    const std::string vk_logs =
        "llm_load_tensors: offloaded 13/13 layers to GPU\n"
        "load_tensors:   Vulkan0 model buffer size =  1984.50 MiB\n"
        "load_tensors: CPU_Mapped model buffer size =   132.10 MiB\n";
    const auto vk = hearth::ai::parse_offload_telemetry(vk_logs, "Vulkan");
    assert(vk.confirmed_gpu);
    assert(vk.layers_offloaded == 13 && vk.layers_total == 13);
    assert(std::fabs(vk.gpu_model_mib - 1984.50) < 0.01);
    assert(std::fabs(vk.cpu_model_mib - 132.10) < 0.01);
    assert(vk.gpu_offload_pct() > 93.0 && vk.gpu_offload_pct() < 94.5);

    // Hybrid MoE OpenCL: GPU has dense attn/shared experts, CPU has routed experts.
    const std::string ocl_logs =
        "llm_load_tensors: offloaded 13/13 layers to GPU\n"
        "load_tensors:    OpenCL model buffer size =   620.25 MiB\n"
        "load_tensors:       CPU model buffer size =  1495.75 MiB\n";
    const auto ocl = hearth::ai::parse_offload_telemetry(ocl_logs, "OpenCL");
    assert(ocl.confirmed_gpu);
    assert(std::fabs(ocl.gpu_model_mib - 620.25) < 0.01);
    assert(std::fabs(ocl.cpu_model_mib - 1495.75) < 0.01);

    // Overlapping CPU_Mapped + CPU_REPACK must NOT double-count CPU MiB (OpenCL 3542 MiB bug).
    const std::string overlap_logs =
        "llm_load_tensors: offloaded 13/13 layers to GPU\n"
        "load_tensors:    OpenCL model buffer size =    52.00 MiB\n"
        "load_tensors: CPU_Mapped model buffer size =  2065.00 MiB\n"
        "load_tensors: CPU_REPACK model buffer size =  1477.00 MiB\n";
    const auto ov = hearth::ai::parse_offload_telemetry(overlap_logs, "OpenCL");
    assert(ov.confirmed_gpu);
    assert(std::fabs(ov.gpu_model_mib - 52.00) < 0.01);
    assert(std::fabs(ov.cpu_model_mib - 2065.00) < 0.01);

    // Host-only buffer must NOT count as real GPU VRAM offload.
    const std::string host_only =
        "llm_load_tensors: offloaded 13/13 layers to GPU\n"
        "load_tensors: Vulkan_Host model buffer size = 2116.00 MiB\n";
    const auto bogus = hearth::ai::parse_offload_telemetry(host_only, "Vulkan");
    assert(!bogus.confirmed_gpu);
    assert(bogus.gpu_model_mib == 0.0);
}

void test_mmproj_tensor_quant_predicate() {
    using hearth::ai::should_quantize_vision_tensor;
    auto check = [](const char *name, int ndims, int64_t n0, int64_t n1, int64_t n2, int64_t n3, ggml_type t) {
        int64_t ne[GGML_MAX_DIMS] = {n0, n1, n2, n3};
        return should_quantize_vision_tensor(name, ndims, ne, t);
    };

    // Eligible 2D F16 linear weights -> MUST quantize to Q8_0
    assert(check("v.sam.blk.0.attn.qkv.weight", 2, 768, 2304, 1, 1, GGML_TYPE_F16));
    assert(check("v.sam.blk.5.mlp.lin1.weight", 2, 768, 3072, 1, 1, GGML_TYPE_F16));
    assert(check("v.blk.12.attn_q.weight", 2, 1024, 1024, 1, 1, GGML_TYPE_F16));
    assert(check("v.blk.23.ffn_down.weight", 2, 4096, 1024, 1, 1, GGML_TYPE_F16));
    assert(check("mm.model.fc.weight", 2, 2048, 1280, 1, 1, GGML_TYPE_F16));

    // Protected tensors -> MUST stay lossless F16/F32
    assert(!check("v.sam.patch_embd.weight", 4, 16, 16, 3, 768, GGML_TYPE_F16));
    assert(!check("v.sam.neck.0.weight", 4, 1, 1, 768, 256, GGML_TYPE_F16));
    assert(!check("v.sam.net_2.weight", 4, 3, 3, 256, 512, GGML_TYPE_F16));
    assert(!check("v.sam.pos_embd.weight", 3, 768, 64, 64, 1, GGML_TYPE_F16));
    assert(!check("v.position_embd.weight", 2, 1024, 257, 1, 1, GGML_TYPE_F16));
    assert(!check("v.sam.blk.0.attn.pos_h.weight", 2, 64, 127, 1, 1, GGML_TYPE_F16));
    assert(!check("v.sam.blk.0.pre_ln.weight", 1, 768, 1, 1, 1, GGML_TYPE_F32));
    assert(!check("v.sam.blk.0.attn.qkv.bias", 1, 2304, 1, 1, 1, GGML_TYPE_F32));
    assert(!check("v.image_newline", 1, 1280, 1, 1, 1, GGML_TYPE_F16));
    assert(!check("v.view_seperator", 1, 1280, 1, 1, 1, GGML_TYPE_F16));
    assert(!check("v.class_embd", 1, 1024, 1, 1, 1, GGML_TYPE_F16));
    assert(!check("v.blk.12.attn_q.weight", 2, 1024, 1024, 1, 1, GGML_TYPE_Q8_0));
}

} // namespace

int main() {
    test_tri_cluster_snapdragon_8gen1();
    test_snapdragon_8_elite_all_perf();
    test_vision_area_downsampler_preserves_solid_and_thin_line();
    test_utf8_boundary_and_svg_guards();
    test_gpu_policy_planner_full_vs_hybrid_vs_opencl_vs_cpu();
    test_embedding_math_and_batch_cosine();
    test_offload_telemetry_parser();
    test_mmproj_tensor_quant_predicate();
    std::puts("hearth_ai_common_test: ALL 8 TESTS PASSED");
    return 0;
}
