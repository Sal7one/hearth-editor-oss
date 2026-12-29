// Dynamic zero-DT_NEEDED OpenCL driver loader & Adreno GPU prober for Android ARM64.
// Never links against vendor libOpenCL.so at build time; opens Android's manifest-exposed
// public libOpenCL.so (or libOpenCL-pixel.so) only when OpenCL is explicitly probed/selected.
#pragma once

#ifndef CL_TARGET_OPENCL_VERSION
#define CL_TARGET_OPENCL_VERSION 300
#endif
#ifndef CL_USE_DEPRECATED_OPENCL_1_2_APIS
#define CL_USE_DEPRECATED_OPENCL_1_2_APIS
#endif

#include <CL/cl.h>
#include <cstdint>
#include <cstdlib>
#include <stdexcept>
#include <string>
#include <vector>

#if defined(__ANDROID__) || defined(__linux__)
#include <dlfcn.h>
#endif

namespace hearth::opencl {

struct AdrenoDeviceInfo {
    bool available = false;
    int platform_index = -1;
    std::string name;
    std::string version;
    std::string driver_version;
    uint64_t global_mem_bytes = 0;
    uint64_t max_alloc_bytes = 0;
    bool has_fp16 = false;
    bool has_dot_product = false;
    std::string reason;
};

#if defined(__ANDROID__) || defined(__linux__)

inline void *driver_handle(std::string *out_error = nullptr) {
    static void *cached = nullptr;
    static std::string cached_err;
    static bool attempted = false;
    if (!attempted) {
        attempted = true;
        static constexpr const char *kCandidates[] = {
            "libOpenCL.so",
            "libOpenCL-pixel.so",
            "libOpenCL.so.1",
        };
        std::string last_err;
        for (const char *soname : kCandidates) {
            dlerror();
            void *h = dlopen(soname, RTLD_NOW | RTLD_LOCAL);
            if (h) {
                cached = h;
                break;
            }
            const char *err = dlerror();
            if (err && *err) {
                last_err = err;
            }
        }
        if (!cached) {
            cached_err = last_err.empty()
                ? "Public libOpenCL.so is not exposed on this device"
                : ("OpenCL driver unavailable: " + last_err);
        }
    }
    if (out_error) *out_error = cached_err;
    return cached;
}

inline void *driver() {
    std::string err;
    void *h = driver_handle(&err);
    if (!h) {
        throw std::runtime_error(err + ". Use Vulkan or CPU.");
    }
    return h;
}

template <typename Fn>
inline Fn resolve(const char *symbol) {
    dlerror();
    void *addr = dlsym(driver(), symbol);
    const char *err = dlerror();
    if (!addr || err) {
        throw std::runtime_error(
            std::string("OpenCL driver missing symbol ") + symbol +
            (err ? (std::string(": ") + err) : "") + ". Use Vulkan or CPU.");
    }
    return reinterpret_cast<Fn>(addr);
}

inline std::string query_device_string(
    decltype(&::clGetDeviceInfo) get_info,
    cl_device_id dev,
    cl_device_info param) {
    size_t sz = 0;
    if (get_info(dev, param, 0, nullptr, &sz) != CL_SUCCESS || sz == 0 || sz > 65536) {
        return {};
    }
    std::vector<char> buf(sz + 1, '\0');
    if (get_info(dev, param, sz, buf.data(), nullptr) != CL_SUCCESS) {
        return {};
    }
    return std::string(buf.data());
}

// Non-throwing probe for Adreno GPU + FP16 + compiler support. When available, pins
// GGML_OPENCL_PLATFORM and GGML_OPENCL_DEVICE so ggml-opencl never picks a CPU OpenCL platform.
inline AdrenoDeviceInfo probe_adreno() {
    AdrenoDeviceInfo info;
    std::string dl_err;
    void *h = driver_handle(&dl_err);
    if (!h) {
        info.reason = dl_err;
        return info;
    }

    auto resolve_opt = [&](const char *sym) -> void * {
        dlerror();
        void *p = dlsym(h, sym);
        return dlerror() ? nullptr : p;
    };

    // Ensure essential teardown & runtime symbols exist before any OpenCL context is constructed.
    static constexpr const char *kRequiredSyms[] = {
        "clGetPlatformIDs",
        "clGetDeviceIDs",
        "clGetDeviceInfo",
        "clReleaseEvent",
        "clReleaseKernel",
        "clReleaseMemObject",
        "clReleaseProgram",
        "clFinish",
        "clFlush",
    };
    for (const char *sym : kRequiredSyms) {
        if (!resolve_opt(sym)) {
            info.reason = std::string("Vendor libOpenCL.so is missing required symbol ") + sym;
            return info;
        }
    }

    auto p_get_platforms = reinterpret_cast<decltype(&::clGetPlatformIDs)>(resolve_opt("clGetPlatformIDs"));
    auto p_get_devices = reinterpret_cast<decltype(&::clGetDeviceIDs)>(resolve_opt("clGetDeviceIDs"));
    auto p_get_dev_info = reinterpret_cast<decltype(&::clGetDeviceInfo)>(resolve_opt("clGetDeviceInfo"));

    cl_uint n_platforms = 0;
    if (p_get_platforms(0, nullptr, &n_platforms) != CL_SUCCESS || n_platforms == 0 || n_platforms > 16) {
        info.reason = "No OpenCL platform found";
        return info;
    }
    std::vector<cl_platform_id> platforms(n_platforms);
    if (p_get_platforms(n_platforms, platforms.data(), nullptr) != CL_SUCCESS) {
        info.reason = "OpenCL platform enumeration failed";
        return info;
    }

    for (cl_uint p = 0; p < n_platforms; ++p) {
        cl_uint n_devs = 0;
        const cl_int rc = p_get_devices(platforms[p], CL_DEVICE_TYPE_GPU, 0, nullptr, &n_devs);
        if (rc != CL_SUCCESS || n_devs == 0 || n_devs > 16) continue;
        std::vector<cl_device_id> devs(n_devs);
        if (p_get_devices(platforms[p], CL_DEVICE_TYPE_GPU, n_devs, devs.data(), nullptr) != CL_SUCCESS) {
            continue;
        }
        for (cl_device_id dev : devs) {
            const std::string name = query_device_string(p_get_dev_info, dev, CL_DEVICE_NAME);
            if (name.find("Adreno") == std::string::npos) continue;

            cl_bool avail = CL_FALSE;
            cl_bool compiler = CL_FALSE;
            p_get_dev_info(dev, CL_DEVICE_AVAILABLE, sizeof(avail), &avail, nullptr);
            p_get_dev_info(dev, CL_DEVICE_COMPILER_AVAILABLE, sizeof(compiler), &compiler, nullptr);
            if (!avail || !compiler) {
                info.reason = "Adreno OpenCL device or compiler unavailable";
                return info;
            }

            const std::string exts = query_device_string(p_get_dev_info, dev, CL_DEVICE_EXTENSIONS);
            const bool has_fp16 = exts.find("cl_khr_fp16") != std::string::npos;
            if (!has_fp16) {
                info.reason = "Adreno OpenCL lacks cl_khr_fp16";
                return info;
            }

            cl_ulong global_mem = 0;
            cl_ulong max_alloc = 0;
            p_get_dev_info(dev, CL_DEVICE_GLOBAL_MEM_SIZE, sizeof(global_mem), &global_mem, nullptr);
            p_get_dev_info(dev, CL_DEVICE_MAX_MEM_ALLOC_SIZE, sizeof(max_alloc), &max_alloc, nullptr);

            const std::string plat_str = std::to_string(p);
            setenv("GGML_OPENCL_PLATFORM", plat_str.c_str(), 1);
            setenv("GGML_OPENCL_DEVICE", name.c_str(), 1);

            info.available = true;
            info.platform_index = static_cast<int>(p);
            info.name = name;
            info.version = query_device_string(p_get_dev_info, dev, CL_DEVICE_VERSION);
            info.driver_version = query_device_string(p_get_dev_info, dev, CL_DRIVER_VERSION);
            info.global_mem_bytes = static_cast<uint64_t>(global_mem);
            info.max_alloc_bytes = static_cast<uint64_t>(max_alloc);
            info.has_fp16 = true;
            info.has_dot_product =
                exts.find("cl_khr_integer_dot_product") != std::string::npos ||
                exts.find("cl_qcom_dot_product") != std::string::npos;
            return info;
        }
    }

    info.reason = "No Qualcomm Adreno OpenCL GPU detected";
    return info;
}

#endif // __ANDROID__ || __linux__

} // namespace hearth::opencl
