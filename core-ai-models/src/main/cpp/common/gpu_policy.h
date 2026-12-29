// Mobile UMA-aware GPU + ARM64 Multi-ISA compute planner & post-load offload verifier.
// Pure C++17 (zero Android/JNI dependencies) so host unit tests verify every branch.
#pragma once

#include <algorithm>
#include <cctype>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <sstream>
#include <string>

namespace hearth::ai {

// Must match Kotlin UnlimitedSvgComputeMode ordinal / wire IDs.
enum class ComputeMode : int {
    AUTO = 0,          // Smart UMA policy: Adreno OpenCL Full GPU (when safe) -> ARM64 CPU (MoE) / Vulkan (Dense)
    VULKAN_FULL = 1,   // Vulkan GPU all layers (falls cleanly to CPU if RAM cannot hold Full GPU)
    VULKAN_HYBRID = 2, // Legacy explicit Hybrid MoE option (dense layers GPU, routed experts CPU)
    OPENCL_ADRENO = 3, // Qualcomm Adreno OpenCL DP4A + MoE + XMEM (with .clbin binary cache)
    CPU_ONLY = 4,      // Pure ARM64 multi-ISA + Arm KleidiAI + Repack (zero GPU driver touch)
};

enum class BackendKind : int {
    CPU = 0,
    VULKAN = 1,
    OPENCL = 2,
};

enum class OffloadTier : int {
    CPU_MULTI_ISA = 0,
    HYBRID_MOE = 1,
    FULL_GPU = 2,
};

struct GpuDeviceCapability {
    bool available = false;
    std::string device_name;        // e.g. "Vulkan0" or "GPUOpenCL"
    std::string device_description; // e.g. "Adreno (TM) 830"
    int64_t free_mib = 0;
    int64_t total_mib = 0;
    int64_t max_alloc_mib = 0;      // 0 if unknown
    bool is_adreno = false;
    std::string unavailable_reason;
    bool is_adreno_8xx = false;     // Adreno 8xx / X1 / X2 (native OpenCL K-quant MoE kernels)
};

struct ComputePlanInput {
    ComputeMode requested = ComputeMode::AUTO;
    int64_t model_mib = 0;          // Main GGUF size in MiB
    int64_t projector_mib = 0;      // mmproj GGUF size in MiB (0 for text-only)
    int64_t sys_avail_mib = -1;     // /proc/meminfo MemAvailable in MiB (-1 if unknown)
    bool is_moe_model = false;      // True for deepseek2-ocr / Unlimited-SVG MoE
    bool uses_iq_quant = false;     // True for IQ4_XS (unsupported by ggml-opencl kernels)
    GpuDeviceCapability vulkan;
    GpuDeviceCapability opencl;
    bool uses_q8_or_q4_0_quant = false; // Q8_0/Q4_0 have general OpenCL MUL_MAT_ID on all Adrenos
};

struct ComputePlan {
    BackendKind backend = BackendKind::CPU;
    OffloadTier tier = OffloadTier::CPU_MULTI_ISA;
    int n_gpu_layers = 0;
    bool offload_moe_experts_to_cpu = false;
    bool vision_on_gpu = false;
    BackendKind vision_backend = BackendKind::CPU;
    std::string vision_device_description;
    std::string device_name;
    std::string device_description;
    std::string reason;

    const char *backend_label() const {
        switch (backend) {
            case BackendKind::VULKAN: return "VULKAN";
            case BackendKind::OPENCL: return "OPENCL";
            case BackendKind::CPU: default: return "CPU";
        }
    }

    const char *vision_backend_label() const {
        switch (vision_backend) {
            case BackendKind::VULKAN: return "VULKAN";
            case BackendKind::OPENCL: return "OPENCL";
            case BackendKind::CPU: default: return "CPU";
        }
    }

    const char *tier_label() const {
        switch (tier) {
            case OffloadTier::FULL_GPU: return "FULL_GPU";
            case OffloadTier::HYBRID_MOE: return "HYBRID_MOE";
            case OffloadTier::CPU_MULTI_ISA: default: return "CPU_MULTI_ISA";
        }
    }
};

// Regex matching routed MoE expert tensors in deepseek2 / deepseek2-ocr while keeping
// dense attention, norms, embeddings, router gates, and shared experts (*_shexp) on GPU.
inline constexpr const char *kMoeRoutedExpertsRegex = R"(\.ffn_.*_exps\.)";

inline ComputeMode parse_compute_mode(int raw) {
    switch (raw) {
        case 0: return ComputeMode::AUTO;
        case 1: return ComputeMode::VULKAN_FULL;
        case 2: return ComputeMode::VULKAN_HYBRID;
        case 3: return ComputeMode::OPENCL_ADRENO;
        case 4: return ComputeMode::CPU_ONLY;
        default: return ComputeMode::AUTO;
    }
}

inline const char *compute_mode_name(ComputeMode mode) {
    switch (mode) {
        case ComputeMode::AUTO: return "AUTO";
        case ComputeMode::VULKAN_FULL: return "VULKAN_FULL";
        case ComputeMode::VULKAN_HYBRID: return "VULKAN_HYBRID";
        case ComputeMode::OPENCL_ADRENO: return "OPENCL_ADRENO";
        case ComputeMode::CPU_ONLY: return "CPU_ONLY";
    }
    return "AUTO";
}

inline bool filename_uses_iq_quant(const std::string &path) {
    std::string lower = path;
    std::transform(lower.begin(), lower.end(), lower.begin(),
                   [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
    return lower.find("iq4_") != std::string::npos ||
           lower.find("iq3_") != std::string::npos ||
           lower.find("iq2_") != std::string::npos ||
           lower.find("iq1_") != std::string::npos;
}

inline bool filename_uses_q8_or_q4_0_quant(const std::string &path) {
    std::string lower = path;
    std::transform(lower.begin(), lower.end(), lower.begin(),
                   [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
    return lower.find("q8_0") != std::string::npos ||
           lower.find("q4_0") != std::string::npos;
}

// Detects Qualcomm Adreno 8xx / X1 / X2 GPUs (e.g. "Adreno (TM) 830", "QUALCOMM Adreno(TM) 830",
// "Adreno X1-85"), where ggml-opencl enables native K-quant MoE kernels (use_adreno_moe_kernels).
inline bool is_adreno_8xx_description(const std::string &desc) {
    if (desc.find("Adreno") == std::string::npos) return false;
    if (desc.find("X1-") != std::string::npos || desc.find("X2-") != std::string::npos) {
        return true;
    }
    const size_t pos = desc.find("Adreno");
    for (size_t i = pos + 6; i < desc.size(); ++i) {
        const unsigned char ch = static_cast<unsigned char>(desc[i]);
        if (std::isdigit(ch)) {
            return ch >= '8'; // Adreno 8xx, 9xx
        }
    }
    return false;
}

// Minimum free MemAvailable (MiB) required for Full GPU offload of a model on the chosen backend.
inline int64_t full_gpu_required_sys_mib(BackendKind kind, const ComputePlanInput &in) {
    if (in.is_moe_model) {
        // Vision projector is freed immediately after image encoding; KV + graph scratch ~260 MiB;
        // OpenCL stages one tensor at a time (~80 MiB peak transient).
        const int64_t os_reserve = (in.requested == ComputeMode::AUTO) ? 1350 : 1150;
        const int64_t overhead = (kind == BackendKind::OPENCL) ? 420 : 350;
        return in.model_mib + overhead + os_reserve;
    }
    const int64_t os_reserve = (in.requested == ComputeMode::AUTO) ? 1600 : 1250;
    const int64_t overhead = (kind == BackendKind::OPENCL) ? 500 : 380;
    return in.model_mib + in.projector_mib + overhead + os_reserve;
}

// Minimum free MemAvailable (MiB) required to safely run the vision projector on mobile GPU
// (freed immediately after SAM+CLIP encode for MoE models so decode has full RAM headroom).
inline int64_t vision_gpu_required_sys_mib(const ComputePlanInput &in, bool llm_on_gpu) {
    if (in.projector_mib <= 0) return 0;
    if (!in.is_moe_model) {
        return in.model_mib + in.projector_mib + 1200;
    }
    // 640px SAM+CLIP peak compute scratch is ~280 MiB (Q8_0) / ~340 MiB (F16), released right after encode.
    const int64_t vision_peak =
        (in.projector_mib <= 500) ? (in.projector_mib + 280) : (in.projector_mib + 340);
    if (llm_on_gpu) {
        return in.model_mib + 380 + vision_peak + 800;
    }
    // Hybrid GPU Vision + reclaimable mmap CPU MoE: only the transient vision tower holds VRAM.
    return vision_peak + 1450;
}

namespace detail {

// Effective safe memory budget for unswappable GPU allocations on unified-memory Android phones.
inline int64_t effective_gpu_budget_mib(const GpuDeviceCapability &gpu,
                                        int64_t sys_avail_mib,
                                        int64_t os_reserve_mib) {
    int64_t budget = gpu.free_mib > 0 ? gpu.free_mib : gpu.total_mib;
    if (sys_avail_mib > 0) {
        // Android 13-16 lmkd kills SystemUI/apps if unswappable GPU allocations exhaust MemAvailable.
        const int64_t sys_safe = std::max<int64_t>(0, sys_avail_mib - os_reserve_mib);
        budget = (budget > 0) ? std::min(budget, sys_safe) : sys_safe;
    }
    return budget;
}

// Attaches independent GPU Vision acceleration (OpenCL on Adreno, else Vulkan) when RAM safely fits
// the transient SAM+CLIP projector — even when the MoE LLM runs on ARM64 Multi-ISA CPU.
inline void attach_gpu_vision_if_safe(ComputePlan &plan,
                                      const ComputePlanInput &in,
                                      BackendKind preferred_gpu) {
    plan.vision_on_gpu = false;
    plan.vision_backend = BackendKind::CPU;
    plan.vision_device_description.clear();

    if (in.requested == ComputeMode::CPU_ONLY || in.projector_mib <= 0) {
        return;
    }
    const bool llm_on_gpu = (plan.backend != BackendKind::CPU);
    if (!in.is_moe_model) {
        if (llm_on_gpu) {
            plan.vision_on_gpu = true;
            plan.vision_backend = plan.backend;
            plan.vision_device_description = plan.device_description;
        }
        return;
    }

    const int64_t need_sys = vision_gpu_required_sys_mib(in, llm_on_gpu);
    if (in.sys_avail_mib > 0 && in.sys_avail_mib < need_sys) {
        return;
    }

    if (preferred_gpu == BackendKind::OPENCL && in.opencl.available && in.opencl.is_adreno) {
        plan.vision_on_gpu = true;
        plan.vision_backend = BackendKind::OPENCL;
        plan.vision_device_description = in.opencl.device_description;
    } else if (preferred_gpu == BackendKind::VULKAN && in.vulkan.available) {
        plan.vision_on_gpu = true;
        plan.vision_backend = BackendKind::VULKAN;
        plan.vision_device_description = in.vulkan.device_description;
    } else if (in.opencl.available && in.opencl.is_adreno) {
        plan.vision_on_gpu = true;
        plan.vision_backend = BackendKind::OPENCL;
        plan.vision_device_description = in.opencl.device_description;
    } else if (in.vulkan.available) {
        plan.vision_on_gpu = true;
        plan.vision_backend = BackendKind::VULKAN;
        plan.vision_device_description = in.vulkan.device_description;
    }
}

inline bool opencl_has_native_moe_kernels(const ComputePlanInput &in) {
    if (!in.opencl.available || !in.opencl.is_adreno || in.uses_iq_quant) return false;
    // ggml-opencl enables native K-quant MoE kernels on Adreno 8xx/X1/X2 (with E17 quirks off
    // per llama.cpp #33013), while Q8_0/Q4_0 have general MUL_MAT_ID kernels on all Adreno GPUs.
    const bool adreno_8xx =
        in.opencl.is_adreno_8xx || is_adreno_8xx_description(in.opencl.device_description);
    return adreno_8xx || in.uses_q8_or_q4_0_quant;
}

inline ComputePlan build_gpu_plan(
    BackendKind kind,
    const GpuDeviceCapability &gpu,
    const ComputePlanInput &in,
    bool force_hybrid,
    const std::string &extra_note = "") {
    ComputePlan plan;
    plan.backend = kind;
    plan.n_gpu_layers = 99;
    plan.device_name = gpu.device_name;
    plan.device_description = gpu.device_description;

    const bool is_auto = (in.requested == ComputeMode::AUTO);
    const int64_t os_reserve = in.is_moe_model
        ? (is_auto ? 1350 : 1150)
        : (is_auto ? 1600 : 1250);
    const int64_t budget = effective_gpu_budget_mib(gpu, in.sys_avail_mib, os_reserve);
    const int64_t full_needed = in.is_moe_model
        ? (in.model_mib + ((kind == BackendKind::OPENCL) ? 420 : 350))
        : (in.model_mib + in.projector_mib + ((kind == BackendKind::OPENCL) ? 500 : 380));
    const int64_t hybrid_needed = std::max<int64_t>(1100, (in.model_mib * 32) / 100 + 550);

    // Guard against Vulkan/OpenCL single-allocation caps if the driver reports a small max_alloc.
    const bool single_alloc_tight =
        in.is_moe_model && gpu.max_alloc_mib > 0 && gpu.max_alloc_mib < 768;

    if (in.is_moe_model) {
        if (force_hybrid) {
            if ((in.sys_avail_mib > 0 && in.sys_avail_mib < 2600) ||
                (budget > 0 && budget < hybrid_needed)) {
                ComputePlan cpu;
                cpu.backend = BackendKind::CPU;
                cpu.tier = OffloadTier::CPU_MULTI_ISA;
                attach_gpu_vision_if_safe(cpu, in, kind);
                cpu.reason = "Mobile RAM guard (" + std::to_string(in.sys_avail_mib) +
                             " MiB free); using mmap ARM64 Multi-ISA CPU to prevent LMK/freeze";
                return cpu;
            }
            plan.tier = OffloadTier::HYBRID_MOE;
            plan.offload_moe_experts_to_cpu = true;
            attach_gpu_vision_if_safe(plan, in, kind);
            plan.reason = plan.vision_on_gpu
                ? "Hybrid MoE: dense attention & vision on GPU; routed experts on ARM64 CPU"
                : "Hybrid MoE: dense attention & shared experts on GPU; routed experts & vision on ARM64 CPU";
        } else if (single_alloc_tight || (budget > 0 && budget < full_needed)) {
            // Never silently downgrade MoE LLM into slow 52-89 MiB Hybrid MoE (24 GPU<->CPU barriers/tok).
            // Keep MoE LLM on fast 40+ tok/s mmap ARM64 CPU AND still accelerate 401M SAM+CLIP Vision on GPU!
            ComputePlan cpu;
            cpu.backend = BackendKind::CPU;
            cpu.tier = OffloadTier::CPU_MULTI_ISA;
            attach_gpu_vision_if_safe(cpu, in, kind);
            if (single_alloc_tight) {
                cpu.reason = cpu.vision_on_gpu
                    ? ("GPU max-alloc cap too small for Full MoE; using " +
                       std::string(cpu.vision_backend_label()) + " GPU Vision + ARM64 CPU MoE")
                    : "GPU max-alloc cap too small for Full MoE; using faster ARM64 Multi-ISA CPU";
            } else {
                const int64_t need_sys = full_needed + os_reserve;
                cpu.reason = "Need ~" + std::to_string(need_sys) + " MiB free RAM for Full " +
                             std::string(plan.backend_label()) + " GPU (" +
                             std::to_string(in.sys_avail_mib) + " MiB free); using " +
                             (cpu.vision_on_gpu
                                  ? (std::string(cpu.vision_backend_label()) + " GPU Vision + ARM64 CPU MoE")
                                  : "faster mmap ARM64 Multi-ISA CPU");
            }
            if (!extra_note.empty()) {
                cpu.reason += " · " + extra_note;
            }
            return cpu;
        } else {
            plan.tier = OffloadTier::FULL_GPU;
            plan.offload_moe_experts_to_cpu = false;
            attach_gpu_vision_if_safe(plan, in, kind);
            plan.reason = plan.vision_on_gpu
                ? ("Full GPU offload (" + gpu.device_description + " · LLM + " +
                   std::string(plan.vision_backend_label()) + " GPU vision)")
                : ("Full GPU offload (" + gpu.device_description + "; multi-core CPU vision for RAM headroom)");
        }
    } else {
        // Dense models (e.g. D3 Edge ~770 MiB + 111 MiB Q8_0 vision): fall back cleanly to CPU
        // if UMA headroom cannot safely hold weights + vision + scratch without LMK pressure.
        if (budget > 0 && budget < full_needed && in.sys_avail_mib > 0) {
            ComputePlan cpu;
            cpu.backend = BackendKind::CPU;
            cpu.tier = OffloadTier::CPU_MULTI_ISA;
            cpu.vision_on_gpu = false;
            cpu.vision_backend = BackendKind::CPU;
            cpu.reason = "Mobile RAM guard (" + std::to_string(in.sys_avail_mib) +
                         " MiB free); using mmap ARM64 Multi-ISA CPU to prevent LMK/freeze";
            return cpu;
        }
        plan.tier = OffloadTier::FULL_GPU;
        plan.offload_moe_experts_to_cpu = false;
        attach_gpu_vision_if_safe(plan, in, kind);
        plan.reason = "Full GPU offload (" + gpu.device_description + ")";
    }

    if (!extra_note.empty()) {
        plan.reason += " · " + extra_note;
    }
    return plan;
}

} // namespace detail

inline ComputePlan plan_compute_offload(const ComputePlanInput &in) {
    if (in.requested == ComputeMode::CPU_ONLY) {
        ComputePlan cpu;
        cpu.backend = BackendKind::CPU;
        cpu.tier = OffloadTier::CPU_MULTI_ISA;
        cpu.reason = "User selected ARM64 Multi-ISA CPU + KleidiAI";
        return cpu;
    }

    if (in.requested == ComputeMode::VULKAN_HYBRID) {
        if (in.vulkan.available) {
            return detail::build_gpu_plan(BackendKind::VULKAN, in.vulkan, in, /*force_hybrid=*/true);
        }
        ComputePlan cpu;
        cpu.reason = "Vulkan unavailable (" + in.vulkan.unavailable_reason + "); using CPU";
        return cpu;
    }

    if (in.requested == ComputeMode::VULKAN_FULL) {
        if (in.vulkan.available) {
            return detail::build_gpu_plan(BackendKind::VULKAN, in.vulkan, in, /*force_hybrid=*/false);
        }
        ComputePlan cpu;
        cpu.reason = "Vulkan unavailable (" + in.vulkan.unavailable_reason + "); using CPU";
        return cpu;
    }

    if (in.requested == ComputeMode::OPENCL_ADRENO) {
        if (in.uses_iq_quant) {
            // ggml-opencl has no IQ4_XS kernels; prefer Vulkan Full GPU if it fits, else ARM64 CPU.
            if (in.vulkan.available) {
                return detail::build_gpu_plan(
                    BackendKind::VULKAN, in.vulkan, in, /*force_hybrid=*/false,
                    "IQ4_XS uses Vulkan shaders (OpenCL lacks IQ4_XS kernels)");
            }
            ComputePlan cpu;
            cpu.reason = "OpenCL lacks IQ4_XS kernels and Vulkan unavailable; using CPU";
            return cpu;
        }
        if (in.opencl.available && in.opencl.is_adreno) {
            return detail::build_gpu_plan(BackendKind::OPENCL, in.opencl, in, /*force_hybrid=*/false);
        }
        if (in.vulkan.available) {
            return detail::build_gpu_plan(
                BackendKind::VULKAN, in.vulkan, in, /*force_hybrid=*/false,
                "Adreno OpenCL unavailable (" + in.opencl.unavailable_reason + "); fell back to Vulkan");
        }
        ComputePlan cpu;
        cpu.reason = "Adreno OpenCL unavailable (" + in.opencl.unavailable_reason + "); using CPU";
        return cpu;
    }

    // ComputeMode::AUTO:
    if (in.is_moe_model) {
        // 1. Adreno 8xx (E17 quirks unlocked per llama.cpp #33013) or Q8_0/Q4_0 on Adreno 7xx:
        //    When phone RAM fits Full GPU OpenCL (~94% GPU, native cl_image L1 cache + MoE + FA),
        //    run Full OpenCL GPU + GPU Vision (zero display Vulkan contention!).
        if (detail::opencl_has_native_moe_kernels(in)) {
            const auto cl_plan =
                detail::build_gpu_plan(BackendKind::OPENCL, in.opencl, in, /*force_hybrid=*/false);
            if (cl_plan.backend == BackendKind::OPENCL && cl_plan.tier == OffloadTier::FULL_GPU) {
                return cl_plan;
            }
        }
        // 2. Tighter RAM (e.g. 2.5-3.7 GB free), IQ4_XS, Adreno 7xx K-quant, or Mali/Immortalis:
        //    Keep MoE LLM on reclaimable mmap ARM64 Multi-ISA CPU + KleidiAI (40+ tok/s decode)
        //    AND accelerate the compute-bound 401M SAM+CLIP Vision tower on GPU (auto-freed right
        //    after encoding so decode runs with zero VRAM pressure!).
        ComputePlan cpu;
        cpu.backend = BackendKind::CPU;
        cpu.tier = OffloadTier::CPU_MULTI_ISA;
        detail::attach_gpu_vision_if_safe(
            cpu, in, in.opencl.is_adreno ? BackendKind::OPENCL : BackendKind::VULKAN);
        if (cpu.vision_on_gpu) {
            cpu.reason = "Auto Hybrid: " + std::string(cpu.vision_backend_label()) + " GPU Vision (" +
                         cpu.vision_device_description + ") + 40+ tok/s ARM64 CPU MoE";
        } else {
            cpu.reason = "Auto Smart: ARM64 Multi-ISA CPU + KleidiAI (fastest 40+ tok/s MoE, zero UI lag)";
        }
        return cpu;
    }

    // Dense models (e.g. D3 Edge 770 MiB Q8_0 + 111 MiB Q8_0 vision):
    // Prefer Adreno OpenCL FULL_GPU on Adreno (smooth UI + native Q8_0 DP4A), then Vulkan FULL_GPU
    // on Mali/Immortalis/Xclipse (or IQ quants), then ARM64 Multi-ISA CPU + KleidiAI.
    if (in.opencl.available && in.opencl.is_adreno && !in.uses_iq_quant) {
        const auto cl_plan =
            detail::build_gpu_plan(BackendKind::OPENCL, in.opencl, in, /*force_hybrid=*/false);
        if (cl_plan.backend == BackendKind::OPENCL) {
            return cl_plan;
        }
    }
    if (in.vulkan.available) {
        return detail::build_gpu_plan(BackendKind::VULKAN, in.vulkan, in, /*force_hybrid=*/false);
    }

    ComputePlan cpu;
    cpu.backend = BackendKind::CPU;
    cpu.tier = OffloadTier::CPU_MULTI_ISA;
    cpu.reason = "No compatible GPU backend detected; using ARM64 Multi-ISA CPU + KleidiAI";
    return cpu;
}

struct OffloadTelemetry {
    int layers_offloaded = 0;
    int layers_total = 0;
    double gpu_model_mib = 0.0;
    double cpu_model_mib = 0.0;
    bool confirmed_gpu = false;

    double gpu_offload_pct() const {
        const double total = gpu_model_mib + cpu_model_mib;
        return (total > 1.0) ? (gpu_model_mib * 100.0 / total) : 0.0;
    }
};

// Parses llama.cpp's loader diagnostic lines ("offloaded X/Y layers to GPU" and
// "load_tensors: <buf> model buffer size = Z MiB") to independently confirm real GPU residency.
// Tracks CPU_Mapped (virtual mmap file span) separately from allocated CPU/CPU_REPACK buffers so
// overlapping mmap spans never double-count total CPU weight MiB.
inline OffloadTelemetry parse_offload_telemetry(
    const std::string &loader_logs,
    const std::string &expected_gpu_buffer_prefix) {
    OffloadTelemetry t;
    double cpu_mapped_mib = 0.0;
    double cpu_alloc_mib = 0.0;
    std::istringstream lines(loader_logs);
    std::string line;
    while (std::getline(lines, line)) {
        const size_t off_pos = line.find("offloaded ");
        if (off_pos != std::string::npos) {
            int placed = 0;
            int total = 0;
            if (std::sscanf(line.c_str() + off_pos, "offloaded %d/%d layers to GPU", &placed, &total) == 2 &&
                placed >= 0 && total > 0 && placed <= total) {
                t.layers_offloaded = placed;
                t.layers_total = total;
            }
        }
        const size_t lt_pos = line.find("load_tensors:");
        if (lt_pos != std::string::npos) {
            char buf_name[128] = {};
            double mib = 0.0;
            if (std::sscanf(line.c_str() + lt_pos,
                            "load_tensors: %127s model buffer size = %lf MiB",
                            buf_name, &mib) == 2 &&
                std::isfinite(mib) && mib > 0.0) {
                const std::string name(buf_name);
                const bool is_mapped = name.find("Mapped") != std::string::npos;
                const bool is_host_or_cpu =
                    name.find("CPU") != std::string::npos ||
                    name.find("_Host") != std::string::npos;
                if (is_host_or_cpu) {
                    if (is_mapped) {
                        cpu_mapped_mib = std::max(cpu_mapped_mib, mib);
                    } else {
                        cpu_alloc_mib += mib;
                    }
                } else if (!expected_gpu_buffer_prefix.empty() &&
                           name.rfind(expected_gpu_buffer_prefix, 0) == 0) {
                    t.gpu_model_mib += mib;
                }
            }
        }
    }
    t.cpu_model_mib = (cpu_mapped_mib > 0.0 && cpu_alloc_mib > 0.0)
        ? std::max(cpu_mapped_mib, cpu_alloc_mib)
        : (cpu_mapped_mib + cpu_alloc_mib);
    t.confirmed_gpu = (t.layers_offloaded > 0 && t.gpu_model_mib > 0.0);
    return t;
}

} // namespace hearth::ai
