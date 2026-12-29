// On-device baidu/Unlimited-SVG session built on Hearth's reusable native AI core layer:
// - Dynamic ARM64 ISA variant selection (armv8.0 .. armv8.6+i8mm .. armv9.2+sme) + Arm KleidiAI
// - Dynamic Vulkan 1.4 compute (OpSDot + KHR_cooperative_matrix) & Adreno OpenCL DP4A/MoE/XMEM
// - UMA-aware 3-tier offload: Full GPU -> Hybrid MoE (routed experts on CPU) -> ARM64 Multi-ISA CPU
// - Safe GPU vision projector with automatic CPU-vision fallback on exotic drivers
// - KV-cache vision prefix reuse (same image re-vectorize / temp tweak skips 401M SAM+CLIP encode!)
// - Streaming multi-threaded F16 -> Q8_0 mmproj quantizer + 3-stage on-device hardware benchmark
#include "svg_session.h"

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <mutex>
#include <stdexcept>
#include <string>
#include <vector>

#ifdef __ANDROID__
#include <android/log.h>
#endif

#include "llama.h"
#include "common.h"
#include "json.h"
#include "mtmd.h"
#include "mtmd-helper.h"
#include "stb/stb_image.h"

#include "common/cpu_topology.h"
#include "common/gpu_policy.h"
#include "common/llama_runtime.h"
#include "common/mmproj_quantizer.h"
#include "common/svg_stream_guard.h"
#include "common/vision_resize.h"

namespace hearth::svg {
namespace {

using json = common_json;
using Clock = std::chrono::steady_clock;

constexpr int kDefaultContext = 16384;
constexpr int kMinContext = 4096;
constexpr int kMaxContext = 24576;
constexpr int kBatchSize = 256;
constexpr int kUbatchSize = 128;
constexpr int kMaxPngBytes = 24 * 1024 * 1024;
constexpr size_t kMaxSvgChars = 1024 * 1024;
constexpr int kBenchmarkDecodeTokens = 64;
constexpr int64_t kMinSafeFreeRamMiB = 1350;

double elapsed_ms(Clock::time_point since) {
    return std::chrono::duration<double, std::milli>(Clock::now() - since).count();
}

uint64_t fnv1a_64(const unsigned char *data, size_t len) {
    uint64_t h = 14695981039346656037ULL;
    for (size_t i = 0; i < len; ++i) {
        h ^= static_cast<uint64_t>(data[i]);
        h *= 1099511628211ULL;
    }
    return h;
}

int64_t file_size_mib(const std::string &path) {
    std::error_code ec;
    const auto sz = std::filesystem::file_size(std::filesystem::u8path(path), ec);
    if (ec) return 0;
    return static_cast<int64_t>((sz + (1024u * 1024u - 1u)) / (1024u * 1024u));
}

void validate_gguf_header(const std::string &path, const char *label) {
    if (path.empty() || path.find('\0') != std::string::npos) {
        throw std::runtime_error(std::string("Invalid ") + label + " path");
    }
    std::ifstream file(path, std::ios::binary);
    if (!file) {
        throw std::runtime_error(std::string("Cannot open ") + label + " file");
    }
    char magic[4] = {};
    file.read(magic, 4);
    if (file.gcount() != 4 || std::memcmp(magic, "GGUF", 4) != 0) {
        throw std::runtime_error(std::string(label) + " is not a valid GGUF file");
    }
}

json gpu_cap_json(const hearth::ai::GpuDeviceCapability &cap) {
    json out = json::object();
    out["available"] = cap.available;
    out["deviceName"] = cap.device_name;
    out["description"] = cap.device_description;
    out["freeMiB"] = cap.free_mib;
    out["totalMiB"] = cap.total_mib;
    out["maxAllocMiB"] = cap.max_alloc_mib;
    out["isAdreno"] = cap.is_adreno;
    if (!cap.unavailable_reason.empty()) {
        out["reason"] = cap.unavailable_reason;
    }
    return out;
}

json topology_json(const hearth::ai::CpuTopology &topo,
                   const hearth::ai::LlamaRuntime::BackendInfo &backend,
                   const hearth::ai::GpuDeviceCapability *vk_cap = nullptr,
                   const hearth::ai::GpuDeviceCapability *ocl_cap = nullptr) {
    json perf = json::array();
    for (int id : topo.perf_cores) perf.push_back(id);
    json out = json::object();
    out["runtime"] = "llama.cpp " HEARTH_LLAMA_REVISION;
    out["cpuVariant"] = backend.cpu_variant;
    out["variantScore"] = backend.variant_score;
    out["cpuFeatures"] = backend.cpu_features;
    out["armIsa"] = topo.isa.summary();
    out["kleidiai"] = backend.kleidiai_compiled;
    out["repack"] = backend.repack_compiled;
    out["dynamicDl"] = backend.dynamic_dl;
    out["vulkanCompiled"] = backend.vulkan_compiled;
    out["openclCompiled"] = backend.opencl_compiled;
    out["openclCacheDir"] = backend.opencl_cache_dir;
    out["totalCores"] = topo.total_cores;
    out["perfCores"] = perf;
    out["recommendedThreads"] = hearth::ai::recommended_perf_threads(topo);
    out["recommendedVisionThreads"] = hearth::ai::recommended_vision_threads(topo);
    out["memAvailableMiB"] = hearth::ai::read_mem_available_mib();
    if (vk_cap) out["vulkan"] = gpu_cap_json(*vk_cap);
    if (ocl_cap) out["opencl"] = gpu_cap_json(*ocl_cap);
    return out;
}

// Generates a crisp deterministic 640x640 RGB geometric vector test image (rings, gradient,
// diagonal stripes, diamond) in C++ for reproducible on-device vision + MoE benchmarking.
std::vector<uint8_t> generate_synthetic_benchmark_rgb(int side) {
    std::vector<uint8_t> rgb(static_cast<size_t>(side) * static_cast<size_t>(side) * 3u);
    const float cx = side * 0.5f;
    const float cy = side * 0.5f;
    const float r_outer = side * 0.36f;
    const float r_inner = side * 0.22f;
    const float diamond_r = side * 0.14f;

    for (int y = 0; y < side; ++y) {
        const float dy = static_cast<float>(y) - cy;
        const float fy = static_cast<float>(y) / static_cast<float>(side);
        for (int x = 0; x < side; ++x) {
            const float dx = static_cast<float>(x) - cx;
            const float fx = static_cast<float>(x) / static_cast<float>(side);
            const float dist = std::sqrt(dx * dx + dy * dy);
            const float manhattan = std::fabs(dx) + std::fabs(dy);

            // Deep slate-indigo gradient backdrop
            uint8_t r = static_cast<uint8_t>(22 + 28 * fx);
            uint8_t g = static_cast<uint8_t>(28 + 34 * fy);
            uint8_t b = static_cast<uint8_t>(48 + 46 * (1.0f - fy));

            // Diagonal geometric ribbon in corner
            if (((x + y) / 48) % 2 == 0 && x < side / 3 && y < side / 3) {
                r = 62; g = 132; b = 224;
            }
            // Outer warm amber ring
            if (dist <= r_outer && dist >= r_inner) {
                r = 238; g = 166; b = 48;
            } else if (dist < r_inner) {
                r = 28; g = 92; b = 128;
            }
            // Crisp white central diamond emblem
            if (manhattan <= diamond_r) {
                r = 248; g = 246; b = 240;
            }
            const size_t idx = (static_cast<size_t>(y) * static_cast<size_t>(side) + static_cast<size_t>(x)) * 3u;
            rgb[idx] = r;
            rgb[idx + 1] = g;
            rgb[idx + 2] = b;
        }
    }
    return rgb;
}

// Extracts the last text token from tokenized mtmd chunks so KV prefix reuse can truncate
// generated tokens and refresh logits with a single 5 ms decode pass.
bool extract_last_prompt_token(const mtmd_input_chunks *chunks, llama_token &out_tok) {
    if (!chunks) return false;
    const size_t n_chunks = mtmd_input_chunks_size(chunks);
    if (n_chunks == 0) return false;
    const mtmd_input_chunk *last = mtmd_input_chunks_get(chunks, n_chunks - 1);
    if (!last || mtmd_input_chunk_get_type(last) != MTMD_INPUT_CHUNK_TYPE_TEXT) return false;
    size_t n_tok = 0;
    const llama_token *toks = mtmd_input_chunk_get_tokens_text(last, &n_tok);
    if (!toks || n_tok == 0) return false;
    out_tok = toks[n_tok - 1];
    return true;
}

} // namespace

void configure_cache_dir(const std::string &cache_dir) {
    hearth::ai::LlamaRuntime::configure_cache_dir(cache_dir);
}

std::string runtime_diagnostics_json() {
    const auto &backend = hearth::ai::LlamaRuntime::ensure_initialized();
    const auto topo = hearth::ai::detect_cpu_topology();
    const auto vk = hearth::ai::LlamaRuntime::probe_vulkan();
    const auto ocl = hearth::ai::LlamaRuntime::probe_opencl_info();
    return topology_json(topo, backend, &vk, &ocl).dump();
}

std::string inspect_projector_json(const std::string &projector_path) {
    const auto info = hearth::ai::inspect_mmproj_file(projector_path);
    json out = json::object();
    out["valid"] = info.valid;
    out["fileBytes"] = info.file_bytes;
    out["totalTensors"] = info.total_tensors;
    out["quantizableF16Tensors"] = info.quantizable_f16_tensors;
    out["q8Tensors"] = info.q8_tensors;
    out["estimatedQ8Bytes"] = info.estimated_q8_bytes;
    out["projectorType"] = info.projector_type;
    out["dominantDtype"] = info.dominant_dtype;
    out["alreadyOptimized"] = info.already_optimized;
    return out.dump();
}

std::string quantize_projector_q8_json(const std::string &input_path,
                                       const std::string &output_path,
                                       int threads,
                                       const QuantizeProgressCallback &on_progress) {
    const auto topo = hearth::ai::detect_cpu_topology();
    const int eff_threads = hearth::ai::recommended_perf_threads(topo, threads);
    hearth::ai::ScopedBigCoreAffinity affinity(topo.perf_cores);
    const auto res = hearth::ai::quantize_mmproj_to_q8_0(input_path, output_path, eff_threads, on_progress);
    json out = json::object();
    out["inputBytes"] = res.input_bytes;
    out["outputBytes"] = res.output_bytes;
    out["quantizedTensors"] = res.quantized_tensors;
    out["keptTensors"] = res.kept_tensors;
    out["elapsedMs"] = res.elapsed_ms;
    out["savedBytes"] = std::max<int64_t>(0, res.input_bytes - res.output_bytes);
    return out.dump();
}

struct SvgSession::Impl {
    hearth::ai::CpuTopology topology;
    hearth::ai::ComputeMode requested_mode = hearth::ai::ComputeMode::AUTO;
    hearth::ai::ComputePlan active_plan;
    hearth::ai::OffloadTelemetry offload_telemetry;
    ggml_backend_dev_t active_gpu_dev = nullptr;
    ggml_backend_dev_t vision_gpu_dev = nullptr;

    hearth::ai::ModelPtr model;
    // Declared BEFORE context so C++ destroys context before pools, plus explicit detach in ~Impl().
    hearth::ai::ThreadPool workers;
    hearth::ai::ThreadPool workers_batch;
    hearth::ai::ContextPtr context;
    hearth::ai::MtmdPtr cached_projector;

    std::string model_path;
    std::string projector_path;
    std::string architecture;
    std::string projector_dtype = "F16";
    int64_t projector_mib = 800;
    int threads = 4;
    int vision_threads = 4;
    int requested_n_ctx = kDefaultContext;
    int n_ctx = kDefaultContext;

    // Vision backend safety flag: starts from plan.vision_on_gpu, falls back cleanly to CPU
    // if any mobile GPU driver rejects a deepseekocr vision op.
    bool vision_on_gpu = false;
    bool vision_gpu_fallback = false;
    std::string vision_backend_label = "CPU";
    double last_vision_only_ms = 0.0;
    double last_llm_prefill_ms = 0.0;

    // KV-cache vision prefix reuse state (skips 401M SAM+CLIP vision encode on same image!)
    bool kv_prefix_valid = false;
    uint64_t cached_png_hash = 0;
    size_t cached_png_size = 0;
    int cached_vision_side = 0;
    llama_pos cached_n_past = 0;
    size_t cached_prompt_tokens = 0;
    llama_token cached_last_token = 0;

    // Live KV-cache continuation state (resumes paused/token-limited SVG traces in ~25 ms
    // with ZERO vision re-encode and ZERO SVG prefix re-prefill!)
    bool cont_valid = false;
    uint64_t cont_png_hash = 0;
    size_t cont_png_size = 0;
    int cont_vision_side = 0;
    llama_pos cont_n_past = 0;
    bool cont_has_pending_token = false;
    llama_token cont_pending_token = 0;
    int cont_total_tokens = 0;
    std::string cont_accumulated;

    std::mutex run;
    std::atomic<uint64_t> active{0};
    std::atomic<uint64_t> cancelled_id{0};
    std::atomic<uint64_t> keep_early_id{0};
    std::atomic<bool> stop{false};
    std::atomic<bool> keep_early{false};
    std::atomic<bool> closing{false};

    ~Impl() {
        cached_projector.reset();
        if (context) {
            llama_detach_threadpool(context.get());
        }
        context.reset();
        workers_batch.reset();
        workers.reset();
    }

    void invalidate_continuation() {
        cont_valid = false;
        cont_png_hash = 0;
        cont_png_size = 0;
        cont_vision_side = 0;
        cont_n_past = 0;
        cont_has_pending_token = false;
        cont_pending_token = 0;
        cont_total_tokens = 0;
        cont_accumulated.clear();
    }

    void invalidate_kv_prefix() {
        kv_prefix_valid = false;
        cached_png_hash = 0;
        cached_png_size = 0;
        cached_vision_side = 0;
        cached_n_past = 0;
        cached_prompt_tokens = 0;
        invalidate_continuation();
    }

    bool aborted() const {
        return closing.load(std::memory_order_relaxed) || stop.load(std::memory_order_relaxed);
    }

    void check_cancelled() const {
        if (closing.load(std::memory_order_relaxed)) {
            throw std::runtime_error("Unlimited-SVG session closed");
        }
        if (stop.load(std::memory_order_relaxed)) {
            throw std::runtime_error("Unlimited-SVG vectorization cancelled");
        }
    }

    struct RequestScope {
        Impl &owner;
        RequestScope(Impl &o, uint64_t id) : owner(o) {
            if (id == 0) throw std::runtime_error("Invalid Unlimited-SVG request id");
            if (owner.closing.load()) throw std::runtime_error("Unlimited-SVG session is closed");
            owner.stop.store(owner.cancelled_id.load() == id);
            owner.keep_early.store(owner.keep_early_id.load() == id);
            owner.active.store(id);
            if (owner.cancelled_id.load() == id) owner.stop.store(true);
            if (owner.keep_early_id.load() == id) owner.keep_early.store(true);
            owner.check_cancelled();
        }
        ~RequestScope() {
            owner.active.store(0);
            owner.stop.store(false);
            owner.keep_early.store(false);
        }
    };

    mtmd_context *acquire_projector(bool force_cpu = false) {
        const bool want_gpu = (!force_cpu) && vision_on_gpu && !vision_gpu_fallback && (vision_gpu_dev != nullptr);
        if (cached_projector && !force_cpu) {
            return cached_projector.get();
        }
        cached_projector.reset();

        auto try_load = [&](bool use_gpu) -> hearth::ai::MtmdPtr {
            mtmd_context_params mparams = mtmd_context_params_default();
            mparams.use_gpu = use_gpu;
            mparams.device = use_gpu ? vision_gpu_dev : nullptr;
            mparams.print_timings = false;
            mparams.n_threads = vision_threads;
            mparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_AUTO;
            mparams.warmup = false;
            mparams.media_marker = mtmd_default_marker();
            mparams.progress_callback = [](float, void *user) {
                return !static_cast<Impl *>(user)->aborted();
            };
            mparams.progress_callback_user_data = this;
            mparams.cb_eval = [](struct ggml_tensor *, bool ask, void *user) -> bool {
                const bool stop_now = static_cast<Impl *>(user)->aborted();
                // When ask == true, return false normally (zero batching overhead) and true only
                // if cancelled so the scheduler immediately invokes ask == false -> return false.
                return ask ? stop_now : !stop_now;
            };
            mparams.cb_eval_user_data = this;

            hearth::ai::LlamaRuntime::clear_thread_error();
            return hearth::ai::MtmdPtr(
                mtmd_init_from_file(projector_path.c_str(), model.get(), mparams));
        };

        hearth::ai::MtmdPtr mctx;
        if (want_gpu) {
            try {
                mctx = try_load(true);
            } catch (...) {
                mctx.reset();
            }
            if (mctx && mtmd_support_vision(mctx.get())) {
                vision_backend_label = std::string(active_plan.vision_backend_label()) + " GPU";
                cached_projector = std::move(mctx);
                return cached_projector.get();
            }
            // Safe automatic fallback: keep LLM active, move SAM+CLIP vision to ARM64 CPU!
            vision_gpu_fallback = true;
            mctx.reset();
        }

        mctx = try_load(false);
        if (!mctx) {
            throw hearth::ai::LlamaRuntime::make_failure(
                "Could not load Unlimited-SVG vision projector (requires a deepseekocr-compatible mmproj GGUF)");
        }
        if (!mtmd_support_vision(mctx.get())) {
            throw std::runtime_error("Loaded projector does not advertise vision support");
        }
        vision_backend_label = vision_gpu_fallback ? "CPU (GPU fallback)" : "CPU";
        cached_projector = std::move(mctx);
        return cached_projector.get();
    }

    bool release_projector_if_memory_tight() {
        // Always release GPU vision projectors immediately after SAM+CLIP encoding so 680-1100 MiB
        // of unswappable GPU memory returns to Android BEFORE 16k SVG decode starts. Same-image
        // re-vectorize still hits KV vision prefix reuse (~5 ms) without reloading the projector.
        if (vision_on_gpu && !vision_gpu_fallback) {
            cached_projector.reset();
            return false;
        }
        // Also release heavy F16 vision projectors (>= 480 MiB) immediately after encoding so
        // ~825 MiB returns to Android BEFORE LLM decode starts. Only keep CPU Q8_0 warm on phones
        // with abundant free RAM (>= 3.6 GB MemAvailable).
        if (projector_mib >= 480) {
            cached_projector.reset();
            return false;
        }
        const int64_t avail = hearth::ai::read_mem_available_mib();
        if (avail < 0 || avail < 3600) {
            cached_projector.reset();
            return false;
        }
        return cached_projector != nullptr;
    }

    // Runs SAM+CLIP image encoding + prompt prefill with separate timing and automatic GPU -> CPU vision retry.
    bool encode_bitmap_into_kv(mtmd_bitmap *bitmap,
                               llama_pos &out_n_past,
                               size_t &out_prompt_tokens,
                               llama_token &out_last_token,
                               bool &out_has_last_token,
                               bool &out_projector_kept) {
        double vis_only_ms = 0.0;
        double llm_prefill_ms = 0.0;
        auto run_once = [&](bool force_cpu) -> int32_t {
            vis_only_ms = 0.0;
            llm_prefill_ms = 0.0;
            mtmd_context *mctx = acquire_projector(force_cpu);
            check_cancelled();

            const std::string prompt = std::string(mtmd_default_marker()) + " SVG:";
            mtmd_input_text input_text{};
            input_text.text = prompt.c_str();
            input_text.text_len = prompt.size();
            input_text.add_special = true;
            input_text.parse_special = true;

            const mtmd_bitmap *bitmaps[1] = { bitmap };
            hearth::ai::ChunksPtr chunks(mtmd_input_chunks_init());
            const int32_t tok_rc = mtmd_tokenize(mctx, chunks.get(), &input_text, bitmaps, 1);
            if (tok_rc != 0) {
                throw hearth::ai::LlamaRuntime::make_failure(
                    "Could not tokenize Unlimited-SVG vision prompt (rc=" + std::to_string(tok_rc) + ")");
            }

            out_prompt_tokens = mtmd_helper_get_n_tokens(chunks.get());
            if (static_cast<int>(out_prompt_tokens) >= n_ctx - 128) {
                throw std::runtime_error(
                    "Vision prompt exceeds context window (" + std::to_string(out_prompt_tokens) + " tokens)");
            }
            out_has_last_token = extract_last_prompt_token(chunks.get(), out_last_token);

            llama_memory_clear(llama_get_memory(context.get()), true);
            llama_pos cur_n_past = 0;
            const size_t n_chunks = mtmd_input_chunks_size(chunks.get());
            for (size_t i = 0; i < n_chunks; ++i) {
                check_cancelled();
                const bool chunk_logits_last = (i == n_chunks - 1);
                const mtmd_input_chunk *chunk = mtmd_input_chunks_get(chunks.get(), i);
                const auto ctype = mtmd_input_chunk_get_type(chunk);
                if (ctype == MTMD_INPUT_CHUNK_TYPE_TEXT) {
                    const auto t_pre = Clock::now();
                    const int32_t rc = mtmd_helper_eval_chunk_single(
                        mctx, context.get(), chunk, cur_n_past, 0, kBatchSize, chunk_logits_last, &cur_n_past);
                    llm_prefill_ms += elapsed_ms(t_pre);
                    if (rc != 0) return rc;
                } else {
                    const auto t_vis = Clock::now();
                    const int32_t enc_rc = mtmd_encode_chunk(mctx, chunk);
                    vis_only_ms += elapsed_ms(t_vis);
                    if (enc_rc != 0) return enc_rc;
                    check_cancelled();
                    float *embd = mtmd_get_output_embd(mctx);
                    if (!embd) return -2;
                    const auto t_pre = Clock::now();
                    const int32_t dec_rc = mtmd_helper_decode_image_chunk(
                        mctx, context.get(), chunk, embd, cur_n_past, 0, kBatchSize, &cur_n_past, nullptr, nullptr);
                    llm_prefill_ms += elapsed_ms(t_pre);
                    if (dec_rc != 0) return dec_rc;
                }
            }
            out_n_past = cur_n_past;
            return 0;
        };

        int32_t eval_rc = 0;
        const bool tried_gpu = vision_on_gpu && !vision_gpu_fallback && (vision_gpu_dev != nullptr);
        try {
            eval_rc = run_once(false);
        } catch (const std::exception &) {
            if (!tried_gpu || aborted()) throw;
            eval_rc = -999;
        }

        if (eval_rc != 0 && tried_gpu && !aborted()) {
            // Safe fallback: a mobile GPU driver failed on deepseekocr SAM/CLIP ops -> retry vision on CPU!
            vision_gpu_fallback = true;
            cached_projector.reset();
#ifdef __ANDROID__
            __android_log_print(
                ANDROID_LOG_WARN,
                "HearthSvg",
                "GPU vision encode failed (rc=%d); automatically falling back to CPU vision while keeping LLM on %s",
                eval_rc,
                active_plan.backend_label());
#endif
            eval_rc = run_once(true);
        }

        if (eval_rc != 0) {
            check_cancelled();
            throw hearth::ai::LlamaRuntime::make_failure(
                "Unlimited-SVG image encoding failed (rc=" + std::to_string(eval_rc) + ")");
        }

        last_vision_only_ms = vis_only_ms;
        last_llm_prefill_ms = llm_prefill_ms;
        out_projector_kept = release_projector_if_memory_tight();
        return true;
    }

    // Attempts to open llama_model + llama_context for a given ComputePlan.
    bool try_open_for_plan(const hearth::ai::ComputePlan &plan, std::string &err_out) {
        model.reset();
        context.reset();
        active_gpu_dev = nullptr;
        vision_gpu_dev = nullptr;
        offload_telemetry = {};

        auto model_params = llama_model_default_params();
        model_params.n_gpu_layers = plan.n_gpu_layers;
        // On Full GPU, use LLAMA_LOAD_MODE_NONE so Android doesn't double-buffer weights in page cache + VkDeviceMemory.
        // On CPU and Hybrid MoE, use LLAMA_LOAD_MODE_MMAP so routed MoE experts remain cleanly reclaimable by Android.
        model_params.load_mode =
            (plan.backend == hearth::ai::BackendKind::CPU || plan.offload_moe_experts_to_cpu)
                ? LLAMA_LOAD_MODE_MMAP
                : LLAMA_LOAD_MODE_NONE;

        ggml_backend_dev_t device_list[3] = { nullptr, nullptr, nullptr };
        ggml_backend_dev_t cpu_dev = hearth::ai::LlamaRuntime::cpu_device();
        ggml_backend_dev_t gpu_dev = nullptr;

        if (plan.backend != hearth::ai::BackendKind::CPU) {
            gpu_dev = hearth::ai::LlamaRuntime::device_for_backend(plan.backend);
            if (!gpu_dev) {
                err_out = std::string("Selected GPU backend ") + plan.backend_label() + " has no device";
                return false;
            }
            device_list[0] = gpu_dev;
            device_list[1] = cpu_dev;
            device_list[2] = nullptr;
            model_params.devices = device_list;
        } else {
            device_list[0] = cpu_dev;
            device_list[1] = nullptr;
            model_params.devices = device_list;
        }

        llama_model_tensor_buft_override moe_overrides[2] = {};
        if (plan.backend != hearth::ai::BackendKind::CPU && plan.offload_moe_experts_to_cpu) {
            moe_overrides[0].pattern = hearth::ai::kMoeRoutedExpertsRegex;
            moe_overrides[0].buft = ggml_backend_cpu_buffer_type();
            moe_overrides[1].pattern = nullptr;
            moe_overrides[1].buft = nullptr;
            model_params.tensor_buft_overrides = moe_overrides;
        }

        hearth::ai::LlamaRuntime::clear_thread_error();
        std::string loader_logs;
        try {
            hearth::ai::LlamaRuntime::ScopedLoaderLogCapture capture;
            model.reset(llama_model_load_from_file(model_path.c_str(), model_params));
            loader_logs = capture.logs();
        } catch (const std::exception &e) {
            err_out = e.what();
            model.reset();
            return false;
        } catch (...) {
            err_out = "Unknown error loading GGUF model on " + std::string(plan.backend_label());
            model.reset();
            return false;
        }

        if (!model) {
            err_out = hearth::ai::LlamaRuntime::make_failure(
                std::string("Model load failed on ") + plan.backend_label()).what();
            return false;
        }

        // Verify actual GPU layer placement & model buffer allocation when GPU was requested.
        const std::string buf_prefix =
            (plan.backend == hearth::ai::BackendKind::VULKAN) ? "Vulkan"
            : (plan.backend == hearth::ai::BackendKind::OPENCL) ? "OpenCL"
            : "";
        offload_telemetry = hearth::ai::parse_offload_telemetry(loader_logs, buf_prefix);

        // Adaptive context sizing: deepseek2-ocr supports 32,768 native tokens and Q8_0 KV cache
        // costs only ~32.6 KB/token (~522 MiB for 16,384 ctx on CPU), whereas mobile GPU F16 KV
        // costs ~61.4 KB/token in unswappable VRAM.
        const int64_t avail_now = hearth::ai::read_mem_available_mib();
        int ram_cap = kMaxContext;
        if (plan.backend == hearth::ai::BackendKind::CPU) {
            if (avail_now > 0 && avail_now < 2200) {
                ram_cap = 8192;
            } else if (avail_now > 0 && avail_now < 3000) {
                ram_cap = 12288;
            } else {
                ram_cap = 16384;
            }
        } else {
            if (avail_now > 0 && avail_now < 3400) {
                ram_cap = 6144;
            } else if (avail_now > 0 && avail_now < 4800) {
                ram_cap = 8192;
            } else {
                ram_cap = 12288;
            }
        }
        const int effective_ctx = std::clamp(std::min(requested_n_ctx, ram_cap), kMinContext, kMaxContext);

        auto cparams = llama_context_default_params();
        cparams.n_ctx = static_cast<uint32_t>(effective_ctx);
        cparams.n_batch = kBatchSize;
        cparams.n_ubatch = kUbatchSize;
        cparams.n_seq_max = 1;
        cparams.n_threads = threads;
        cparams.n_threads_batch = vision_threads;
        // On mobile Vulkan/OpenCL, keep KV cache in native F16 to avoid heavy quantized FlashAttn
        // SPIR-V compilation spikes; on CPU keep Q8_0 KV cache to halve RAM bandwidth.
        const ggml_type kv_type =
            (plan.backend == hearth::ai::BackendKind::CPU) ? GGML_TYPE_Q8_0 : GGML_TYPE_F16;
        cparams.type_k = kv_type;
        cparams.type_v = kv_type;
        cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_AUTO;

        hearth::ai::LlamaRuntime::clear_thread_error();
        try {
            context.reset(llama_init_from_model(model.get(), cparams));
        } catch (const std::exception &e) {
            err_out = e.what();
            context.reset();
            model.reset();
            return false;
        } catch (...) {
            err_out = "Unknown context init error on " + std::string(plan.backend_label());
            context.reset();
            model.reset();
            return false;
        }

        if (!context) {
            err_out = hearth::ai::LlamaRuntime::make_failure(
                std::string("Context init failed on ") + plan.backend_label()).what();
            model.reset();
            return false;
        }

        // Verify lazy GPU compute pipelines (prefill mul_mm/FA + decode mul_mat_vec/MoE) RIGHT HERE
        // inside open() so any driver shader rejection triggers clean automatic failover immediately.
        if (plan.backend != hearth::ai::BackendKind::CPU) {
            std::string verify_err;
            if (!hearth::ai::LlamaRuntime::verify_gpu_compute_pipelines(
                    model.get(), context.get(), verify_err)) {
                err_out = verify_err;
#ifdef __ANDROID__
                __android_log_print(
                    ANDROID_LOG_WARN,
                    "HearthSvg",
                    "GPU pipeline verification failed on %s/%s: %s",
                    plan.backend_label(),
                    plan.tier_label(),
                    verify_err.c_str());
#endif
                context.reset();
                model.reset();
                return false;
            }
        }

        active_plan = plan;
        active_gpu_dev = gpu_dev;
        n_ctx = effective_ctx;
        vision_gpu_dev = nullptr;
        if (plan.vision_on_gpu && plan.vision_backend != hearth::ai::BackendKind::CPU) {
            vision_gpu_dev = (plan.vision_backend == plan.backend && gpu_dev != nullptr)
                ? gpu_dev
                : hearth::ai::LlamaRuntime::device_for_backend(plan.vision_backend);
        }
        vision_on_gpu = plan.vision_on_gpu && (vision_gpu_dev != nullptr);
        vision_gpu_fallback = false;
        vision_backend_label = vision_on_gpu
            ? (std::string(plan.vision_backend_label()) + " GPU")
            : "CPU";
        return true;
    }

    json session_telemetry_json() const {
        const auto &backend = hearth::ai::LlamaRuntime::ensure_initialized();
        json out = topology_json(topology, backend);
        out["requestedMode"] = hearth::ai::compute_mode_name(requested_mode);
        out["backend"] = active_plan.backend_label();
        out["tier"] = active_plan.tier_label();
        out["gpuDevice"] = !active_plan.device_description.empty()
            ? active_plan.device_description
            : active_plan.vision_device_description;
        out["gpuDeviceName"] = active_plan.device_name;
        out["planReason"] = active_plan.reason;
        out["visionBackend"] = vision_backend_label;
        out["layersOffloaded"] = offload_telemetry.layers_offloaded;
        out["layersTotal"] = offload_telemetry.layers_total;
        out["gpuModelMiB"] = offload_telemetry.gpu_model_mib;
        out["cpuModelMiB"] = offload_telemetry.cpu_model_mib;
        out["gpuOffloadPct"] = offload_telemetry.gpu_offload_pct();
        out["openclE17FullMoe"] = hearth::ai::LlamaRuntime::opencl_e17_quirks_disabled();
        out["architecture"] = architecture;
        out["threads"] = threads;
        out["visionThreads"] = vision_threads;
        out["contextTokens"] = n_ctx;
        out["projectorCached"] = cached_projector != nullptr;
        out["projectorDtype"] = projector_dtype;
        out["projectorMiB"] = projector_mib;
        return out;
    }
};

SvgSession::SvgSession(const std::string &model_path,
                       const std::string &projector_path,
                       int threads,
                       int n_ctx,
                       hearth::ai::ComputeMode compute_mode)
    : impl_(std::make_unique<Impl>()) {
    validate_gguf_header(model_path, "Unlimited-SVG model");
    validate_gguf_header(projector_path, "Unlimited-SVG vision projector");

    const auto &backend = hearth::ai::LlamaRuntime::ensure_initialized();
    hearth::ai::LlamaRuntime::clear_thread_error();

    const int64_t avail_ram = hearth::ai::read_mem_available_mib();
    if (avail_ram > 0 && avail_ram < kMinSafeFreeRamMiB) {
        throw std::runtime_error(
            "Not enough free phone RAM (" + std::to_string(avail_ram) +
            " MB free) to safely load Unlimited-SVG. Close background apps, optimize Vision to Q8_0, or use IQ4_XS.");
    }

    impl_->topology = hearth::ai::detect_cpu_topology();
    impl_->threads = hearth::ai::recommended_perf_threads(impl_->topology, threads);
    impl_->vision_threads = hearth::ai::recommended_vision_threads(impl_->topology, threads);
    impl_->model_path = model_path;
    impl_->projector_path = projector_path;
    impl_->requested_n_ctx = n_ctx > 0
        ? std::clamp(n_ctx, kMinContext, kMaxContext)
        : kDefaultContext;
    impl_->n_ctx = impl_->requested_n_ctx;
    impl_->requested_mode = compute_mode;

    const auto proj_info = hearth::ai::inspect_mmproj_file(projector_path);
    if (proj_info.valid) {
        impl_->projector_dtype = proj_info.dominant_dtype.empty() ? "F16" : proj_info.dominant_dtype;
        impl_->projector_mib = std::max<int64_t>(1, proj_info.file_bytes / (1024LL * 1024LL));
    } else {
        impl_->projector_mib = std::max<int64_t>(1, file_size_mib(projector_path));
    }

    hearth::ai::ComputePlanInput plan_in;
    plan_in.requested = compute_mode;
    plan_in.model_mib = file_size_mib(model_path);
    plan_in.projector_mib = impl_->projector_mib;
    plan_in.sys_avail_mib = hearth::ai::read_mem_available_mib();
    plan_in.is_moe_model = true;
    plan_in.uses_iq_quant = hearth::ai::filename_uses_iq_quant(model_path);
    plan_in.uses_q8_or_q4_0_quant = hearth::ai::filename_uses_q8_or_q4_0_quant(model_path);

    // Smart lazy GPU probing:
    // - CPU_ONLY: zero GPU driver touch.
    // - AUTO (Unlimited-SVG MoE):
    //   1. Adreno 8xx (E17 quirks unlocked -> native K-quant MoE + FA) or Adreno Q8_0/Q4_0:
    //      probe OpenCL for Full GPU when RAM fits, OR for GPU Vision + 40+ tok/s CPU MoE on tighter RAM!
    //   2. IQ4_XS or non-Adreno (Mali/Immortalis/Xclipse): probe Vulkan when RAM fits GPU Vision!
    // - Explicit OpenCL / Vulkan: probe the requested GPU backend directly.
    if (compute_mode == hearth::ai::ComputeMode::AUTO) {
        const auto ocl_info = hearth::ai::LlamaRuntime::probe_opencl_info();
        const int64_t ocl_need_full =
            hearth::ai::full_gpu_required_sys_mib(hearth::ai::BackendKind::OPENCL, plan_in);
        const int64_t vis_need_hybrid =
            hearth::ai::vision_gpu_required_sys_mib(plan_in, /*llm_on_gpu=*/false);
        const bool ram_fits_ocl_full =
            (plan_in.sys_avail_mib <= 0 || plan_in.sys_avail_mib >= ocl_need_full);
        const bool ram_fits_gpu_vision =
            (plan_in.projector_mib > 0) &&
            (plan_in.sys_avail_mib <= 0 || plan_in.sys_avail_mib >= vis_need_hybrid);
        const bool ocl_supports_llm =
            ocl_info.available && ocl_info.is_adreno && !plan_in.uses_iq_quant &&
            (ocl_info.is_adreno_8xx || plan_in.uses_q8_or_q4_0_quant);
        if ((ocl_supports_llm && ram_fits_ocl_full) ||
            (ocl_info.available && ocl_info.is_adreno && ram_fits_gpu_vision)) {
            plan_in.opencl = hearth::ai::LlamaRuntime::probe_opencl();
        } else {
            plan_in.opencl = ocl_info;
        }
        if (!plan_in.opencl.available && ram_fits_gpu_vision) {
            plan_in.vulkan = hearth::ai::LlamaRuntime::probe_vulkan();
        }
    } else if (compute_mode == hearth::ai::ComputeMode::OPENCL_ADRENO) {
        if (plan_in.uses_iq_quant) {
            plan_in.vulkan = hearth::ai::LlamaRuntime::probe_vulkan();
        } else {
            plan_in.opencl = hearth::ai::LlamaRuntime::probe_opencl();
            if (!plan_in.opencl.available) {
                plan_in.vulkan = hearth::ai::LlamaRuntime::probe_vulkan();
            }
        }
    } else if (compute_mode == hearth::ai::ComputeMode::VULKAN_FULL ||
               compute_mode == hearth::ai::ComputeMode::VULKAN_HYBRID) {
        plan_in.vulkan = hearth::ai::LlamaRuntime::probe_vulkan();
    }

    hearth::ai::ComputePlan primary = hearth::ai::plan_compute_offload(plan_in);
    std::string last_err;
    bool opened = impl_->try_open_for_plan(primary, last_err);
    const std::string primary_err = last_err;

    // Self-healing OpenCL E17 Flash Attention retry: if an older E17 driver rejected OpenCL FA
    // compilation inside verify_gpu_compute_pipelines(), retry once with FA_QUIRKS=1 while keeping
    // 100% of Adreno 8xx MoE kernels (~94% GPU) active!
    if (!opened && primary.backend == hearth::ai::BackendKind::OPENCL &&
        hearth::ai::LlamaRuntime::opencl_e17_quirks_disabled() &&
        !hearth::ai::LlamaRuntime::opencl_e17_fa_quirks_enabled()) {
        hearth::ai::LlamaRuntime::set_opencl_e17_fa_quirks(true);
        auto fa_safe = primary;
        fa_safe.reason += " · E17 FA guard";
        opened = impl_->try_open_for_plan(fa_safe, last_err);
    }

    // Cross-GPU automatic failover (FULL_GPU only; never downgrade MoE into slow 52-89 MiB Hybrid MoE).
    if (!opened && primary.backend == hearth::ai::BackendKind::VULKAN && !plan_in.uses_iq_quant) {
        const auto ocl_info = hearth::ai::LlamaRuntime::probe_opencl_info();
        if (ocl_info.available && ocl_info.is_adreno &&
            (ocl_info.is_adreno_8xx || plan_in.uses_q8_or_q4_0_quant)) {
            plan_in.opencl = hearth::ai::LlamaRuntime::probe_opencl();
            if (plan_in.opencl.available && plan_in.opencl.is_adreno) {
                auto alt_in = plan_in;
                alt_in.requested = hearth::ai::ComputeMode::OPENCL_ADRENO;
                alt_in.vulkan.available = false;
                hearth::ai::ComputePlan alt = hearth::ai::plan_compute_offload(alt_in);
                if (alt.backend == hearth::ai::BackendKind::OPENCL &&
                    alt.tier == hearth::ai::OffloadTier::FULL_GPU) {
                    alt.reason = "Auto-switched to Adreno OpenCL after Vulkan error (" +
                                 primary_err.substr(0, 120) + ") · " + alt.reason;
                    opened = impl_->try_open_for_plan(alt, last_err);
                }
            }
        }
    } else if (!opened && primary.backend == hearth::ai::BackendKind::OPENCL) {
        plan_in.vulkan = hearth::ai::LlamaRuntime::probe_vulkan();
        if (plan_in.vulkan.available) {
            auto alt_in = plan_in;
            alt_in.requested = hearth::ai::ComputeMode::VULKAN_FULL;
            alt_in.opencl.available = false;
            hearth::ai::ComputePlan alt = hearth::ai::plan_compute_offload(alt_in);
            if (alt.backend == hearth::ai::BackendKind::VULKAN &&
                alt.tier == hearth::ai::OffloadTier::FULL_GPU) {
                alt.reason = "Auto-switched to Vulkan after OpenCL error (" +
                             primary_err.substr(0, 120) + ") · " + alt.reason;
                opened = impl_->try_open_for_plan(alt, last_err);
            }
        }
    }

    // Final recovery: if GPU still failed, fall back cleanly to fast ARM64 Multi-ISA CPU!
    if (!opened && primary.backend != hearth::ai::BackendKind::CPU) {
        hearth::ai::ComputePlan cpu_fallback;
        cpu_fallback.backend = hearth::ai::BackendKind::CPU;
        cpu_fallback.tier = hearth::ai::OffloadTier::CPU_MULTI_ISA;
        cpu_fallback.n_gpu_layers = 0;
        cpu_fallback.offload_moe_experts_to_cpu = false;
        cpu_fallback.vision_on_gpu = false;
        const std::string &why = !primary_err.empty() ? primary_err : last_err;
        cpu_fallback.reason = "Fell back to ARM64 CPU after GPU error (" + why.substr(0, 140) + ")";
        opened = impl_->try_open_for_plan(cpu_fallback, last_err);
    }

    if (!opened || !impl_->model || !impl_->context) {
        throw std::runtime_error(last_err.empty() ? "Could not load Unlimited-SVG GGUF model" : last_err);
    }

    char arch_buf[128] = {};
    if (llama_model_meta_val_str(impl_->model.get(), "general.architecture", arch_buf, sizeof(arch_buf)) > 0) {
        impl_->architecture = arch_buf;
    } else {
        impl_->architecture = "unknown";
    }

    const auto pool_params = hearth::ai::make_perf_threadpool_params(
        impl_->topology, impl_->threads, /*active_poll=*/0, /*start_paused=*/true);
    if (!impl_->workers.init(pool_params)) {
        throw hearth::ai::LlamaRuntime::make_failure("Could not start Unlimited-SVG performance worker pool");
    }
    if (impl_->vision_threads != impl_->threads) {
        const auto batch_params = hearth::ai::make_perf_threadpool_params(
            impl_->topology, impl_->vision_threads, /*active_poll=*/0, /*start_paused=*/true);
        impl_->workers_batch.init(batch_params);
    }
    llama_attach_threadpool(
        impl_->context.get(),
        impl_->workers.get(),
        impl_->workers_batch ? impl_->workers_batch.get() : impl_->workers.get());
    llama_set_abort_callback(
        impl_->context.get(),
        [](void *user) { return static_cast<Impl *>(user)->aborted(); },
        impl_.get());

#ifdef __ANDROID__
    __android_log_print(
        ANDROID_LOG_INFO,
        "HearthSvg",
        "Loaded Unlimited-SVG (arch=%s, backend=%s/%s, gpu=%s, layers=%d/%d, gpuMiB=%.1f, proj=%s/%lldMiB, variant=%s)",
        impl_->architecture.c_str(),
        impl_->active_plan.backend_label(),
        impl_->active_plan.tier_label(),
        impl_->active_plan.device_description.c_str(),
        impl_->offload_telemetry.layers_offloaded,
        impl_->offload_telemetry.layers_total,
        impl_->offload_telemetry.gpu_model_mib,
        impl_->projector_dtype.c_str(),
        static_cast<long long>(impl_->projector_mib),
        backend.cpu_variant.c_str());
#else
    (void) backend;
#endif
}

SvgSession::~SvgSession() = default;

void SvgSession::trim_memory() {
    std::lock_guard<std::mutex> lock(impl_->run);
    impl_->cached_projector.reset();
}

std::string SvgSession::verify_projector() {
    std::lock_guard<std::mutex> lock(impl_->run);
    if (impl_->closing.load()) throw std::runtime_error("Unlimited-SVG session is closed");
    const auto started = Clock::now();
    hearth::ai::ScopedBigCoreAffinity affinity(impl_->topology.perf_cores);
    mtmd_context *mctx = impl_->acquire_projector();
    const bool vision_ok = mtmd_support_vision(mctx);
    const bool kept_warm = impl_->release_projector_if_memory_tight();

    json out = impl_->session_telemetry_json();
    out["ok"] = vision_ok;
    out["loadMs"] = elapsed_ms(started);
    out["projectorCached"] = kept_warm;
    return out.dump();
}

std::string SvgSession::info() const {
    json out = impl_->session_telemetry_json();
    out["system"] = std::string(llama_print_system_info());
    return out.dump();
}

void SvgSession::stop_keep(uint64_t request_id) {
    if (request_id == 0) return;
    impl_->keep_early_id.store(request_id);
    if (impl_->active.load() == request_id) {
        impl_->keep_early.store(true);
    }
}

void SvgSession::cancel(uint64_t request_id) {
    if (request_id == 0) return;
    impl_->cancelled_id.store(request_id);
    if (impl_->active.load() == request_id) {
        impl_->stop.store(true);
    }
}

void SvgSession::shutdown() {
    impl_->closing.store(true);
    impl_->stop.store(true);
}

namespace {

// Shared helper to decode PNG bytes, area-average downsample to target_side, and encode via libmtmd.
void encode_png_fresh(
    const unsigned char *png_bytes,
    size_t png_size,
    int target_side,
    const std::function<void()> &check_cancelled,
    const std::function<void(mtmd_bitmap *)> &run_encode) {
    int src_w = 0;
    int src_h = 0;
    int src_comp = 0;
    hearth::ai::StbiPtr decoded(
        stbi_load_from_memory(png_bytes, static_cast<int>(png_size), &src_w, &src_h, &src_comp, 3));
    if (!decoded || src_w <= 0 || src_h <= 0) {
        throw std::runtime_error("Could not decode PNG input for Unlimited-SVG");
    }
    check_cancelled();

    hearth::ai::BitmapPtr bitmap;
    if (target_side > 0 && (src_w > target_side || src_h > target_side)) {
        const double scale = std::min(
            static_cast<double>(target_side) / static_cast<double>(src_w),
            static_cast<double>(target_side) / static_cast<double>(src_h));
        const int dst_w = std::max(1, static_cast<int>(std::lround(src_w * scale)));
        const int dst_h = std::max(1, static_cast<int>(std::lround(src_h * scale)));
        auto resized = hearth::ai::downsample_rgb_area(decoded.get(), src_w, src_h, dst_w, dst_h);
        decoded.reset();
        bitmap.reset(mtmd_bitmap_init(static_cast<uint32_t>(dst_w), static_cast<uint32_t>(dst_h), resized.data()));
    } else {
        bitmap.reset(mtmd_bitmap_init(static_cast<uint32_t>(src_w), static_cast<uint32_t>(src_h), decoded.get()));
        decoded.reset();
    }
    if (!bitmap) {
        throw std::runtime_error("Could not initialize multimodal bitmap for Unlimited-SVG");
    }
    check_cancelled();
    run_encode(bitmap.get());
}

} // namespace

std::string SvgSession::vectorize(uint64_t request_id,
                                  const unsigned char *png_bytes,
                                  size_t png_size,
                                  const VectorizeOptions &options,
                                  const StreamDeltaCallback &on_delta) {
    std::lock_guard<std::mutex> lock(impl_->run);
    Impl::RequestScope scope(*impl_, request_id);

    if (!png_bytes || png_size == 0 || png_size > static_cast<size_t>(kMaxPngBytes)) {
        throw std::runtime_error("Invalid PNG input size for Unlimited-SVG");
    }

    impl_->invalidate_continuation();
    const auto encode_started = Clock::now();
    hearth::ai::LlamaRuntime::clear_thread_error();

    hearth::ai::ScopedBackgroundNice bg_nice(4);
    hearth::ai::ScopedBigCoreAffinity affinity(impl_->topology.perf_cores);
    hearth::ai::ThreadPool::ScopedActive active_pool(impl_->workers);
    hearth::ai::ThreadPool::ScopedActive active_batch_pool(impl_->workers_batch);

    const int target_side = options.vision_side > 0 ? std::clamp(options.vision_side, 320, 2048) : 0;
    const uint64_t png_hash = fnv1a_64(png_bytes, png_size);

    llama_pos n_past = 0;
    size_t prompt_tokens = 0;
    bool projector_kept = impl_->cached_projector != nullptr;
    bool vision_cache_hit = false;

    // Fast path: KV-cache vision prefix reuse! If the user tweaks temperature / max tokens or
    // clicks Re-Vectorize on the exact same input image + vision_side, truncate only the prior
    // generated SVG tokens and refresh logits with 1 token (~5 ms vs 4-12 s SAM+CLIP encode!).
    if (impl_->kv_prefix_valid &&
        impl_->cached_png_hash == png_hash &&
        impl_->cached_png_size == png_size &&
        impl_->cached_vision_side == target_side &&
        impl_->cached_n_past > 1) {
        llama_memory_t mem = llama_get_memory(impl_->context.get());
        if (llama_memory_seq_rm(mem, 0, impl_->cached_n_past - 1, -1)) {
            common_batch refresh(impl_->context.get());
            refresh.add(impl_->cached_last_token, impl_->cached_n_past - 1, 0, true);
            if (llama_process(impl_->context.get(), LLAMA_PROCESS_TYPE_DECODE, refresh.get()) == 0) {
                n_past = impl_->cached_n_past;
                prompt_tokens = impl_->cached_prompt_tokens;
                vision_cache_hit = true;
            }
        }
        if (!vision_cache_hit) {
            impl_->invalidate_kv_prefix();
        }
    }

    if (!vision_cache_hit) {
        impl_->invalidate_kv_prefix();
        encode_png_fresh(
            png_bytes,
            png_size,
            target_side,
            [&]() { impl_->check_cancelled(); },
            [&](mtmd_bitmap *bitmap) {
                llama_token last_tok = 0;
                bool has_last_tok = false;
                impl_->encode_bitmap_into_kv(
                    bitmap, n_past, prompt_tokens, last_tok, has_last_tok, projector_kept);
                if (has_last_tok && n_past > 1) {
                    impl_->kv_prefix_valid = true;
                    impl_->cached_png_hash = png_hash;
                    impl_->cached_png_size = png_size;
                    impl_->cached_vision_side = target_side;
                    impl_->cached_n_past = n_past;
                    impl_->cached_prompt_tokens = prompt_tokens;
                    impl_->cached_last_token = last_tok;
                }
            });
    }

    const double encode_ms = elapsed_ms(encode_started);
    impl_->check_cancelled();

    // Configure sampler matching baidu/Unlimited-SVG (greedy at temp <= 0.01, else temp + top_p=1.0).
    const float temp = std::clamp(options.temperature, 0.0f, 1.0f);
    hearth::ai::SamplerPtr sampler(
        llama_sampler_chain_init(llama_sampler_chain_default_params()));
    if (!sampler) {
        throw std::runtime_error("Could not allocate Unlimited-SVG sampler");
    }
    if (temp <= 0.01f) {
        llama_sampler_chain_add(sampler.get(), llama_sampler_init_greedy());
    } else {
        const uint32_t seed = static_cast<uint32_t>(
            LLAMA_DEFAULT_SEED ^ (request_id * 2654435761ULL));
        llama_sampler_chain_add(sampler.get(), llama_sampler_init_temp(temp));
        llama_sampler_chain_add(sampler.get(), llama_sampler_init_top_p(1.0f, 1));
        llama_sampler_chain_add(sampler.get(), llama_sampler_init_dist(seed));
    }

    const auto decode_started = Clock::now();
    const llama_vocab *vocab = llama_model_get_vocab(impl_->model.get());
    const int room = std::max(0, impl_->n_ctx - static_cast<int>(n_past) - 4);
    const int max_gen = std::min(std::clamp(options.max_tokens, 256, kMaxContext), room);

    common_batch batch(impl_->context.get());
    std::string accumulated;
    accumulated.reserve(65536);
    std::string pending;
    pending.reserve(512);
    hearth::ai::SvgRepetitionGuard loop_guard;

    int generated_tokens = 0;
    int tokens_since_flush = 0;
    bool loop_guarded = false;
    std::string stop_reason = (max_gen <= 0) ? "context_full" : "token_limit";
    bool can_save_live_kv = false;
    bool next_has_pending_token = false;
    llama_token next_pending_token = 0;

    auto flush_pending = [&](bool force) {
        if (!on_delta || pending.empty()) return;
        const size_t safe_len = force ? pending.size() : hearth::ai::valid_utf8_prefix_len(pending);
        if (safe_len == 0) return;
        std::string chunk = pending.substr(0, safe_len);
        pending.erase(0, safe_len);
        tokens_since_flush = 0;
        on_delta(chunk, generated_tokens);
    };

    for (int step = 0; step < max_gen; ++step) {
        impl_->check_cancelled();
        if (impl_->keep_early.load(std::memory_order_relaxed)) {
            stop_reason = "user_paused";
            can_save_live_kv = true;
            next_has_pending_token = false;
            break;
        }
        if (static_cast<int>(n_past) >= impl_->n_ctx - 2) {
            stop_reason = "context_full";
            can_save_live_kv = false;
            break;
        }

        const llama_token tok = llama_sampler_sample(sampler.get(), impl_->context.get(), -1);
        if (llama_vocab_is_eog(vocab, tok)) {
            stop_reason = "eog";
            can_save_live_kv = false;
            break;
        }

        const std::string piece = common_token_to_piece(vocab, tok, /*special*/ false);
        ++generated_tokens;
        if (!piece.empty()) {
            accumulated.append(piece);
            pending.append(piece);
            ++tokens_since_flush;
        }

        const bool finished_svg = hearth::ai::contains_closing_svg_tail_ci(accumulated);
        const bool hit_tag_end = piece.find('>') != std::string::npos;

        if (!finished_svg && (hit_tag_end || (generated_tokens % 32 == 0))) {
            if (loop_guard.check_and_trim(accumulated)) {
                pending.clear();
                stop_reason = "repetition_guard";
                loop_guarded = true;
                can_save_live_kv = false;
                break;
            }
        }

        if (finished_svg || hit_tag_end || tokens_since_flush >= 6 || pending.size() >= 128) {
            flush_pending(finished_svg);
        }

        if (finished_svg) {
            stop_reason = "complete";
            can_save_live_kv = false;
            break;
        }
        if (accumulated.size() >= kMaxSvgChars) {
            stop_reason = "max_chars";
            can_save_live_kv = false;
            break;
        }
        if (impl_->keep_early.load(std::memory_order_relaxed)) {
            stop_reason = "user_paused";
            can_save_live_kv = true;
            next_has_pending_token = true;
            next_pending_token = tok;
            break;
        }
        if (step + 1 >= max_gen) {
            const bool out_of_ctx = (static_cast<int>(n_past) + 2 >= impl_->n_ctx);
            stop_reason = out_of_ctx ? "context_full" : "token_limit";
            can_save_live_kv = !out_of_ctx;
            next_has_pending_token = true;
            next_pending_token = tok;
            break;
        }

        batch.clear();
        batch.add(tok, n_past++, 0, true);
        if (llama_process(impl_->context.get(), LLAMA_PROCESS_TYPE_DECODE, batch.get()) != 0) {
            impl_->invalidate_kv_prefix();
            impl_->check_cancelled();
            throw hearth::ai::LlamaRuntime::make_failure(
                "Unlimited-SVG token decode failed at token " + std::to_string(generated_tokens));
        }
    }

    flush_pending(true);
    const bool is_complete = (stop_reason == "complete");
    const bool stopped_early = !is_complete;
    const int context_used = static_cast<int>(n_past) + (next_has_pending_token ? 1 : 0);
    const bool can_continue =
        !is_complete &&
        stop_reason != "context_full" &&
        stop_reason != "max_chars" &&
        (context_used < impl_->n_ctx - 64);

    if (can_save_live_kv && can_continue) {
        impl_->cont_valid = true;
        impl_->cont_png_hash = png_hash;
        impl_->cont_png_size = png_size;
        impl_->cont_vision_side = target_side;
        impl_->cont_n_past = n_past;
        impl_->cont_has_pending_token = next_has_pending_token;
        impl_->cont_pending_token = next_pending_token;
        impl_->cont_total_tokens = generated_tokens;
        impl_->cont_accumulated = accumulated;
    } else {
        impl_->invalidate_continuation();
    }

    const double decode_ms = elapsed_ms(decode_started);
    const double tok_per_sec = decode_ms > 1.0 ? (generated_tokens * 1000.0 / decode_ms) : 0.0;
    const auto &backend = hearth::ai::LlamaRuntime::ensure_initialized();

#ifdef __ANDROID__
    __android_log_print(
        ANDROID_LOG_INFO,
        "HearthSvg",
        "SVG pass: %d tok (%.1f tok/s), stop=%s, ctx=%d/%d, vision=%zu tok (%.0f ms, cacheHit=%d), %s/%s",
        generated_tokens,
        tok_per_sec,
        stop_reason.c_str(),
        context_used,
        impl_->n_ctx,
        prompt_tokens,
        encode_ms,
        vision_cache_hit ? 1 : 0,
        impl_->active_plan.backend_label(),
        impl_->active_plan.tier_label());
#endif

    json out = json::object();
    out["rawText"] = accumulated;
    out["tokens"] = generated_tokens;
    out["passTokens"] = generated_tokens;
    out["complete"] = is_complete;
    out["stoppedEarly"] = stopped_early;
    out["stopReason"] = stop_reason;
    out["canContinue"] = can_continue;
    out["contextUsed"] = context_used;
    out["contextMax"] = impl_->n_ctx;
    out["kvResumed"] = false;
    out["loopGuarded"] = loop_guarded;
    out["encodeMs"] = encode_ms;
    out["decodeMs"] = decode_ms;
    out["tokPerSec"] = tok_per_sec;
    out["visionTokens"] = prompt_tokens;
    out["visionCacheHit"] = vision_cache_hit;
    out["projectorCached"] = projector_kept;
    out["cpuVariant"] = backend.cpu_variant;
    out["backend"] = impl_->active_plan.backend_label();
    out["tier"] = impl_->active_plan.tier_label();
    out["gpuDevice"] = impl_->active_plan.device_description;
    out["visionBackend"] = impl_->vision_backend_label;
    return out.dump();
}

std::string SvgSession::continue_vectorize(uint64_t request_id,
                                           const unsigned char *png_bytes,
                                           size_t png_size,
                                           const std::string &existing_raw_svg,
                                           const VectorizeOptions &options,
                                           const StreamDeltaCallback &on_delta) {
    std::lock_guard<std::mutex> lock(impl_->run);
    Impl::RequestScope scope(*impl_, request_id);

    if (!png_bytes || png_size == 0 || png_size > static_cast<size_t>(kMaxPngBytes)) {
        throw std::runtime_error("Invalid PNG input size for Unlimited-SVG continue");
    }

    const auto resume_started = Clock::now();
    hearth::ai::LlamaRuntime::clear_thread_error();

    hearth::ai::ScopedBackgroundNice bg_nice(4);
    hearth::ai::ScopedBigCoreAffinity affinity(impl_->topology.perf_cores);
    hearth::ai::ThreadPool::ScopedActive active_pool(impl_->workers);
    hearth::ai::ThreadPool::ScopedActive active_batch_pool(impl_->workers_batch);

    const int target_side = options.vision_side > 0 ? std::clamp(options.vision_side, 320, 2048) : 0;
    const uint64_t png_hash = fnv1a_64(png_bytes, png_size);
    const llama_vocab *vocab = llama_model_get_vocab(impl_->model.get());

    llama_pos n_past = 0;
    size_t prompt_tokens = impl_->cached_prompt_tokens;
    bool projector_kept = impl_->cached_projector != nullptr;
    bool vision_cache_hit = false;
    bool kv_resumed = false;
    int prior_tokens = 0;
    std::string accumulated;

    // Fast Path (~25 ms): exact live KV-cache continuation!
    if (impl_->cont_valid &&
        impl_->cont_png_hash == png_hash &&
        impl_->cont_png_size == png_size &&
        impl_->cont_vision_side == target_side &&
        !options.break_repetition &&
        (existing_raw_svg.empty() || existing_raw_svg == impl_->cont_accumulated) &&
        static_cast<int>(impl_->cont_n_past) + (impl_->cont_has_pending_token ? 1 : 0) < impl_->n_ctx - 16) {
        n_past = impl_->cont_n_past;
        prior_tokens = impl_->cont_total_tokens;
        accumulated = impl_->cont_accumulated;
        vision_cache_hit = true;
        kv_resumed = true;

        if (impl_->cont_has_pending_token) {
            common_batch step1(impl_->context.get());
            step1.add(impl_->cont_pending_token, n_past++, 0, true);
            if (llama_process(impl_->context.get(), LLAMA_PROCESS_TYPE_DECODE, step1.get()) != 0) {
                impl_->invalidate_kv_prefix();
                impl_->check_cancelled();
                kv_resumed = false;
                vision_cache_hit = false;
                accumulated.clear();
            }
        }
    }

    // Fallback Path: reuse cached vision prefix (or re-encode image) + prefill cleaned SVG prefix!
    if (!kv_resumed) {
        impl_->invalidate_continuation();
        const std::string clean_prefix = hearth::ai::trim_svg_prefix_for_continue(existing_raw_svg);
        const std::vector<llama_token> prefix_tokens = clean_prefix.empty()
            ? std::vector<llama_token>{}
            : common_tokenize(vocab, clean_prefix, /*add_special*/ false, /*parse_special*/ false);

        if (impl_->kv_prefix_valid &&
            impl_->cached_png_hash == png_hash &&
            impl_->cached_png_size == png_size &&
            impl_->cached_vision_side == target_side &&
            impl_->cached_n_past > 1) {
            llama_memory_t mem = llama_get_memory(impl_->context.get());
            if (!prefix_tokens.empty()) {
                if (llama_memory_seq_rm(mem, 0, impl_->cached_n_past, -1)) {
                    n_past = impl_->cached_n_past;
                    prompt_tokens = impl_->cached_prompt_tokens;
                    vision_cache_hit = true;
                }
            } else {
                if (llama_memory_seq_rm(mem, 0, impl_->cached_n_past - 1, -1)) {
                    common_batch refresh(impl_->context.get());
                    refresh.add(impl_->cached_last_token, impl_->cached_n_past - 1, 0, true);
                    if (llama_process(impl_->context.get(), LLAMA_PROCESS_TYPE_DECODE, refresh.get()) == 0) {
                        n_past = impl_->cached_n_past;
                        prompt_tokens = impl_->cached_prompt_tokens;
                        vision_cache_hit = true;
                    }
                }
            }
            if (!vision_cache_hit) {
                impl_->invalidate_kv_prefix();
            }
        }

        if (!vision_cache_hit) {
            impl_->invalidate_kv_prefix();
            encode_png_fresh(
                png_bytes,
                png_size,
                target_side,
                [&]() { impl_->check_cancelled(); },
                [&](mtmd_bitmap *bitmap) {
                    llama_token last_tok = 0;
                    bool has_last_tok = false;
                    impl_->encode_bitmap_into_kv(
                        bitmap, n_past, prompt_tokens, last_tok, has_last_tok, projector_kept);
                    if (has_last_tok && n_past > 1) {
                        impl_->kv_prefix_valid = true;
                        impl_->cached_png_hash = png_hash;
                        impl_->cached_png_size = png_size;
                        impl_->cached_vision_side = target_side;
                        impl_->cached_n_past = n_past;
                        impl_->cached_prompt_tokens = prompt_tokens;
                        impl_->cached_last_token = last_tok;
                    }
                });
        }

        accumulated = clean_prefix;
        prior_tokens = static_cast<int>(prefix_tokens.size());

        // Check whether there is room left in context to prefill + decode.
        if (static_cast<int>(n_past) + static_cast<int>(prefix_tokens.size()) >= impl_->n_ctx - 32) {
            const auto &backend = hearth::ai::LlamaRuntime::ensure_initialized();
            json out = json::object();
            out["rawText"] = accumulated;
            out["tokens"] = prior_tokens;
            out["passTokens"] = 0;
            out["complete"] = false;
            out["stoppedEarly"] = true;
            out["stopReason"] = "context_full";
            out["canContinue"] = false;
            out["contextUsed"] = impl_->n_ctx;
            out["contextMax"] = impl_->n_ctx;
            out["kvResumed"] = false;
            out["loopGuarded"] = false;
            out["encodeMs"] = elapsed_ms(resume_started);
            out["decodeMs"] = 0.0;
            out["tokPerSec"] = 0.0;
            out["visionTokens"] = prompt_tokens;
            out["visionCacheHit"] = vision_cache_hit;
            out["projectorCached"] = projector_kept;
            out["cpuVariant"] = backend.cpu_variant;
            out["backend"] = impl_->active_plan.backend_label();
            out["tier"] = impl_->active_plan.tier_label();
            out["gpuDevice"] = impl_->active_plan.device_description;
            out["visionBackend"] = impl_->vision_backend_label;
            return out.dump();
        }

        // Prefill cleaned SVG prefix tokens in kBatchSize chunks (using 6-core batch threadpool).
        common_batch prefill(impl_->context.get());
        for (size_t offset = 0; offset < prefix_tokens.size(); offset += kBatchSize) {
            impl_->check_cancelled();
            prefill.clear();
            const size_t chunk_end = std::min(prefix_tokens.size(), offset + static_cast<size_t>(kBatchSize));
            for (size_t i = offset; i < chunk_end; ++i) {
                const bool need_logits = (i + 1 == prefix_tokens.size());
                prefill.add(prefix_tokens[i], n_past++, 0, need_logits);
            }
            if (llama_process(impl_->context.get(), LLAMA_PROCESS_TYPE_DECODE, prefill.get()) != 0) {
                impl_->invalidate_kv_prefix();
                impl_->check_cancelled();
                throw hearth::ai::LlamaRuntime::make_failure(
                    "Unlimited-SVG prefix prefill failed during Continue");
            }
        }
    }

    const double encode_ms = elapsed_ms(resume_started);
    impl_->check_cancelled();

    // Slightly raise sampling entropy if continuing after a repetition-guard or EOG pause.
    const float base_temp = std::clamp(options.temperature, 0.0f, 1.0f);
    const float temp = options.break_repetition ? std::clamp(std::max(base_temp + 0.15f, 0.35f), 0.0f, 1.0f) : base_temp;
    hearth::ai::SamplerPtr sampler(
        llama_sampler_chain_init(llama_sampler_chain_default_params()));
    if (!sampler) {
        throw std::runtime_error("Could not allocate Unlimited-SVG continuation sampler");
    }
    if (temp <= 0.01f) {
        llama_sampler_chain_add(sampler.get(), llama_sampler_init_greedy());
    } else {
        const uint32_t seed = static_cast<uint32_t>(
            LLAMA_DEFAULT_SEED ^ (request_id * 2654435761ULL) ^ static_cast<uint64_t>(n_past));
        llama_sampler_chain_add(sampler.get(), llama_sampler_init_temp(temp));
        llama_sampler_chain_add(sampler.get(), llama_sampler_init_top_p(1.0f, 1));
        llama_sampler_chain_add(sampler.get(), llama_sampler_init_dist(seed));
    }

    const auto decode_started = Clock::now();
    const int room = std::max(0, impl_->n_ctx - static_cast<int>(n_past) - 4);
    const int max_gen = std::min(std::clamp(options.max_tokens, 256, kMaxContext), room);

    common_batch batch(impl_->context.get());
    accumulated.reserve(accumulated.size() + 32768);
    std::string pending;
    pending.reserve(512);
    hearth::ai::SvgRepetitionGuard loop_guard;
    loop_guard.reset_from_prefix(accumulated);

    int pass_tokens = 0;
    int tokens_since_flush = 0;
    bool loop_guarded = false;
    std::string stop_reason = (max_gen <= 0) ? "context_full" : "token_limit";
    bool can_save_live_kv = false;
    bool next_has_pending_token = false;
    llama_token next_pending_token = 0;

    auto flush_pending = [&](bool force) {
        if (!on_delta || pending.empty()) return;
        const size_t safe_len = force ? pending.size() : hearth::ai::valid_utf8_prefix_len(pending);
        if (safe_len == 0) return;
        std::string chunk = pending.substr(0, safe_len);
        pending.erase(0, safe_len);
        tokens_since_flush = 0;
        on_delta(chunk, prior_tokens + pass_tokens);
    };

    for (int step = 0; step < max_gen; ++step) {
        impl_->check_cancelled();
        if (impl_->keep_early.load(std::memory_order_relaxed)) {
            stop_reason = "user_paused";
            can_save_live_kv = true;
            next_has_pending_token = false;
            break;
        }
        if (static_cast<int>(n_past) >= impl_->n_ctx - 2) {
            stop_reason = "context_full";
            can_save_live_kv = false;
            break;
        }

        const llama_token tok = llama_sampler_sample(sampler.get(), impl_->context.get(), -1);
        if (llama_vocab_is_eog(vocab, tok)) {
            stop_reason = "eog";
            can_save_live_kv = false;
            break;
        }

        const std::string piece = common_token_to_piece(vocab, tok, /*special*/ false);
        ++pass_tokens;
        if (!piece.empty()) {
            accumulated.append(piece);
            pending.append(piece);
            ++tokens_since_flush;
        }

        const bool finished_svg = hearth::ai::contains_closing_svg_tail_ci(accumulated);
        const bool hit_tag_end = piece.find('>') != std::string::npos;

        if (!finished_svg && (hit_tag_end || (pass_tokens % 32 == 0))) {
            if (loop_guard.check_and_trim(accumulated)) {
                pending.clear();
                stop_reason = "repetition_guard";
                loop_guarded = true;
                can_save_live_kv = false;
                break;
            }
        }

        if (finished_svg || hit_tag_end || tokens_since_flush >= 6 || pending.size() >= 128) {
            flush_pending(finished_svg);
        }

        if (finished_svg) {
            stop_reason = "complete";
            can_save_live_kv = false;
            break;
        }
        if (accumulated.size() >= kMaxSvgChars) {
            stop_reason = "max_chars";
            can_save_live_kv = false;
            break;
        }
        if (impl_->keep_early.load(std::memory_order_relaxed)) {
            stop_reason = "user_paused";
            can_save_live_kv = true;
            next_has_pending_token = true;
            next_pending_token = tok;
            break;
        }
        if (step + 1 >= max_gen) {
            const bool out_of_ctx = (static_cast<int>(n_past) + 2 >= impl_->n_ctx);
            stop_reason = out_of_ctx ? "context_full" : "token_limit";
            can_save_live_kv = !out_of_ctx;
            next_has_pending_token = true;
            next_pending_token = tok;
            break;
        }

        batch.clear();
        batch.add(tok, n_past++, 0, true);
        if (llama_process(impl_->context.get(), LLAMA_PROCESS_TYPE_DECODE, batch.get()) != 0) {
            impl_->invalidate_kv_prefix();
            impl_->check_cancelled();
            throw hearth::ai::LlamaRuntime::make_failure(
                "Unlimited-SVG continuation decode failed at token " + std::to_string(prior_tokens + pass_tokens));
        }
    }

    flush_pending(true);
    const int total_tokens = prior_tokens + pass_tokens;
    const bool is_complete = (stop_reason == "complete");
    const bool stopped_early = !is_complete;
    const int context_used = static_cast<int>(n_past) + (next_has_pending_token ? 1 : 0);
    const bool can_continue =
        !is_complete &&
        stop_reason != "context_full" &&
        stop_reason != "max_chars" &&
        (context_used < impl_->n_ctx - 64);

    if (can_save_live_kv && can_continue) {
        impl_->cont_valid = true;
        impl_->cont_png_hash = png_hash;
        impl_->cont_png_size = png_size;
        impl_->cont_vision_side = target_side;
        impl_->cont_n_past = n_past;
        impl_->cont_has_pending_token = next_has_pending_token;
        impl_->cont_pending_token = next_pending_token;
        impl_->cont_total_tokens = total_tokens;
        impl_->cont_accumulated = accumulated;
    } else {
        impl_->invalidate_continuation();
    }

    const double decode_ms = elapsed_ms(decode_started);
    const double tok_per_sec = decode_ms > 1.0 ? (pass_tokens * 1000.0 / decode_ms) : 0.0;
    const auto &backend = hearth::ai::LlamaRuntime::ensure_initialized();

#ifdef __ANDROID__
    __android_log_print(
        ANDROID_LOG_INFO,
        "HearthSvg",
        "SVG continue: +%d tok (total %d, %.1f tok/s), kvResumed=%d, stop=%s, ctx=%d/%d",
        pass_tokens,
        total_tokens,
        tok_per_sec,
        kv_resumed ? 1 : 0,
        stop_reason.c_str(),
        context_used,
        impl_->n_ctx);
#endif

    json out = json::object();
    out["rawText"] = accumulated;
    out["tokens"] = total_tokens;
    out["passTokens"] = pass_tokens;
    out["complete"] = is_complete;
    out["stoppedEarly"] = stopped_early;
    out["stopReason"] = stop_reason;
    out["canContinue"] = can_continue;
    out["contextUsed"] = context_used;
    out["contextMax"] = impl_->n_ctx;
    out["kvResumed"] = kv_resumed;
    out["loopGuarded"] = loop_guarded;
    out["encodeMs"] = encode_ms;
    out["decodeMs"] = decode_ms;
    out["tokPerSec"] = tok_per_sec;
    out["visionTokens"] = prompt_tokens;
    out["visionCacheHit"] = vision_cache_hit;
    out["projectorCached"] = projector_kept;
    out["cpuVariant"] = backend.cpu_variant;
    out["backend"] = impl_->active_plan.backend_label();
    out["tier"] = impl_->active_plan.tier_label();
    out["gpuDevice"] = impl_->active_plan.device_description;
    out["visionBackend"] = impl_->vision_backend_label;
    return out.dump();
}

std::string SvgSession::benchmark(uint64_t request_id) {
    std::lock_guard<std::mutex> lock(impl_->run);
    Impl::RequestScope scope(*impl_, request_id);

    hearth::ai::LlamaRuntime::clear_thread_error();
    hearth::ai::ScopedBackgroundNice bg_nice(4);
    hearth::ai::ScopedBigCoreAffinity affinity(impl_->topology.perf_cores);
    hearth::ai::ThreadPool::ScopedActive active_pool(impl_->workers);
    hearth::ai::ThreadPool::ScopedActive active_batch_pool(impl_->workers_batch);
    impl_->invalidate_kv_prefix();

    constexpr int kBenchSide = 640;
    auto rgb = generate_synthetic_benchmark_rgb(kBenchSide);
    hearth::ai::BitmapPtr bitmap(
        mtmd_bitmap_init(static_cast<uint32_t>(kBenchSide), static_cast<uint32_t>(kBenchSide), rgb.data()));
    if (!bitmap) {
        throw std::runtime_error("Could not allocate synthetic benchmark bitmap");
    }

    const auto vision_started = Clock::now();
    llama_pos n_past = 0;
    size_t prompt_tokens = 0;
    llama_token last_tok = 0;
    bool has_last_tok = false;
    bool projector_kept = false;
    impl_->encode_bitmap_into_kv(
        bitmap.get(), n_past, prompt_tokens, last_tok, has_last_tok, projector_kept);
    bitmap.reset();
    const double vision_encode_ms = elapsed_ms(vision_started);
    impl_->check_cancelled();

    // Autoregressive greedy MoE decode benchmark (64 tokens).
    hearth::ai::SamplerPtr sampler(
        llama_sampler_chain_init(llama_sampler_chain_default_params()));
    llama_sampler_chain_add(sampler.get(), llama_sampler_init_greedy());

    const auto decode_started = Clock::now();
    const llama_vocab *vocab = llama_model_get_vocab(impl_->model.get());
    common_batch batch(impl_->context.get());
    int decoded = 0;
    for (int i = 0; i < kBenchmarkDecodeTokens; ++i) {
        impl_->check_cancelled();
        const llama_token tok = llama_sampler_sample(sampler.get(), impl_->context.get(), -1);
        ++decoded;
        if (llama_vocab_is_eog(vocab, tok)) break;
        if (i + 1 < kBenchmarkDecodeTokens) {
            batch.clear();
            batch.add(tok, n_past++, 0, true);
            if (llama_process(impl_->context.get(), LLAMA_PROCESS_TYPE_DECODE, batch.get()) != 0) {
                impl_->check_cancelled();
                throw hearth::ai::LlamaRuntime::make_failure("Benchmark decode failed");
            }
        }
    }
    const double decode_ms = elapsed_ms(decode_started);
    const double decode_tps = decode_ms > 1.0 ? (decoded * 1000.0 / decode_ms) : 0.0;
    const double prefill_tps = vision_encode_ms > 1.0 ? (prompt_tokens * 1000.0 / vision_encode_ms) : 0.0;
    const double vision_only_ms = impl_->last_vision_only_ms;
    const double llm_prefill_ms = impl_->last_llm_prefill_ms;
    const double llm_prefill_tps = llm_prefill_ms > 1.0 ? (prompt_tokens * 1000.0 / llm_prefill_ms) : 0.0;

    // Clean KV state after benchmark so real user images start fresh.
    llama_memory_clear(llama_get_memory(impl_->context.get()), true);
    impl_->invalidate_kv_prefix();

    json out = impl_->session_telemetry_json();
    out["visionEncodeMs"] = vision_encode_ms;
    out["visionOnlyMs"] = vision_only_ms;
    out["llmPrefillMs"] = llm_prefill_ms;
    out["llmPrefillTokPerSec"] = llm_prefill_tps;
    out["visionTokens"] = prompt_tokens;
    out["prefillTokPerSec"] = prefill_tps;
    out["decodeMs"] = decode_ms;
    out["decodeTokens"] = decoded;
    out["decodeTokPerSec"] = decode_tps;
    out["projectorCached"] = projector_kept;
    return out.dump();
}

} // namespace hearth::svg
