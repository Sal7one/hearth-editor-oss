// Shared process-wide llama.cpp + ggml multi-backend bootstrap (ARM64 multi-ISA CPU +
// Vulkan 1.4 dynamic compute + Adreno OpenCL dynamic zero-DT_NEEDED compute), persistent
// OpenCL kernel cache wiring, unified log/offload telemetry capture, RAII C handles, and
// dynamic-DL-safe ggml threadpool with active-poll / idle-pause lifecycle.
#pragma once

#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <filesystem>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>

#ifdef __ANDROID__
#include <android/log.h>
#include <dlfcn.h>
#endif

#include "ggml-backend.h"
#include "ggml-cpu.h"
#include "llama.h"
#include "common.h"
#include "mtmd.h"
#include "mtmd-helper.h"
#include "stb/stb_image.h"
#include "cpu_topology.h"
#include "gpu_policy.h"

#if defined(HEARTH_OPENCL_ENABLED) && (defined(__ANDROID__) || defined(__linux__))
#include "opencl_loader.h"
#endif

namespace hearth::ai {

#ifndef HEARTH_LLAMA_REVISION
#define HEARTH_LLAMA_REVISION "unknown"
#endif

struct ModelDeleter { void operator()(llama_model *p) const { if (p) llama_model_free(p); } };
struct ContextDeleter { void operator()(llama_context *p) const { if (p) llama_free(p); } };
struct MtmdDeleter { void operator()(mtmd_context *p) const { if (p) mtmd_free(p); } };
struct BitmapDeleter { void operator()(mtmd_bitmap *p) const { if (p) mtmd_bitmap_free(p); } };
struct ChunksDeleter { void operator()(mtmd_input_chunks *p) const { if (p) mtmd_input_chunks_free(p); } };
struct SamplerDeleter { void operator()(llama_sampler *p) const { if (p) llama_sampler_free(p); } };
struct StbiDeleter { void operator()(unsigned char *p) const { if (p) stbi_image_free(p); } };

using ModelPtr = std::unique_ptr<llama_model, ModelDeleter>;
using ContextPtr = std::unique_ptr<llama_context, ContextDeleter>;
using MtmdPtr = std::unique_ptr<mtmd_context, MtmdDeleter>;
using BitmapPtr = std::unique_ptr<mtmd_bitmap, BitmapDeleter>;
using ChunksPtr = std::unique_ptr<mtmd_input_chunks, ChunksDeleter>;
using SamplerPtr = std::unique_ptr<llama_sampler, SamplerDeleter>;
using StbiPtr = std::unique_ptr<unsigned char, StbiDeleter>;

class LlamaRuntime {
public:
    struct BackendInfo {
        std::string cpu_variant = "static";
        std::string cpu_features;
        int variant_score = 0;
        bool dynamic_dl = false;
        bool kleidiai_compiled = false;
        bool repack_compiled = false;
        bool vulkan_compiled = false;
        bool opencl_compiled = false;
        std::string opencl_cache_dir;
    };

    static std::string &thread_error_buffer() {
        thread_local std::string error_buf;
        return error_buf;
    }

    static void clear_thread_error() {
        thread_error_buffer().clear();
    }

    static std::runtime_error make_failure(const std::string &operation) {
        const auto &err = thread_error_buffer();
        return std::runtime_error(err.empty() ? operation : operation + "\n" + err);
    }

    // Thread-local loader telemetry capture ("offloaded X/Y layers", "load_tensors: ... MiB").
    class ScopedLoaderLogCapture {
    public:
        ScopedLoaderLogCapture() {
            loader_log_active() = true;
            loader_log_buffer().clear();
        }
        ~ScopedLoaderLogCapture() {
            loader_log_active() = false;
        }
        const std::string &logs() const {
            return loader_log_buffer();
        }
        ScopedLoaderLogCapture(const ScopedLoaderLogCapture &) = delete;
        ScopedLoaderLogCapture &operator=(const ScopedLoaderLogCapture &) = delete;
    };

    // Must be called from Android before probing/loading OpenCL so cl-program-cache.cpp persists
    // compiled Adreno .clbin binaries across app launches (cold ~12s -> warm ~0.2s), and so any
    // persisted Flash-Attention E17 safety guard is applied before graph evaluation.
    static void configure_cache_dir(const std::string &base_cache_dir) {
        if (base_cache_dir.empty()) return;
        std::lock_guard<std::mutex> lock(gpu_mutex());
        const std::string cl_dir = base_cache_dir + "/hearth-cl-cache";
        std::error_code ec;
        std::filesystem::create_directories(std::filesystem::u8path(cl_dir), ec);
#if !defined(_WIN32)
        setenv("GGML_OPENCL_KERNEL_CACHE_DIR", cl_dir.c_str(), 1);
        const auto fa_guard = std::filesystem::u8path(base_cache_dir + "/.hearth-svg-opencl-fa-guard");
        if (std::filesystem::exists(fa_guard, ec)) {
            setenv("GGML_OPENCL_ADRENO_E17_FA_QUIRKS", "1", 1);
        } else {
            unsetenv("GGML_OPENCL_ADRENO_E17_FA_QUIRKS");
        }
#endif
        backend_info_storage().opencl_cache_dir = cl_dir;
    }

    static void set_opencl_e17_quirks(bool enable_quirks) {
#if !defined(_WIN32)
        setenv("GGML_OPENCL_ADRENO_E17_QUIRKS", enable_quirks ? "1" : "0", 1);
#else
        (void) enable_quirks;
#endif
    }

    static void set_opencl_e17_fa_quirks(bool enable_fa_quirks) {
#if !defined(_WIN32)
        setenv("GGML_OPENCL_ADRENO_E17_FA_QUIRKS", enable_fa_quirks ? "1" : "0", 1);
#else
        (void) enable_fa_quirks;
#endif
    }

    static bool opencl_e17_quirks_disabled() {
        const char *env = std::getenv("GGML_OPENCL_ADRENO_E17_QUIRKS");
        return env != nullptr && env[0] == '0';
    }

    static bool opencl_e17_fa_quirks_enabled() {
        const char *env = std::getenv("GGML_OPENCL_ADRENO_E17_FA_QUIRKS");
        return env != nullptr && env[0] == '1';
    }

    static const BackendInfo &ensure_initialized() {
        static std::once_flag once;
        std::call_once(once, [] {
            llama_log_set(capture_log, nullptr);
            mtmd_helper_log_set(capture_log, nullptr);
            init_cpu_backend_locked();
            llama_backend_init();
        });
        return backend_info_storage();
    }

    static void *active_cpu_dl_handle() {
        return cpu_dl_handle_storage();
    }

    // Lazily loads & probes dynamic Vulkan GPU backend (libggml-vulkan.so). Safe on every phone.
    static GpuDeviceCapability probe_vulkan() {
        ensure_initialized();
        std::lock_guard<std::mutex> lock(gpu_mutex());
        auto &cap = vulkan_cap_storage();
        if (vulkan_probed_storage()) return cap;
        vulkan_probed_storage() = true;

#if defined(HEARTH_VULKAN_ENABLED) && defined(GGML_BACKEND_DL) && defined(__ANDROID__)
        // Tune ggml-vulkan for Android mobile UMA GPUs BEFORE loading libggml-vulkan.so:
        // - 512 MiB suballocation blocks (clamped automatically by ggml-vulkan to max_memory_allocation_size)
        //   eliminates allocation fragmentation and keeps large tensors (output.weight / MoE experts) on GPU.
        // - 64 nodes per Vulkan submit (vs desktop 100, up from 16) prevents Adreno 830 KGSL power
        //   governor from downclocking between tiny command bursts while staying UI-preemptible.
        // - Disable bleeding-edge Vulkan extensions that trigger VK_ERROR_UNKNOWN in mobile
        //   proprietary shader compilers (Adreno QGLC / Mali / Imagination) while keeping native
        //   FP16 compute, 16-bit storage, and OpSDot MMQ prefill active.
        setenv("GGML_VK_SUBALLOCATION_BLOCK_SIZE", "536870912", 0);
        setenv("GGML_VK_MAX_NODES_PER_SUBMIT", "64", 0);
        setenv("GGML_VK_DISABLE_COOPMAT", "1", 0);
        setenv("GGML_VK_DISABLE_COOPMAT2", "1", 0);
        setenv("GGML_VK_DISABLE_BFLOAT16", "1", 0);
        setenv("GGML_VK_DISABLE_DOT2", "1", 0);
        setenv("GGML_VK_DISABLE_OCP_FP4", "1", 0);

        // Avoid probing if a Vulkan backend is already registered.
        ggml_backend_dev_t vk_dev = find_device_by_prefix("Vulkan");
        if (!vk_dev) {
            clear_thread_error();
            ggml_backend_reg_t reg = ggml_backend_load("libggml-vulkan.so");
            if (!reg) {
                cap.available = false;
                cap.unavailable_reason = "Could not load libggml-vulkan.so";
                return cap;
            }
            vk_dev = find_device_by_prefix("Vulkan");
        }
        if (!vk_dev) {
            cap.available = false;
            cap.unavailable_reason = "No compatible Vulkan 1.2+ compute GPU reported by driver";
            return cap;
        }
        populate_gpu_cap(vk_dev, cap);
        vulkan_dev_storage() = vk_dev;
        __android_log_print(
            ANDROID_LOG_INFO,
            "HearthAI",
            "Vulkan GPU ready: %s (%s, free=%lld MiB, total=%lld MiB)",
            cap.device_name.c_str(),
            cap.device_description.c_str(),
            static_cast<long long>(cap.free_mib),
            static_cast<long long>(cap.total_mib));
#else
        cap.available = false;
        cap.unavailable_reason = "Vulkan backend not compiled in this build";
#endif
        return cap;
    }

    // Lightweight Adreno OpenCL capability check for diagnostics UI: queries libOpenCL.so via
    // dlopen WITHOUT loading libggml-opencl.so or compiling OpenCL kernels until actually needed.
    static GpuDeviceCapability probe_opencl_info() {
        ensure_initialized();
        std::lock_guard<std::mutex> lock(gpu_mutex());
        if (opencl_probed_storage()) {
            return opencl_cap_storage();
        }
        GpuDeviceCapability cap;
#if defined(HEARTH_OPENCL_ENABLED) && defined(GGML_BACKEND_DL) && defined(__ANDROID__)
        const auto adreno = hearth::opencl::probe_adreno();
        cap.available = adreno.available;
        cap.is_adreno = adreno.available;
        if (adreno.available) {
            cap.device_name = "GPUOpenCL";
            cap.device_description = adreno.name;
            cap.is_adreno_8xx = is_adreno_8xx_description(adreno.name);
            if (adreno.global_mem_bytes > 0) {
                cap.total_mib = static_cast<int64_t>(adreno.global_mem_bytes / (1024u * 1024u));
            }
            if (adreno.max_alloc_bytes > 0) {
                cap.max_alloc_mib = static_cast<int64_t>(adreno.max_alloc_bytes / (1024u * 1024u));
            }
        } else {
            cap.unavailable_reason = adreno.reason;
        }
#else
        cap.available = false;
        cap.unavailable_reason = "Adreno OpenCL backend not compiled in this build";
#endif
        return cap;
    }

    // Executes a tiny 16-token prefill + 1-token decode pass on a newly initialized GPU context
    // to force lazy Vulkan/OpenCL compute pipeline compilation inside open(), catching any driver
    // shader rejection (e.g. VK_ERROR_UNKNOWN) immediately so automatic fallback can recover.
    static bool verify_gpu_compute_pipelines(
        llama_model *model,
        llama_context *ctx,
        std::string &err_out) {
        if (!model || !ctx) {
            err_out = "Null model or context during GPU pipeline verification";
            return false;
        }
        const llama_vocab *vocab = llama_model_get_vocab(model);
        if (!vocab) {
            err_out = "Missing vocabulary during GPU pipeline verification";
            return false;
        }
        const int32_t n_vocab = llama_vocab_n_tokens(vocab);
        llama_token tok = llama_vocab_bos(vocab);
        if (tok < 0 || tok >= n_vocab) {
            tok = (n_vocab > 0) ? 0 : LLAMA_TOKEN_NULL;
        }
        if (tok == LLAMA_TOKEN_NULL) {
            return true;
        }

        auto clear_mem = [ctx]() {
            if (auto mem = llama_get_memory(ctx)) {
                llama_memory_clear(mem, true);
            }
        };

        clear_thread_error();
        try {
            clear_mem();

            // Pass 1: 16-token batch (> mul_mat_vec_max_cols=8) verifies prefill mul_mm/mul_mmq/FA.
            {
                constexpr int kPrefillProbeTokens = 16;
                common_batch batch16(ctx);
                for (int i = 0; i < kPrefillProbeTokens; ++i) {
                    if (batch16.add(tok, i, 0, i == kPrefillProbeTokens - 1) < 0) {
                        err_out = "Failed building GPU prefill verification batch";
                        return false;
                    }
                }
                if (llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch16.get()) != 0) {
                    err_out = make_failure("GPU prefill pipeline verification failed").what();
                    clear_mem();
                    return false;
                }
            }
            clear_mem();

            // Pass 2: 1-token batch verifies decode mul_mat_vec / mul_mat_vec_id / topk_moe / lm_head.
            {
                common_batch batch1(ctx);
                if (batch1.add(tok, 0, 0, true) < 0) {
                    err_out = "Failed building GPU decode verification batch";
                    return false;
                }
                if (llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch1.get()) != 0) {
                    err_out = make_failure("GPU decode pipeline verification failed").what();
                    clear_mem();
                    return false;
                }
            }
            clear_mem();
            return true;
        } catch (const std::exception &e) {
            clear_mem();
            err_out = e.what();
            return false;
        } catch (...) {
            clear_mem();
            err_out = "Unknown exception during GPU compute pipeline verification";
            return false;
        }
    }

    // Lazily probes & loads dynamic Adreno OpenCL backend (libggml-opencl.so) with zero DT_NEEDED
    // on vendor libOpenCL.so. Never loads libggml-opencl.so unless an Adreno GPU with FP16 is verified.
    static GpuDeviceCapability probe_opencl() {
        ensure_initialized();
        std::lock_guard<std::mutex> lock(gpu_mutex());
        auto &cap = opencl_cap_storage();
        if (opencl_probed_storage()) return cap;
        opencl_probed_storage() = true;

#if defined(HEARTH_OPENCL_ENABLED) && defined(GGML_BACKEND_DL) && defined(__ANDROID__)
        const auto adreno = hearth::opencl::probe_adreno();
        if (!adreno.available) {
            cap.available = false;
            cap.unavailable_reason = adreno.reason;
            return cap;
        }
        // Match upstream llama.cpp PR #33013: disable Adreno E17 compiler quirks by default on
        // Adreno 8xx / X1 / X2 so native K-quant MoE kernels (Q5_K/Q4_K/Q6_K) and OpenCL Flash
        // Attention stay on GPU instead of falling 75% of MoE weights back to CPU.
        if (is_adreno_8xx_description(adreno.name)) {
            setenv("GGML_OPENCL_ADRENO_E17_QUIRKS", "0", 0);
        }
        try {
            ggml_backend_dev_t cl_dev = find_device_by_prefix("GPUOpenCL");
            if (!cl_dev) {
                clear_thread_error();
                ggml_backend_reg_t reg = ggml_backend_load("libggml-opencl.so");
                if (!reg) {
                    cap.available = false;
                    cap.unavailable_reason = "Could not load libggml-opencl.so";
                    return cap;
                }
                cl_dev = find_device_by_prefix("GPUOpenCL");
            }
            if (!cl_dev) {
                cap.available = false;
                cap.unavailable_reason = "OpenCL backend registered no Adreno GPU device";
                return cap;
            }
            populate_gpu_cap(cl_dev, cap);
            cap.is_adreno = true;
            if (cap.device_description.empty()) {
                cap.device_description = adreno.name;
            }
            cap.is_adreno_8xx = is_adreno_8xx_description(cap.device_description);
            if (adreno.max_alloc_bytes > 0) {
                cap.max_alloc_mib = static_cast<int64_t>(adreno.max_alloc_bytes / (1024u * 1024u));
            }
            if (cap.total_mib <= 0 && adreno.global_mem_bytes > 0) {
                cap.total_mib = static_cast<int64_t>(adreno.global_mem_bytes / (1024u * 1024u));
            }
            opencl_dev_storage() = cl_dev;
            __android_log_print(
                ANDROID_LOG_INFO,
                "HearthAI",
                "Adreno OpenCL GPU ready: %s (%s, total=%lld MiB, maxAlloc=%lld MiB, cache=%s)",
                cap.device_name.c_str(),
                cap.device_description.c_str(),
                static_cast<long long>(cap.total_mib),
                static_cast<long long>(cap.max_alloc_mib),
                backend_info_storage().opencl_cache_dir.c_str());
        } catch (const std::exception &e) {
            cap.available = false;
            cap.unavailable_reason = e.what();
        } catch (...) {
            cap.available = false;
            cap.unavailable_reason = "OpenCL GPU initialization threw an unknown error";
        }
#else
        cap.available = false;
        cap.unavailable_reason = "Adreno OpenCL backend not compiled in this build";
#endif
        return cap;
    }

    static ggml_backend_dev_t device_for_backend(BackendKind kind) {
        ensure_initialized();
        switch (kind) {
            case BackendKind::VULKAN:
                probe_vulkan();
                return vulkan_dev_storage();
            case BackendKind::OPENCL:
                probe_opencl();
                return opencl_dev_storage();
            case BackendKind::CPU:
            default:
                return ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU);
        }
    }

    static ggml_backend_dev_t cpu_device() {
        ensure_initialized();
        return ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU);
    }

private:
    static std::mutex &gpu_mutex() {
        static std::mutex m;
        return m;
    }

    static BackendInfo &backend_info_storage() {
        static BackendInfo info;
        return info;
    }

    static void *&cpu_dl_handle_storage() {
        static void *handle = nullptr;
        return handle;
    }

    static bool &vulkan_probed_storage() {
        static bool v = false;
        return v;
    }

    static bool &opencl_probed_storage() {
        static bool v = false;
        return v;
    }

    static GpuDeviceCapability &vulkan_cap_storage() {
        static GpuDeviceCapability c;
        return c;
    }

    static GpuDeviceCapability &opencl_cap_storage() {
        static GpuDeviceCapability c;
        return c;
    }

    static ggml_backend_dev_t &vulkan_dev_storage() {
        static ggml_backend_dev_t d = nullptr;
        return d;
    }

    static ggml_backend_dev_t &opencl_dev_storage() {
        static ggml_backend_dev_t d = nullptr;
        return d;
    }

    static bool &loader_log_active() {
        thread_local bool active = false;
        return active;
    }

    static std::string &loader_log_buffer() {
        thread_local std::string buf;
        return buf;
    }

    static ggml_backend_dev_t find_device_by_prefix(const char *prefix) {
        const size_t n = ggml_backend_dev_count();
        const size_t plen = std::strlen(prefix);
        for (size_t i = 0; i < n; ++i) {
            ggml_backend_dev_t dev = ggml_backend_dev_get(i);
            if (!dev) continue;
            const auto dtype = ggml_backend_dev_type(dev);
            if (dtype != GGML_BACKEND_DEVICE_TYPE_GPU && dtype != GGML_BACKEND_DEVICE_TYPE_IGPU) {
                continue;
            }
            const char *name = ggml_backend_dev_name(dev);
            if (name && std::strncmp(name, prefix, plen) == 0) {
                return dev;
            }
        }
        return nullptr;
    }

    static void populate_gpu_cap(ggml_backend_dev_t dev, GpuDeviceCapability &cap) {
        ggml_backend_dev_props props{};
        ggml_backend_dev_get_props(dev, &props);
        size_t mem_free = 0;
        size_t mem_total = 0;
        ggml_backend_dev_memory(dev, &mem_free, &mem_total);
        cap.available = true;
        cap.device_name = props.name ? props.name : "";
        cap.device_description = props.description ? props.description : "";
        cap.free_mib = static_cast<int64_t>(mem_free / (1024u * 1024u));
        cap.total_mib = static_cast<int64_t>(mem_total / (1024u * 1024u));
        cap.is_adreno = cap.device_description.find("Adreno") != std::string::npos;
        cap.is_adreno_8xx = is_adreno_8xx_description(cap.device_description);
    }

    static void capture_log(ggml_log_level level, const char *text, void *) {
        if (!text) return;
        static const bool verbose = std::getenv("HEARTH_D3_LOG") != nullptr;
        if (verbose) std::fputs(text, stderr);
        if (loader_log_active()) {
            auto &lbuf = loader_log_buffer();
            if (std::strstr(text, "offloaded ") != nullptr ||
                std::strstr(text, "load_tensors:") != nullptr) {
                lbuf.append(text);
                if (lbuf.size() > 16384) {
                    lbuf.erase(0, lbuf.size() - 16384);
                }
            }
        }
        if (level == GGML_LOG_LEVEL_ERROR) {
            auto &buf = thread_error_buffer();
            buf.append(text);
            if (buf.size() > 4096) {
                buf.erase(0, buf.size() - 4096);
            }
        }
#ifdef __ANDROID__
        if (level == GGML_LOG_LEVEL_ERROR || level == GGML_LOG_LEVEL_WARN) {
            __android_log_write(
                level == GGML_LOG_LEVEL_ERROR ? ANDROID_LOG_ERROR : ANDROID_LOG_WARN,
                "HearthAI",
                text);
        }
#endif
    }

    static void init_cpu_backend_locked() {
        auto &info = backend_info_storage();
#ifdef GGML_USE_CPU_KLEIDIAI
        info.kleidiai_compiled = true;
#endif
#ifdef GGML_USE_CPU_REPACK
        info.repack_compiled = true;
#endif
#ifdef HEARTH_KLEIDIAI_ENABLED
        info.kleidiai_compiled = true;
#endif
#ifdef HEARTH_REPACK_ENABLED
        info.repack_compiled = true;
#endif
#ifdef HEARTH_VULKAN_ENABLED
        info.vulkan_compiled = true;
#endif
#ifdef HEARTH_OPENCL_ENABLED
        info.opencl_compiled = true;
#endif

#if defined(GGML_BACKEND_DL)
        info.dynamic_dl = true;
#if defined(__ANDROID__) && defined(__aarch64__)
        static constexpr const char *kVariants[] = {
            "libggml-cpu-android_armv9.2_2.so", // DOTPROD + FP16 + I8MM + SVE + SVE2 + SME
            "libggml-cpu-android_armv9.2_1.so", // DOTPROD + FP16 + I8MM + SVE + SME
            "libggml-cpu-android_armv9.0_1.so", // DOTPROD + FP16 + I8MM + SVE2
            "libggml-cpu-android_armv8.6_1.so", // DOTPROD + FP16 + I8MM
            "libggml-cpu-android_armv8.2_2.so", // DOTPROD + FP16
            "libggml-cpu-android_armv8.2_1.so", // DOTPROD
            "libggml-cpu-android_armv8.0_1.so", // Baseline ARMv8.0 NEON
        };
        using ScoreFn = int (*)();
        int best_score = 0;
        const char *best_soname = nullptr;
        for (const char *soname : kVariants) {
            void *h = dlopen(soname, RTLD_NOW | RTLD_LOCAL);
            if (!h) continue;
            auto score_fn = reinterpret_cast<ScoreFn>(dlsym(h, "ggml_backend_score"));
            const int s = score_fn ? score_fn() : 1;
            dlclose(h);
            if (s > best_score) {
                best_score = s;
                best_soname = soname;
            }
        }
        if (best_soname) {
            ggml_backend_reg_t reg = ggml_backend_load(best_soname);
            if (reg) {
                info.cpu_variant = best_soname;
                info.variant_score = best_score;
                cpu_dl_handle_storage() = dlopen(best_soname, RTLD_NOW | RTLD_LOCAL | RTLD_NOLOAD);
                __android_log_print(
                    ANDROID_LOG_INFO,
                    "HearthAI",
                    "Selected ARM64 ggml CPU backend %s (score=%d)",
                    best_soname,
                    best_score);
            }
        }
#endif
        if (ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU) == nullptr) {
            ggml_backend_load_all();
            if (info.cpu_variant == "static") {
                info.cpu_variant = "dynamic-fallback";
            }
        }
#else
        info.dynamic_dl = false;
        info.cpu_variant = "static-arm64";
#endif

        if (auto *dev = ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU)) {
            if (auto *reg = ggml_backend_dev_backend_reg(dev)) {
                auto get_feats = reinterpret_cast<ggml_backend_get_features_t>(
                    ggml_backend_reg_get_proc_address(reg, "ggml_backend_get_features"));
                if (get_feats) {
                    if (const auto *feats = get_feats(reg)) {
                        std::string joined;
                        for (size_t i = 0; feats[i].name != nullptr; ++i) {
                            if (feats[i].value && std::strcmp(feats[i].value, "1") == 0) {
                                if (!joined.empty()) joined += ' ';
                                joined += feats[i].name;
                            }
                        }
                        info.cpu_features = joined;
                    }
                }
            }
        }
    }
};

// Dynamic-backend-safe wrapper around ggml_threadpool that works identically with both
// GGML_BACKEND_DL=ON (resolved via ggml_backend_reg_get_proc_address + dlsym) and static builds.
class ThreadPool {
public:
    ThreadPool() = default;

    explicit ThreadPool(const ggml_threadpool_params &params) {
        init(params);
    }

    ~ThreadPool() {
        reset();
    }

    ThreadPool(const ThreadPool &) = delete;
    ThreadPool &operator=(const ThreadPool &) = delete;

    bool init(const ggml_threadpool_params &params) {
        reset();
        auto *cpu_dev = ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU);
        if (!cpu_dev) return false;
        auto *reg = ggml_backend_dev_backend_reg(cpu_dev);
        if (!reg) return false;

        auto new_fn = reinterpret_cast<decltype(&ggml_threadpool_new)>(
            ggml_backend_reg_get_proc_address(reg, "ggml_threadpool_new"));
        free_fn_ = reinterpret_cast<decltype(&ggml_threadpool_free)>(
            ggml_backend_reg_get_proc_address(reg, "ggml_threadpool_free"));
        if (!new_fn || !free_fn_) return false;

#if defined(GGML_BACKEND_DL) && defined(__ANDROID__)
        if (void *h = LlamaRuntime::active_cpu_dl_handle()) {
            pause_fn_ = reinterpret_cast<decltype(&ggml_threadpool_pause)>(
                dlsym(h, "ggml_threadpool_pause"));
            resume_fn_ = reinterpret_cast<decltype(&ggml_threadpool_resume)>(
                dlsym(h, "ggml_threadpool_resume"));
        }
#elif !defined(GGML_BACKEND_DL)
        pause_fn_ = &ggml_threadpool_pause;
        resume_fn_ = &ggml_threadpool_resume;
#endif

        ggml_threadpool_params copy = params;
        if (copy.paused && (!pause_fn_ || !resume_fn_)) {
            copy.paused = false;
            copy.poll = 0;
        }
        pool_ = new_fn(&copy);
        return pool_ != nullptr;
    }

    void reset() {
        if (pool_ && free_fn_) {
            free_fn_(pool_);
        }
        pool_ = nullptr;
    }

    ggml_threadpool *get() const { return pool_; }
    explicit operator bool() const { return pool_ != nullptr; }

    void resume() const {
        if (pool_ && resume_fn_) resume_fn_(pool_);
    }

    void pause() const {
        if (pool_ && pause_fn_) pause_fn_(pool_);
    }

    bool supports_pause_resume() const {
        return pause_fn_ != nullptr && resume_fn_ != nullptr;
    }

    class ScopedActive {
    public:
        explicit ScopedActive(const ThreadPool &pool) : pool_(pool) {
            pool_.resume();
        }
        ~ScopedActive() {
            pool_.pause();
        }
        ScopedActive(const ScopedActive &) = delete;
        ScopedActive &operator=(const ScopedActive &) = delete;
    private:
        const ThreadPool &pool_;
    };

private:
    ggml_threadpool *pool_ = nullptr;
    decltype(&ggml_threadpool_free) free_fn_ = nullptr;
    decltype(&ggml_threadpool_pause) pause_fn_ = nullptr;
    decltype(&ggml_threadpool_resume) resume_fn_ = nullptr;
};

} // namespace hearth::ai
