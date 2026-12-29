// Reusable ARM64 big.LITTLE CPU topology, runtime ISA feature probing, memory budget
// inspection, and ggml threadpool configuration for Hearth's on-device AI engines.
// Informed by Sal7one/Hearth common/cpu_affinity.h and upstream ggml-cpu/kleidiai topology probes.
#pragma once

#include <algorithm>
#include <cerrno>
#include <cstdint>
#include <cstring>
#include <fstream>
#include <sstream>
#include <string>
#include <utility>
#include <vector>

#if defined(__linux__) || defined(__ANDROID__)
#include <sched.h>
#include <sys/auxv.h>
#include <sys/resource.h>
#include <unistd.h>
#if defined(__aarch64__)
#include <asm/hwcap.h>
#endif
#endif

#include "ggml.h"

namespace hearth::ai {

struct CpuIsaFeatures {
    bool neon = false;
    bool fp16 = false;
    bool dotprod = false;
    bool i8mm = false;
    bool bf16 = false;
    bool sve = false;
    bool sve2 = false;
    bool sme = false;
    bool sme2 = false;

    std::string summary() const {
        std::string out;
        auto add = [&](bool on, const char *name) {
            if (!on) return;
            if (!out.empty()) out += '+';
            out += name;
        };
        add(neon, "neon");
        add(fp16, "fp16");
        add(dotprod, "dotprod");
        add(i8mm, "i8mm");
        add(bf16, "bf16");
        add(sve, "sve");
        add(sve2, "sve2");
        add(sme, "sme");
        add(sme2, "sme2");
        return out.empty() ? std::string("generic") : out;
    }
};

struct CpuCoreSpec {
    int id = 0;
    long max_freq_khz = 0;
    bool online = true;
};

struct CpuTopology {
    int total_cores = 1;
    std::vector<int> perf_cores;       // Prime + Big performance cores (sorted highest freq first)
    std::vector<int> efficiency_cores; // LITTLE cores excluded from barrier-sensitive inference
    CpuIsaFeatures isa;
    int64_t mem_available_mib = -1;    // From /proc/meminfo (-1 if unavailable)
};

inline CpuIsaFeatures probe_arm64_isa() {
    CpuIsaFeatures f;
#if defined(__aarch64__) && (defined(__linux__) || defined(__ANDROID__))
    const unsigned long hwcap = getauxval(AT_HWCAP);
    const unsigned long hwcap2 = getauxval(AT_HWCAP2);
    f.neon = true; // Mandatory on AArch64.
#ifdef HWCAP_FPHP
    f.fp16 = (hwcap & HWCAP_FPHP) != 0;
#endif
#ifdef HWCAP_ASIMDHP
    f.fp16 = f.fp16 && ((hwcap & HWCAP_ASIMDHP) != 0);
#endif
#ifdef HWCAP_ASIMDDP
    f.dotprod = (hwcap & HWCAP_ASIMDDP) != 0;
#endif
#ifdef HWCAP_SVE
    f.sve = (hwcap & HWCAP_SVE) != 0;
#endif
#ifdef HWCAP2_I8MM
    f.i8mm = (hwcap2 & HWCAP2_I8MM) != 0;
#else
    f.i8mm = (hwcap2 & (1UL << 13)) != 0;
#endif
#ifdef HWCAP2_BF16
    f.bf16 = (hwcap2 & HWCAP2_BF16) != 0;
#else
    f.bf16 = (hwcap2 & (1UL << 14)) != 0;
#endif
#ifdef HWCAP2_SVE2
    f.sve2 = (hwcap2 & HWCAP2_SVE2) != 0;
#else
    f.sve2 = (hwcap2 & (1UL << 1)) != 0;
#endif
#ifdef HWCAP2_SME
    f.sme = (hwcap2 & HWCAP2_SME) != 0;
#else
    f.sme = (hwcap2 & (1UL << 23)) != 0;
#endif
#ifdef HWCAP2_SME2
    f.sme2 = (hwcap2 & HWCAP2_SME2) != 0;
#else
    f.sme2 = (hwcap2 & (1UL << 37)) != 0;
#endif
#elif defined(__aarch64__)
    f.neon = true;
#endif
    return f;
}

// Pure cluster classifier separated from sysfs I/O so host unit tests can verify tri-cluster
// (1+3+4 Snapdragon 8 Gen 1/2/3, 2+2+4 Tensor, 2+6 Snapdragon 8 Elite, 4+4 mid-range) topologies.
inline void classify_perf_cores(const std::vector<CpuCoreSpec> &cores,
                                std::vector<int> &out_perf,
                                std::vector<int> &out_eff) {
    out_perf.clear();
    out_eff.clear();

    std::vector<CpuCoreSpec> online;
    online.reserve(cores.size());
    for (const auto &c : cores) {
        if (c.online && c.id >= 0 && c.id < GGML_MAX_N_THREADS) {
            online.push_back(c);
        }
    }
    if (online.empty()) return;

    long max_freq = 0;
    long min_freq = 0;
    for (const auto &c : online) {
        if (c.max_freq_khz > 0) {
            if (max_freq == 0 || c.max_freq_khz > max_freq) max_freq = c.max_freq_khz;
            if (min_freq == 0 || c.max_freq_khz < min_freq) min_freq = c.max_freq_khz;
        }
    }

    // Collect distinct frequency tiers sorted ascending (smallest = LITTLE efficiency tier).
    std::vector<long> tiers;
    for (const auto &c : online) {
        if (c.max_freq_khz > 0) tiers.push_back(c.max_freq_khz);
    }
    std::sort(tiers.begin(), tiers.end());
    tiers.erase(std::unique(tiers.begin(), tiers.end()), tiers.end());

    const bool heterogeneous =
        tiers.size() >= 2 && max_freq > 0 && min_freq > 0 &&
        (static_cast<double>(min_freq) / static_cast<double>(max_freq) < 0.78);

    if (heterogeneous) {
        // Drop the lowest efficiency tier (LITTLE cores) whenever Prime + Big cores give >= 2 threads.
        // Example: Snapdragon 8 Gen 1 (1x3.0 + 3x2.5 + 4x1.8 GHz) -> picks all 4 Prime+Big cores.
        // Example: Pixel Tensor (2x2.85 + 2x2.35 + 4x1.8 GHz)     -> picks all 4 Prime+Big cores.
        // Example: Snapdragon 8 Elite (2x4.32 + 6x3.53 GHz)       -> ratio 0.817 >= 0.78 -> all 8 perf!
        const long little_cap = static_cast<long>(tiers.front() * 1.04);
        std::vector<CpuCoreSpec> perf_candidates;
        std::vector<CpuCoreSpec> eff_candidates;
        for (const auto &c : online) {
            if (c.max_freq_khz > little_cap) {
                perf_candidates.push_back(c);
            } else {
                eff_candidates.push_back(c);
            }
        }
        if (perf_candidates.size() >= 2) {
            std::sort(perf_candidates.begin(), perf_candidates.end(),
                      [](const CpuCoreSpec &a, const CpuCoreSpec &b) {
                          if (a.max_freq_khz != b.max_freq_khz) return a.max_freq_khz > b.max_freq_khz;
                          return a.id > b.id;
                      });
            for (const auto &c : perf_candidates) out_perf.push_back(c.id);
            for (const auto &c : eff_candidates) out_eff.push_back(c.id);
            return;
        }
    }

    // Homogeneous SoC or sysfs unreadable: prefer higher-numbered cores (big cluster convention on Android).
    std::sort(online.begin(), online.end(), [](const CpuCoreSpec &a, const CpuCoreSpec &b) {
        if (a.max_freq_khz != b.max_freq_khz) return a.max_freq_khz > b.max_freq_khz;
        return a.id > b.id;
    });
    for (const auto &c : online) out_perf.push_back(c.id);
}

inline int64_t read_mem_available_mib() {
#if defined(__linux__) || defined(__ANDROID__)
    std::ifstream in("/proc/meminfo");
    if (!in) return -1;
    std::string key;
    int64_t kb = 0;
    std::string unit;
    while (in >> key >> kb >> unit) {
        if (key == "MemAvailable:") {
            return kb / 1024;
        }
    }
#endif
    return -1;
}

inline CpuTopology detect_cpu_topology() {
    CpuTopology topo;
    topo.isa = probe_arm64_isa();
    topo.mem_available_mib = read_mem_available_mib();

#if defined(__linux__) || defined(__ANDROID__)
    long n = sysconf(_SC_NPROCESSORS_CONF);
    if (n <= 0) n = sysconf(_SC_NPROCESSORS_ONLN);
    if (n <= 0) n = 4;
    if (n > GGML_MAX_N_THREADS) n = GGML_MAX_N_THREADS;
    topo.total_cores = static_cast<int>(n);

    std::vector<CpuCoreSpec> specs;
    specs.reserve(static_cast<size_t>(topo.total_cores));
    for (int id = 0; id < topo.total_cores; ++id) {
        CpuCoreSpec s;
        s.id = id;
        s.online = true;
        {
            std::ifstream on("/sys/devices/system/cpu/cpu" + std::to_string(id) + "/online");
            int flag = 1;
            if (on && (on >> flag)) s.online = (flag != 0);
        }
        {
            std::ifstream freq("/sys/devices/system/cpu/cpu" + std::to_string(id) + "/cpufreq/cpuinfo_max_freq");
            long khz = 0;
            if (freq && (freq >> khz) && khz > 0) s.max_freq_khz = khz;
        }
        specs.push_back(s);
    }
    classify_perf_cores(specs, topo.perf_cores, topo.efficiency_cores);
#else
    topo.total_cores = 4;
    topo.perf_cores = {0, 1, 2, 3};
#endif

    if (topo.perf_cores.empty()) {
        const int half = std::max(1, topo.total_cores / 2);
        for (int i = topo.total_cores - 1; i >= topo.total_cores - half; --i) {
            topo.perf_cores.push_back(i);
        }
    }
    return topo;
}

// Recommended thread count for memory-bandwidth-bound token decode: matches the Prime+Big
// core cluster (clamped 2..4 by default on mobile so Android SurfaceFlinger/UI & GPU driver
// threads keep clean headroom and DRAM bandwidth stays saturated without thermal cliff).
inline int recommended_perf_threads(const CpuTopology &topo, int requested_threads = 0) {
    const int cluster_n = static_cast<int>(topo.perf_cores.size());
    const int auto_n = std::clamp(cluster_n > 0 ? cluster_n : (topo.total_cores / 2), 2, 4);
    if (requested_threads <= 0) return auto_n;
    if (cluster_n >= 2 && requested_threads > cluster_n) {
        return cluster_n; // Never spill over onto slow LITTLE cores if a clean perf cluster exists.
    }
    return std::clamp(requested_threads, 1, 8);
}

// Recommended thread count for compute-bound SAM+CLIP vision encoding & prompt prefill GEMMs:
// on 6-8 all-performance-core SoCs (e.g. Snapdragon 8 Elite 2+6 Oryon, Dimensity 9400), scales up
// to 6 performance cores while ALWAYS leaving >= 2 full performance cores free for 120 Hz UI/touch.
inline int recommended_vision_threads(const CpuTopology &topo, int requested_threads = 0) {
    const int cluster_n = static_cast<int>(topo.perf_cores.size());
    if (requested_threads > 0) {
        if (cluster_n >= 2 && requested_threads > cluster_n) {
            return cluster_n;
        }
        return std::clamp(requested_threads, 1, 8);
    }
    if (cluster_n >= 6) {
        return std::clamp(cluster_n - 2, 4, 6);
    }
    return recommended_perf_threads(topo, 0);
}

// Builds a ggml_threadpool_params targeting the detected Prime + Big cluster safely on Android:
// - Uses GGML_SCHED_PRIO_NORMAL (never SCHED_FIFO / MEDIUM!) so Android UI & SurfaceFlinger are
//   never preempted or frozen during heavy multi-second vision or MoE inference.
// - Defaults active_poll = 0 (futex sleep, 0.0% CPU burn during mtmd/GPU phases & idle).
// - Sets strict_cpu = false while keeping cpumask on Prime+Big cores so CFS balances without
//   hard-locking individual cores away from the display compositor or touch input.
inline ggml_threadpool_params make_perf_threadpool_params(const CpuTopology &topo,
                                                          int threads,
                                                          uint32_t active_poll = 0,
                                                          bool start_paused = true) {
    const int n = std::clamp(threads, 1, GGML_MAX_N_THREADS);
    auto params = ggml_threadpool_params_default(n);
    std::memset(params.cpumask, 0, sizeof(params.cpumask));

    int assigned = 0;
    for (int core_id : topo.perf_cores) {
        if (core_id >= 0 && core_id < GGML_MAX_N_THREADS) {
            params.cpumask[core_id] = true;
            ++assigned;
        }
    }
    (void) assigned;
    params.strict_cpu = false;
    params.prio = GGML_SCHED_PRIO_NORMAL;
    params.poll = active_poll;
    params.paused = start_paused;
    return params;
}

// Slightly lowers the calling inference thread's Linux nice value (+4) on Android so Compose UI,
// RenderThread, SurfaceFlinger, and touch input stay 60-120 fps responsive during multi-second passes.
class ScopedBackgroundNice {
public:
    explicit ScopedBackgroundNice(int target_nice = 4) {
#if defined(__ANDROID__)
        errno = 0;
        const int cur = getpriority(PRIO_PROCESS, 0);
        if (errno == 0) {
            saved_ = cur;
            has_saved_ = true;
            if (cur < target_nice) {
                applied_ = (setpriority(PRIO_PROCESS, 0, target_nice) == 0);
            }
        }
#else
        (void) target_nice;
#endif
    }

    ~ScopedBackgroundNice() {
#if defined(__ANDROID__)
        if (applied_ && has_saved_) {
            setpriority(PRIO_PROCESS, 0, saved_);
        }
#endif
    }

    ScopedBackgroundNice(const ScopedBackgroundNice &) = delete;
    ScopedBackgroundNice &operator=(const ScopedBackgroundNice &) = delete;

private:
#if defined(__ANDROID__)
    int saved_ = 0;
    bool has_saved_ = false;
    bool applied_ = false;
#endif
};

// RAII affinity scoper for the calling thread: child threads spawned by libmtmd's SAM+CLIP
// vision graph automatically inherit Linux sched_setaffinity, keeping vision encoding on Big cores too.
class ScopedBigCoreAffinity {
public:
    explicit ScopedBigCoreAffinity(const std::vector<int> &cores) {
#if defined(__linux__) || defined(__ANDROID__)
        if (cores.empty()) return;
        CPU_ZERO(&saved_);
        if (sched_getaffinity(0, sizeof(cpu_set_t), &saved_) == 0) {
            has_saved_ = true;
        }
        cpu_set_t next;
        CPU_ZERO(&next);
        int count = 0;
        for (int c : cores) {
            if (c >= 0 && c < CPU_SETSIZE) {
                CPU_SET(c, &next);
                ++count;
            }
        }
        if (count > 0) {
            applied_ = (sched_setaffinity(0, sizeof(cpu_set_t), &next) == 0);
        }
#else
        (void) cores;
#endif
    }

    ~ScopedBigCoreAffinity() {
#if defined(__linux__) || defined(__ANDROID__)
        if (applied_ && has_saved_) {
            sched_setaffinity(0, sizeof(cpu_set_t), &saved_);
        }
#endif
    }

    ScopedBigCoreAffinity(const ScopedBigCoreAffinity &) = delete;
    ScopedBigCoreAffinity &operator=(const ScopedBigCoreAffinity &) = delete;

private:
#if defined(__linux__) || defined(__ANDROID__)
    cpu_set_t saved_{};
    bool has_saved_ = false;
    bool applied_ = false;
#endif
};

} // namespace hearth::ai
