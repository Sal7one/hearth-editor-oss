#!/usr/bin/env python3
"""Generate an Adreno-safe, Android-diagnostic build copy of ggml-vulkan.cpp without touching upstream.

Fixes three mobile Android Vulkan issues while leaving the pinned llama.cpp checkout unmodified:
1. Qualcomm proprietary Adreno drivers (Adreno 7xx/830 QGLC, llama.cpp #12421 & #28635) fail
   vkCreateComputePipelines with VK_ERROR_UNKNOWN on subgroup-only (_subgroup_no_shmem)
   mul_mat_vec shaders. Mirror upstream's Imagination proprietary workaround for Qualcomm
   proprietary drivers (leaving Mesa Turnip untouched) so mul_mat_vec uses shared-memory reduction.
2. Only enable VK_KHR_pipeline_executable_properties (eCaptureStatisticsKHR) when
   GGML_VK_PIPELINE_STATS is explicitly requested, avoiding extra QGLC shader-statistics work.
3. Log the failing pipeline name through GGML_LOG_ERROR and include it in the thrown exception
   (instead of writing only to std::cerr, which is discarded on Android).
"""
import argparse
from pathlib import Path


def replace_exact(source: str, target: str, replacement: str, label: str) -> str:
    count = source.count(target)
    if count != 1:
        raise SystemExit(
            f"Unexpected ggml-vulkan.cpp anchor '{label}': found {count} matches (expected 1)"
        )
    return source.replace(target, replacement, 1)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--source", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()

    source = args.source.read_text(encoding="utf-8")

    # 1. Surface the exact failing compute pipeline name to GGML_LOG_ERROR and exception callers.
    source = replace_exact(
        source,
        """    try {
        pipeline->pipeline = device->device.createComputePipeline(VK_NULL_HANDLE, compute_pipeline_create_info).value;
    } catch (const vk::SystemError& e) {
        std::cerr << "ggml_vulkan: compute pipeline creation failed for " << pipeline->name << ": " << e.what() << std::endl;
        throw;
    }""",
        """    try {
        pipeline->pipeline = device->device.createComputePipeline(VK_NULL_HANDLE, compute_pipeline_create_info).value;
    } catch (const vk::SystemError& e) {
        const std::string msg = "ggml_vulkan: compute pipeline creation failed for " + pipeline->name + ": " + e.what();
        GGML_LOG_ERROR("%s\\n", msg.c_str());
        throw std::runtime_error(msg);
    }""",
        "createComputePipeline catch",
    )

    # 2. Avoid Qualcomm proprietary QGLC _subgroup_no_shmem mul_mat_vec compiler crash (#12421/#28635).
    source = replace_exact(
        source,
        """    const bool use_subgroups = device->subgroup_arithmetic;
    // The Imagination proprietary compiler rejects the subgroup-only dequant mul_mat_vec
    // shaders that require a subgroup size >= 16; fall back to shared-memory reduction.
    const bool is_imagination_proprietary =
        device->driver_id == vk::DriverId::eImaginationProprietary;
    // Ensure a subgroup size >= 16 is available
    const bool use_subgroups16 = use_subgroups && subgroup_min_size_16 && !is_imagination_proprietary;""",
        """    // Qualcomm proprietary Adreno Vulkan drivers (Adreno 7xx/830 QGLC, llama.cpp #12421/#28635)
    // reject subgroup-only (_subgroup_no_shmem) mul_mat_vec shaders with VK_ERROR_UNKNOWN.
    // Fall back to shared-memory reduction on Qualcomm proprietary while leaving Mesa Turnip untouched.
    const bool is_qualcomm_proprietary =
        device->driver_id == vk::DriverId::eQualcommProprietary ||
        (device->vendor_id == VK_VENDOR_ID_QUALCOMM && device->driver_id != vk::DriverId::eMesaTurnip);
    const bool use_subgroups = device->subgroup_arithmetic && !is_qualcomm_proprietary;
    // The Imagination proprietary compiler rejects the subgroup-only dequant mul_mat_vec
    // shaders that require a subgroup size >= 16; fall back to shared-memory reduction.
    const bool is_imagination_proprietary =
        device->driver_id == vk::DriverId::eImaginationProprietary;
    // Ensure a subgroup size >= 16 is available
    const bool use_subgroups16 = use_subgroups && subgroup_min_size_16 && !is_imagination_proprietary;""",
        "mul_mat_vec use_subgroups",
    )

    # 2b. Avoid forcing requiredSubgroupSize on q8_1 mul_mat_vec pipelines when use_subgroups is false.
    source = replace_exact(
        source,
        """                const uint32_t subgroup_size_int = (device->vendor_id == VK_VENDOR_ID_INTEL && device->subgroup_size_control) ? device->subgroup_min_size : device->subgroup_size;
                const uint32_t wg_size_subgroup_int = (w == DMMV_WG_SIZE_SUBGROUP) ? subgroup_size_int : (subgroup_size_int * 4);""",
        """                const uint32_t subgroup_size_int = (device->vendor_id == VK_VENDOR_ID_INTEL && device->subgroup_size_control) ? device->subgroup_min_size : device->subgroup_size;
                const uint32_t wg_size_subgroup_int = (w == DMMV_WG_SIZE_SUBGROUP) ? subgroup_size_int : (subgroup_size_int * 4);
                const uint32_t force_subgroup_size_int = use_subgroups ? subgroup_size_int : 0;""",
        "mul_mat_vec_q8_1 subgroup_size_int",
    )
    source = replace_exact(
        source,
        """            const uint32_t subgroup_size_int = (device->vendor_id == VK_VENDOR_ID_INTEL && device->subgroup_size_control) ? device->subgroup_min_size : device->subgroup_size;
            const uint32_t wg_size_subgroup_int = (w == DMMV_WG_SIZE_SUBGROUP) ? subgroup_size_int : (subgroup_size_int * 4);""",
        """            const uint32_t subgroup_size_int = (device->vendor_id == VK_VENDOR_ID_INTEL && device->subgroup_size_control) ? device->subgroup_min_size : device->subgroup_size;
            const uint32_t wg_size_subgroup_int = (w == DMMV_WG_SIZE_SUBGROUP) ? subgroup_size_int : (subgroup_size_int * 4);
            const uint32_t force_subgroup_size_int = use_subgroups ? subgroup_size_int : 0;""",
        "mul_mat_vec_id_q8_1 subgroup_size_int",
    )
    old_mmvq_tail = ", 1, true, use_subgroups, subgroup_size_int);"
    new_mmvq_tail = ", 1, true, use_subgroups, force_subgroup_size_int);"
    mmvq_tail_count = source.count(old_mmvq_tail)
    if mmvq_tail_count != 30:
        raise SystemExit(
            f"Unexpected ggml-vulkan.cpp mmvq tail count: {mmvq_tail_count} (expected 30)"
        )
    source = source.replace(old_mmvq_tail, new_mmvq_tail)

    # 3. Only enable VK_KHR_pipeline_executable_properties when GGML_VK_PIPELINE_STATS is set.
    source = replace_exact(
        source,
        """            } else if (strcmp("VK_KHR_pipeline_executable_properties", properties.extensionName) == 0) {
                pipeline_executable_properties_support = true;""",
        """            } else if (strcmp("VK_KHR_pipeline_executable_properties", properties.extensionName) == 0 &&
                       getenv("GGML_VK_PIPELINE_STATS")) {
                pipeline_executable_properties_support = true;""",
        "pipeline_executable_properties_support",
    )

    # 4. On Android, use balanced Vulkan compute queue priority (0.5 vs desktop 1.0) so
    #    Adreno/Mali KGSL clocks stay boosted for inference while SurfaceFlinger retains priority.
    source = replace_exact(
        source,
        """        const float priorities[] = { 1.0f, 1.0f };""",
        """#ifdef __ANDROID__
        const float priorities[] = { 0.5f, 0.5f };
#else
        const float priorities[] = { 1.0f, 1.0f };
#endif""",
        "android queue priorities",
    )

    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(source, encoding="utf-8")
    print(f"Patched Adreno-safe Vulkan backend -> {args.output}")


if __name__ == "__main__":
    main()
