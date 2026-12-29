package dev.hearth.core.ai.models

import java.io.File

/**
 * Compute accelerator policy shared across Hearth's on-device ARM64 JNI runtime.
 * Wire IDs must match C++ `hearth::ai::ComputeMode` in `common/gpu_policy.h`.
 */
enum class UnlimitedSvgComputeMode(
    val wireId: Int,
    val shortLabel: String,
    val detail: String,
) {
    AUTO(
        wireId = 0,
        shortLabel = "Auto (Smart)",
        detail = "Adreno 8xx Full OpenCL GPU + GPU Vision when RAM fits; else GPU Vision + 40+ tok/s ARM64 CPU MoE",
    ),
    VULKAN_FULL(
        wireId = 1,
        shortLabel = "Vulkan GPU",
        detail = "Vulkan 1.4 Full GPU + GPU Vision (512 MiB blocks, 64-node batches, OpSDot; falls to CPU if RAM is tight)",
    ),
    VULKAN_HYBRID(
        wireId = 2,
        shortLabel = "Vulkan Hybrid MoE",
        detail = "Legacy split mode (dense layers + vision on Vulkan GPU; routed MoE experts on ARM64 CPU)",
    ),
    OPENCL_ADRENO(
        wireId = 3,
        shortLabel = "Adreno OpenCL",
        detail = "Adreno OpenCL Full MoE + Flash Attn + GPU Vision (.clbin cache; E17 quirks unlocked)",
    ),
    CPU_ONLY(
        wireId = 4,
        shortLabel = "CPU Multi-ISA",
        detail = "ARMv8.6/v9.2 + Arm KleidiAI + Repack (zero GPU driver touch)",
    );

    companion object {
        val selectableModes: List<UnlimitedSvgComputeMode> =
            listOf(AUTO, CPU_ONLY, OPENCL_ADRENO, VULKAN_FULL)

        fun fromNameOrDefault(raw: String?): UnlimitedSvgComputeMode =
            entries.firstOrNull { it.name == raw } ?: AUTO
    }
}

/**
 * Selectable MIT-licensed `baidu/Unlimited-SVG` GGUF quantization profiles tuned for ARM64 CPU
 * (`GGML_CPU_REPACK` + Arm KleidiAI v1.24.0 + `i8mm`/`SME`) and Mobile GPU (Vulkan 1.4 / Adreno OpenCL):
 *
 * - [Q5_K_M] (Recommended default): 8/8 valid SVGs + full ARM64 repack + Vulkan & Adreno OpenCL DP4A MoE.
 * - [IQ4_XS]: 8/8 valid SVGs at the smallest RAM footprint (1.64 GB LLM) + Vulkan GPU shaders.
 * - [Q8_0]: 8/8 valid SVGs + KleidiAI + Vulkan + Adreno OpenCL Q8_0 for 12-16 GB flagship phones.
 */
enum class UnlimitedSvgQuantProfile(
    val id: String,
    val shortLabel: String,
    val repository: String,
    val revision: String,
    val modelName: String,
    val modelBytes: Long,
    val modelSha256: String,
    val kernelNote: String,
) {
    Q5_K_M(
        id = "q5_k_m",
        shortLabel = "Q5_K_M",
        repository = "Xylolabs/Unlimited-SVG-GGUF",
        revision = "8c07179d6640d0fbd4c38e603d65e4a99ca2d3a2",
        modelName = "Unlimited-SVG-Q5_K_M.gguf",
        modelBytes = 2_219_057_440L,
        modelSha256 = "9f0fac8babd1f08ef6fec50e78f5d7d3d1dbc40f2f38f2de2a354eab5d20cfd9",
        kernelNote = "Vulkan + Adreno DP4A + ARM64 i8mm · 8/8 SVG",
    ),
    IQ4_XS(
        id = "iq4_xs",
        shortLabel = "IQ4_XS",
        repository = "Xylolabs/Unlimited-SVG-GGUF",
        revision = "8c07179d6640d0fbd4c38e603d65e4a99ca2d3a2",
        modelName = "Unlimited-SVG-IQ4_XS.gguf",
        modelBytes = 1_640_745_760L,
        modelSha256 = "3e49d3d8281a114bc556c04a47ab4c2b564b4d727d04b4e4b52f8b81e570e53e",
        kernelNote = "Low RAM + Vulkan · 8/8 SVG",
    ),
    Q8_0(
        id = "q8_0",
        shortLabel = "Q8_0",
        repository = "Xylolabs/Unlimited-SVG-GGUF",
        revision = "8c07179d6640d0fbd4c38e603d65e4a99ca2d3a2",
        modelName = "Unlimited-SVG-Q8_0.gguf",
        modelBytes = 3_125_988_640L,
        modelSha256 = "a47f8708d3c2c3a1f66a028143d87d03d3a0a518e0c79516fe7ed31e66553843",
        kernelNote = "Vulkan + Adreno + KleidiAI · Max Fidelity",
    );

    val modelUrl: String
        get() = "https://huggingface.co/$repository/resolve/$revision/$modelName"

    val totalBytesWithProjector: Long
        get() = modelBytes + UnlimitedSvgLocalModel.projectorBytes
}

object UnlimitedSvgLocalModel {
    val defaultProfile = UnlimitedSvgQuantProfile.Q5_K_M

    val modelRepository: String get() = defaultProfile.repository
    val modelRevision: String get() = defaultProfile.revision
    val modelName: String get() = defaultProfile.modelName
    val modelBytes: Long get() = defaultProfile.modelBytes
    val modelSha256: String get() = defaultProfile.modelSha256
    val modelUrl: String get() = defaultProfile.modelUrl

    const val projectorRepository = "sal7two/hearth-models"
    const val projectorRevision = "unlimited-svg-vision-q8_0-v1"
    const val projectorName = "mmproj-Unlimited-SVG-Q8_0.gguf"
    const val projectorOptimizedName = "mmproj-Unlimited-SVG-Q8_0.gguf"
    const val projectorBytes = 460_046_368L
    const val projectorSha256 = "80889aaf4efd61021b96ba3783537a4b41c9e24fe5841a5705df3f943613dabf"
    const val projectorUrl =
        "https://github.com/$projectorRepository/releases/download/$projectorRevision/$projectorName"

    // Legacy 825 MB F16 projector SHA-256 retained so existing on-device installs still verify cleanly.
    const val legacyF16ProjectorSha256 =
        "e227ad3627b131b3cf6b3a97d15135f30cacd45df3925b377bfbd15d1805f13a"

    val totalBytes: Long get() = defaultProfile.totalBytesWithProjector
    const val license = "MIT"
    const val maxImportBytes = 8_000_000_000L
}

data class UnlimitedSvgInstalledBundle(
    val directory: File,
    val modelFile: File,
    val projectorFile: File,
    val modelDisplayName: String,
    val projectorDisplayName: String,
    val modelBytes: Long,
    val projectorBytes: Long,
    val modelSha256: String,
    val projectorSha256: String,
    val pinned: Boolean,
    val profileId: String? = null,
    val projectorOptimizedQ8: Boolean = false,
) {
    val totalBytes: Long get() = modelBytes + projectorBytes

    val isProjectorQuantizableF16: Boolean
        get() = !projectorOptimizedQ8 && projectorBytes > 560_000_000L

    val shortModelLabel: String
        get() =
            modelDisplayName
                .removeSuffix(".gguf")
                .removePrefix("Unlimited-SVG-")
                .ifBlank { modelDisplayName.removeSuffix(".gguf") }
}
