package com.sal7one.heartheditor

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.hearth.core.ai.models.UnlimitedSvgComputeMode
import dev.hearth.core.ai.models.UnlimitedSvgLocalModel
import dev.hearth.core.ai.models.UnlimitedSvgQuantProfile
import dev.hearth.core.model.AppLanguage
import dev.hearth.core.ui.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun UnlimitedSvgSettingsCard(
    language: AppLanguage,
    credentials: WorkshopProviderCredentials,
    client: UnlimitedSvgClient,
) {
    fun tr(en: String, ar: String, zh: String) = aiText(language, en, ar, zh)
    val context = LocalContext.current
    val config by credentials.unlimitedSvg.collectAsState()
    val localState by UnlimitedSvgLocalStore.state.collectAsState()

    LaunchedEffect(Unit) { UnlimitedSvgLocalStore.refresh(context) }

    var editingRemote by remember { mutableStateOf(!config.remoteConfigured) }
    var baseUrl by remember(config.baseUrl) { mutableStateOf(config.baseUrl) }
    var modelName by remember(config.model) {
        mutableStateOf(config.model.ifBlank { UnlimitedSvgConfig.DEFAULT_MODEL })
    }
    var apiKeyInput by remember(baseUrl) { mutableStateOf("") }
    var remoteBusy by remember { mutableStateOf(false) }
    var remoteNotice by remember { mutableStateOf<String?>(null) }
    var remoteNoticeError by remember { mutableStateOf(false) }

    var pickedModelUri by rememberSaveable { mutableStateOf<String?>(null) }
    var pickedProjectorUri by rememberSaveable { mutableStateOf<String?>(null) }
    var showCustomImport by rememberSaveable { mutableStateOf(false) }
    var selectedProfileId by rememberSaveable { mutableStateOf(UnlimitedSvgLocalModel.defaultProfile.id) }
    val partial = localState.partialDownload
    LaunchedEffect(partial?.profile?.id) {
        if (partial != null && localState.installed == null) {
            selectedProfileId = partial.profile.id
        }
    }
    val selectedProfile =
        UnlimitedSvgQuantProfile.entries.firstOrNull { it.id == selectedProfileId }
            ?: UnlimitedSvgLocalModel.defaultProfile

    var pendingDownloadProfileId by rememberSaveable { mutableStateOf<String?>(null) }
    var askedNotifPermission by rememberSaveable { mutableStateOf(false) }
    val notifPermission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            val targetId = pendingDownloadProfileId
            pendingDownloadProfileId = null
            val profileToStart =
                UnlimitedSvgQuantProfile.entries.firstOrNull { it.id == targetId } ?: selectedProfile
            UnlimitedSvgLocalStore.startDownloadPinned(context, profileToStart) {
                credentials.setUnlimitedSvgMode(UnlimitedSvgBackendMode.LOCAL_JNI)
            }
        }

    fun triggerPinnedDownload(profile: UnlimitedSvgQuantProfile) {
        if (Build.VERSION.SDK_INT >= 33 &&
            !askedNotifPermission &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            askedNotifPermission = true
            pendingDownloadProfileId = profile.id
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            UnlimitedSvgLocalStore.startDownloadPinned(context, profile) {
                credentials.setUnlimitedSvgMode(UnlimitedSvgBackendMode.LOCAL_JNI)
            }
        }
    }

    val pickModel =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) pickedModelUri = uri.toString()
        }
    val pickProjector =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) pickedProjectorUri = uri.toString()
        }

    val scope = rememberCoroutineScope()

    fun runRemote(action: suspend () -> String) {
        if (remoteBusy) return
        remoteBusy = true
        remoteNotice = null
        remoteNoticeError = false
        scope.launch {
            try {
                remoteNotice = action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                remoteNoticeError = true
                remoteNotice =
                    e.message?.take(220)
                        ?: tr(
                            "Couldn't update Unlimited-SVG settings.",
                            "تعذّر تحديث إعدادات Unlimited-SVG.",
                            "无法更新 Unlimited-SVG 设置。",
                        )
            } finally {
                remoteBusy = false
            }
        }
    }

    Column(
        Modifier.fillMaxWidth()
            .background(HearthColors.surface2, HearthShapes.field)
            .padding(12.dp)
            .hearthTag("settings.unlimited_svg"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            tr(
                "Unlimited-SVG (On-Device GPU + ARM64 JNI)",
                "Unlimited-SVG (محلي عبر GPU و ARM64 JNI)",
                "Unlimited-SVG（端侧 GPU + ARM64 JNI）",
            ),
            color = HearthColors.textPrimary,
            style = HearthType.title,
        )
        Text(
            tr(
                "Runs baidu/Unlimited-SVG directly on this phone inside llama.cpp + libmtmd JNI with premade Vision Q8_0, Adreno OpenCL, UI-safe Vulkan 1.4, and ARM64 KleidiAI.",
                "يشغّل baidu/Unlimited-SVG مباشرة على هاتفك عبر llama.cpp JNI مع محرك رؤية Q8_0 جاهز و Adreno OpenCL و Vulkan 1.4 و ARM64 KleidiAI دون خادم.",
                "通过 llama.cpp + libmtmd JNI 在手机本地运行 baidu/Unlimited-SVG，内置预量化 Q8_0 视觉模型，支持 Adreno OpenCL、界面友好 Vulkan 1.4 与 ARM64 KleidiAI。",
            ),
            color = HearthColors.textSecondary,
            style = HearthType.caption,
        )

        // Mode switch: On-Device JNI (primary) vs Remote vLLM (optional)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            HearthChip(
                tr("On-Device JNI", "محلي على الجهاز (JNI)", "端侧 JNI"),
                selected = config.mode == UnlimitedSvgBackendMode.LOCAL_JNI,
                onClick = { credentials.setUnlimitedSvgMode(UnlimitedSvgBackendMode.LOCAL_JNI) },
            )
            HearthChip(
                tr("Remote vLLM (Optional)", "خادم vLLM (اختياري)", "远程 vLLM（可选）"),
                selected = config.mode == UnlimitedSvgBackendMode.REMOTE_VLLM,
                onClick = { credentials.setUnlimitedSvgMode(UnlimitedSvgBackendMode.REMOTE_VLLM) },
            )
        }

        if (config.mode == UnlimitedSvgBackendMode.LOCAL_JNI) {
            val installed = localState.installed
            val runtimeOk = localState.runtimeAvailable
            val controlsEnabled = !localState.busy
            val diag = localState.diagnostics
            val projInfo = localState.projectorInfo

            Text(
                when {
                    !runtimeOk ->
                        localState.runtimeReason
                            ?: tr(
                                "This device lacks 64-bit ARM64 JNI support.",
                                "لا يدعم هذا الجهاز معمارية ARM64 المطلوبة لـ JNI.",
                                "此设备不支持 64 位 ARM64 JNI 运行时。",
                            )
                    installed != null -> {
                        val sizeGb = String.format("%.2f", installed.totalBytes / 1_000_000_000.0)
                        val projMb = installed.projectorBytes / 1_000_000L
                        val dtype = projInfo?.dominantDtype ?: if (installed.projectorOptimizedQ8) "Q8_0" else "F16"
                        tr(
                            "Ready · ${installed.shortModelLabel} + Vision $dtype ($projMb MB) · Total $sizeGb GB",
                            "جاهز · ${installed.shortModelLabel} + الرؤية $dtype ($projMb م.ب) · الإجمالي $sizeGb ج.ب",
                            "已就绪 · ${installed.shortModelLabel} + 视觉 $dtype（$projMb MB）· 共 $sizeGb GB",
                        )
                    }
                    else ->
                        tr(
                            "Native GPU + ARM64 runtime ready · Download a quant profile or import local GGUF files.",
                            "المحرك الأصلي GPU + ARM64 جاهز · نزّل ملف تكميم أو استورد ملفات GGUF محلية.",
                            "原生 GPU + ARM64 运行时就绪 · 选择量化版本下载或导入本地 GGUF 文件。",
                        )
                },
                style = HearthType.label,
                color =
                    when {
                        !runtimeOk -> HearthColors.warning
                        installed != null -> HearthColors.textPrimary
                        else -> HearthColors.textSecondary
                    },
            )

            // Live CPU + GPU hardware readout
            if (diag != null) {
                val accel =
                    buildList {
                        if (diag.kleidiai) add("KleidiAI")
                        if (diag.repack) add("Repack")
                    }.joinToString("+")
                val ramPart =
                    if (diag.memAvailableMiB > 0) {
                        " · ${String.format("%.1f", diag.memAvailableMiB / 1024.0)} GB free"
                    } else ""
                val corePart =
                    if (diag.recommendedVisionThreads != diag.recommendedThreads) {
                        "${diag.recommendedThreads}T decode / ${diag.recommendedVisionThreads}T vision (${diag.totalCores} cores)"
                    } else {
                        "${diag.recommendedThreads}/${diag.totalCores} Big cores"
                    }
                Text(
                    "CPU: ${diag.shortVariantLabel} (${diag.armIsa}) · $accel · $corePart$ramPart",
                    style = HearthType.caption,
                    color = HearthColors.textSecondary,
                )
                val gpuParts =
                    buildList {
                        if (diag.vulkanAvailable) {
                            add("Vulkan: ${diag.vulkanDevice.ifBlank { "Ready" }}")
                        } else if (diag.vulkanCompiled) {
                            add("Vulkan: unavailable")
                        }
                        if (diag.openclAvailable) {
                            add("OpenCL: ${diag.openclDevice.ifBlank { "Adreno" }}")
                        } else if (diag.openclCompiled) {
                            add("OpenCL: Adreno only")
                        }
                    }
                if (gpuParts.isNotEmpty()) {
                    Text(
                        gpuParts.joinToString(" · "),
                        style = HearthType.caption,
                        color = HearthColors.textSecondary,
                    )
                }
            }

            // Compute Accelerator selector (Auto Smart, CPU Multi-ISA, Adreno OpenCL, Vulkan GPU)
            val displayedMode =
                if (config.computeMode == UnlimitedSvgComputeMode.VULKAN_HYBRID) {
                    UnlimitedSvgComputeMode.AUTO
                } else {
                    config.computeMode
                }
            LaunchedEffect(config.computeMode) {
                if (config.computeMode == UnlimitedSvgComputeMode.VULKAN_HYBRID) {
                    credentials.setUnlimitedSvgComputeMode(UnlimitedSvgComputeMode.AUTO)
                }
            }
            Text(
                tr("Accelerator", "المسرّع الحسابي", "计算加速引擎"),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                UnlimitedSvgComputeMode.selectableModes.forEach { mode ->
                    HearthChip(
                        mode.shortLabel,
                        selected = displayedMode == mode,
                        onClick = { credentials.setUnlimitedSvgComputeMode(mode) },
                    )
                }
            }
            Text(
                displayedMode.detail,
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )

            if (localState.gpuCrashGuardActive) {
                Row(
                    Modifier.fillMaxWidth()
                        .background(HearthColors.surface1, HearthShapes.field)
                        .padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        tr(
                            "Auto mode is currently protecting your phone with safe ARM64 CPU after an interrupted GPU run.",
                            "وضع التلقائي يحمي هاتفك حاليًا بمعالج ARM64 الآمن بعد توقف غير متوقع في GPU.",
                            "检测到上次 GPU 运行中断，自动模式当前已切换为安全 ARM64 CPU 保护。",
                        ),
                        Modifier.weight(1f),
                        style = HearthType.caption,
                        color = HearthColors.warning,
                    )
                    HearthButton(
                        tr("Reset", "إعادة ضبط", "重置"),
                        { UnlimitedSvgLocalStore.resetGpuCrashGuard(context) },
                        variant = HearthButtonVariant.Quiet,
                        compact = true,
                    )
                }
            }

            // Mobile vision encoding quality selector
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HearthChip(
                    tr("Fast · 640 px (1-Pass)", "سريع · ٦٤٠ بكسل (مرور واحد)", "快速 · 640 px（单通道）"),
                    selected = config.visionQuality == UnlimitedSvgVisionQuality.FAST_640,
                    onClick = {
                        credentials.setUnlimitedSvgVisionQuality(UnlimitedSvgVisionQuality.FAST_640)
                    },
                )
                HearthChip(
                    tr("Detail · 1280 px (2×2)", "تفاصيل عالية · ١٢٨٠ بكسل", "高精度 · 1280 px（2×2）"),
                    selected = config.visionQuality == UnlimitedSvgVisionQuality.DETAIL_1280,
                    onClick = {
                        credentials.setUnlimitedSvgVisionQuality(
                            UnlimitedSvgVisionQuality.DETAIL_1280
                        )
                    },
                )
            }

            // Live progress bar for Download / Import / Quantize / Verify / Benchmark
            localState.busyVerb?.let { verb ->
                val doneMb = localState.doneBytes / 1_000_000L
                val totalMb = localState.totalBytes / 1_000_000L
                val rateAndEta =
                    ModelTransferEnvironment.formatRateAndEta(
                        localState.doneBytes,
                        localState.totalBytes,
                        localState.speedBytesPerSec,
                    )
                val label =
                    when {
                        localState.cancelling ->
                            if (verb == "Downloading" || verb == "Updating Vision") tr("Pausing & saving progress…", "جارٍ الإيقاف المؤقت وحفظ التقدم…", "正在暂停并保存进度…")
                            else tr("Cancelling…", "جارٍ الإلغاء…", "正在取消…")
                        !localState.statusNote.isNullOrBlank() -> localState.statusNote!!
                        verb == "Updating Vision" ->
                            tr("Downloading premade Vision Q8_0 (460 MB)…", "جارٍ تنزيل محرك الرؤية الجاهز Q8_0 (460 م.ب)…", "正在下载预量化 Q8_0 视觉模型（460 MB）…")
                        verb == "Benchmarking" ->
                            tr("Running 3-stage GPU/CPU benchmark…", "جارٍ تشغيل اختبار الأداء…", "正在运行端侧 GPU/CPU 基准测试…")
                        verb == "Loading JNI" ->
                            tr("Testing GPU/CPU JNI & vision projector…", "جارٍ اختبار تحميل JNI ومحرك الرؤية…", "正在测试 GPU/CPU JNI 与视觉投影器…")
                        verb == "Verifying" ->
                            tr("Verifying SHA-256…", "جارٍ التحقق من SHA-256…", "正在校验 SHA-256…")
                        verb == "Importing" ->
                            tr("Importing GGUF files…", "جارٍ استيراد ملفات GGUF…", "正在导入 GGUF 文件…")
                        verb == "Removing" ->
                            tr("Removing model files…", "جارٍ حذف ملفات النموذج…", "正在删除模型文件…")
                        else ->
                            tr("Downloading in background (safe to leave app)…", "جارٍ التنزيل في الخلفية (يمكنك مغادرة التطبيق)…", "后台下载中（可切换应用）…")
                    }
                val detail =
                    when {
                        localState.progressPercent != null && totalMb > 0 -> {
                            val ratePart = if (rateAndEta.isNotEmpty()) " · $rateAndEta" else ""
                            "${localState.progressPercent}% · $doneMb / $totalMb MB$ratePart"
                        }
                        localState.progressPercent != null -> "${localState.progressPercent}%"
                        doneMb > 0 -> "$doneMb MB"
                        else -> verb
                    }
                HearthProgress(
                    label,
                    if (!localState.statusNote.isNullOrBlank()) null else localState.progressPercent?.div(100f),
                    detail,
                )
                if (verb == "Downloading" || verb == "Updating Vision" || verb == "Importing") {
                    HearthButton(
                        if (verb == "Downloading" || verb == "Updating Vision") tr("Pause (keep progress)", "إيقاف مؤقت (حفظ التقدم)", "暂停（保留进度）")
                        else tr("Cancel", "إلغاء", "取消"),
                        { UnlimitedSvgLocalStore.cancelActive() },
                        variant = HearthButtonVariant.Quiet,
                        enabled = !localState.cancelling,
                        compact = true,
                    )
                }
            }

            if (installed == null) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    UnlimitedSvgQuantProfile.entries.forEach { profile ->
                        val gb = String.format("%.2f", profile.totalBytesWithProjector / 1_000_000_000.0)
                        HearthChip(
                            "${profile.shortLabel} ($gb GB)",
                            selected = selectedProfile == profile,
                            onClick = { selectedProfileId = profile.id },
                        )
                    }
                }
                Text(
                    "${selectedProfile.modelName} + ${UnlimitedSvgLocalModel.projectorName} · ${selectedProfile.kernelNote}",
                    style = HearthType.caption,
                    color = HearthColors.textSecondary,
                )
                val matchingPartial = partial?.takeIf { it.profile == selectedProfile }
                val dlGb = String.format("%.2f", selectedProfile.totalBytesWithProjector / 1_000_000_000.0)
                if (matchingPartial != null) {
                    val savedMb = matchingPartial.downloadedBytes / 1_000_000L
                    val totalMb = matchingPartial.totalBytes / 1_000_000L
                    Text(
                        tr(
                            "Saved partial download: ${matchingPartial.percent}% ($savedMb / $totalMb MB) · resumes where it left off.",
                            "تقدم تنزيل محفوظ: ${matchingPartial.percent}% ($savedMb / $totalMb م.ب) · يستأنف من حيث توقف.",
                            "已保存断点进度：${matchingPartial.percent}%（$savedMb / $totalMb MB）· 支持断点续传。",
                        ),
                        style = HearthType.caption,
                        color = HearthColors.textPrimary,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HearthButton(
                            tr(
                                "Resume ${selectedProfile.shortLabel} (${matchingPartial.percent}%)",
                                "استئناف ${selectedProfile.shortLabel} (${matchingPartial.percent}%)",
                                "继续下载 ${selectedProfile.shortLabel}（${matchingPartial.percent}%）",
                            ),
                            { triggerPinnedDownload(selectedProfile) },
                            Modifier.weight(1f).hearthTag("settings.unlimited_svg.download"),
                            enabled = controlsEnabled && runtimeOk,
                            compact = true,
                        )
                        HearthButton(
                            tr("Discard", "مسح", "清除"),
                            { UnlimitedSvgLocalStore.discardPartialDownload(context) },
                            variant = HearthButtonVariant.Quiet,
                            enabled = controlsEnabled,
                            compact = true,
                        )
                    }
                } else {
                    HearthButton(
                        tr(
                            "Download ${selectedProfile.shortLabel} + mmproj ($dlGb GB)",
                            "تنزيل ${selectedProfile.shortLabel} + mmproj ($dlGb ج.ب)",
                            "下载 ${selectedProfile.shortLabel} + mmproj（$dlGb GB）",
                        ),
                        { triggerPinnedDownload(selectedProfile) },
                        Modifier.fillMaxWidth().hearthTag("settings.unlimited_svg.download"),
                        enabled = controlsEnabled && runtimeOk,
                        compact = true,
                    )
                }
            } else {
                // For existing users who downloaded the older 825 MB F16 projector: 1-tap swap to
                // the premade, libmtmd-verified 460 MB Q8_0 projector without re-downloading the LLM.
                val hasLegacyF16 =
                    (projInfo != null && !projInfo.alreadyOptimized && projInfo.quantizableF16Tensors > 0) ||
                        (projInfo == null && installed.isProjectorQuantizableF16)
                if (hasLegacyF16) {
                    val q8Mb = UnlimitedSvgLocalModel.projectorBytes / 1_000_000L
                    HearthButton(
                        tr(
                            "Switch to Premade Vision Q8_0 ($q8Mb MB · saves ~365 MB)",
                            "التبديل إلى رؤية Q8_0 الجاهزة ($q8Mb م.ب · يوفّر ~365 م.ب)",
                            "切换预量化 Q8_0 视觉模型（$q8Mb MB · 省约 365 MB）",
                        ),
                        { UnlimitedSvgLocalStore.startDownloadPremadeVisionQ8(context) },
                        Modifier.fillMaxWidth().hearthTag("settings.unlimited_svg.upgrade_q8"),
                        variant = HearthButtonVariant.Secondary,
                        enabled = controlsEnabled && runtimeOk,
                        compact = true,
                    )
                }

                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    HearthButton(
                        tr("Run Benchmark", "اختبار السرعة", "运行测速"),
                        { UnlimitedSvgLocalStore.startBenchmark(context, config.computeMode) },
                        Modifier.hearthTag("settings.unlimited_svg.benchmark"),
                        enabled = controlsEnabled && runtimeOk,
                        compact = true,
                    )
                    HearthButton(
                        tr("Verify JNI", "تحقق JNI", "校验 JNI"),
                        { UnlimitedSvgLocalStore.startVerifyAndTestLoad(context, config.computeMode) },
                        Modifier.hearthTag("settings.unlimited_svg.verify_jni"),
                        variant = HearthButtonVariant.Secondary,
                        enabled = controlsEnabled && runtimeOk,
                        compact = true,
                    )
                    HearthButton(
                        tr("Replace", "استبدال", "替换"),
                        { showCustomImport = !showCustomImport },
                        variant = HearthButtonVariant.Quiet,
                        enabled = controlsEnabled,
                        compact = true,
                    )
                    HearthButton(
                        tr("Delete", "حذف", "删除"),
                        { UnlimitedSvgLocalStore.removeModel(context) },
                        variant = HearthButtonVariant.Quiet,
                        enabled = controlsEnabled,
                        compact = true,
                    )
                }

                // Compact live benchmark card
                localState.lastBenchmark?.let { b ->
                    Column(
                        Modifier.fillMaxWidth()
                            .background(HearthColors.surface1, HearthShapes.field)
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        val gpuTag =
                            if (b.gpuDevice.isNotBlank() && (b.backend != "CPU" || b.visionBackend.contains("GPU", ignoreCase = true))) {
                                " · ${b.gpuDevice}"
                            } else ""
                        Text(
                            "${b.shortBackendLabel}$gpuTag",
                            style = HearthType.label,
                            color = HearthColors.textPrimary,
                        )
                        val visMs = if (b.visionOnlyMs > 1.0) b.visionOnlyMs else b.visionEncodeMs
                        val visSec = String.format("%.2f", visMs / 1000.0)
                        val prePart =
                            if (b.llmPrefillTokPerSec > 0.5) {
                                "Prefill ${String.format("%.0f", b.llmPrefillTokPerSec)} tok/s"
                            } else {
                                "${String.format("%.1f", b.prefillTokPerSec)} tok/s"
                            }
                        val decTps = String.format("%.1f", b.decodeTokPerSec)
                        Text(
                            "Vision (${b.visionBackend}, ${b.projectorDtype}): ${visSec}s · $prePart · MoE Decode: $decTps tok/s",
                            style = HearthType.caption,
                            color = HearthColors.textPrimary,
                        )
                        val memPart =
                            if (b.backend != "CPU") {
                                val pctPart =
                                    if (b.gpuOffloadPct > 0.5) " · ${b.gpuOffloadPct.toInt()}% GPU" else ""
                                "Layers ${b.layersOffloaded}/${b.layersTotal}$pctPart (${b.gpuModelMiB.toInt()} MiB GPU · ${b.cpuModelMiB.toInt()} MiB CPU)"
                            } else if (b.visionBackend.contains("GPU", ignoreCase = true)) {
                                "Vision: ${b.visionBackend} (auto-freed) · MoE LLM: CPU ${b.armIsa} · KleidiAI=${if (b.kleidiai) "ON" else "OFF"}"
                            } else {
                                "CPU ${b.armIsa} · KleidiAI=${if (b.kleidiai) "ON" else "OFF"}"
                            }
                        Text(
                            memPart,
                            style = HearthType.caption,
                            color = HearthColors.textSecondary,
                        )
                        if (b.planReason.isNotBlank()) {
                            Text(
                                b.planReason,
                                style = HearthType.caption,
                                color = HearthColors.textSecondary,
                            )
                        }
                    }
                }
            }

            if (installed == null || showCustomImport) {
                Text(
                    tr(
                        "Or import any Unlimited-SVG GGUF (IQ4_XS / Q4_K_M / Q5_K_M / Q8_0) + deepseekocr mmproj.gguf from device storage:",
                        "أو استورد أي ملف Unlimited-SVG GGUF مع ملف الرؤية mmproj.gguf (بصيغة deepseekocr) من ذاكرة الجهاز:",
                        "或从设备存储导入任意 Unlimited-SVG GGUF（IQ4_XS / Q4_K_M / Q5_K_M / Q8_0）+ deepseekocr mmproj.gguf：",
                    ),
                    style = HearthType.caption,
                    color = HearthColors.textSecondary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    HearthButton(
                        if (pickedModelUri == null) tr("Choose .gguf model", "اختر ملف النموذج .gguf", "选择 .gguf 模型")
                        else tr("Model selected ✓", "تم اختيار النموذج ✓", "已选择模型 ✓"),
                        { pickModel.launch(arrayOf("*/*")) },
                        Modifier.weight(1f),
                        variant = HearthButtonVariant.Quiet,
                        enabled = controlsEnabled,
                        compact = true,
                    )
                    HearthButton(
                        if (pickedProjectorUri == null) tr("Choose mmproj.gguf", "اختر ملف الرؤية mmproj", "选择 mmproj.gguf")
                        else tr("mmproj selected ✓", "تم اختيار الرؤية ✓", "已选择 mmproj ✓"),
                        { pickProjector.launch(arrayOf("*/*")) },
                        Modifier.weight(1f),
                        variant = HearthButtonVariant.Quiet,
                        enabled = controlsEnabled,
                        compact = true,
                    )
                }
                if (pickedModelUri != null && pickedProjectorUri != null) {
                    HearthButton(
                        tr("Import GGUF + mmproj into JNI storage", "استيراد الملفين لتشغيل JNI", "导入 GGUF + mmproj 到 JNI 存储"),
                        {
                            val mUri = Uri.parse(requireNotNull(pickedModelUri))
                            val pUri = Uri.parse(requireNotNull(pickedProjectorUri))
                            UnlimitedSvgLocalStore.startImportDocuments(context, mUri, pUri) {
                                credentials.setUnlimitedSvgMode(UnlimitedSvgBackendMode.LOCAL_JNI)
                            }
                            pickedModelUri = null
                            pickedProjectorUri = null
                            showCustomImport = false
                        },
                        Modifier.fillMaxWidth(),
                        variant = HearthButtonVariant.Secondary,
                        enabled = controlsEnabled && pickedModelUri != pickedProjectorUri,
                        compact = true,
                    )
                }
            }

            localState.message?.let { msg ->
                Text(
                    msg,
                    style = HearthType.caption,
                    color = if (localState.failed) HearthColors.warning else HearthColors.textPrimary,
                )
            }
            Text(
                tr(
                    "Premade Vision Q8_0 (GPU-accelerated) · Adreno OpenCL Full MoE + Flash Attn (.clbin cached) · Vulkan 1.4 (512 MiB / 64-node) · KV Vision Prefix Reuse · ARM64 Multi-ISA + KleidiAI v1.24.",
                    "محرك رؤية Q8_0 جاهز ومُسرّع بالـ GPU · Adreno OpenCL الكامل لـ MoE · Vulkan 1.4 محسّن · إعادة استخدام رؤية KV · ARM64 Multi-ISA + KleidiAI.",
                    "预量化 Q8_0 视觉 GPU 加速 · Adreno OpenCL 全量 MoE 与 Flash Attn（.clbin 缓存）· Vulkan 1.4 · KV 视觉前缀复用 · ARM64 多 ISA + KleidiAI v1.24。",
                ),
                style = HearthType.caption,
                color = HearthColors.textSecondary,
            )
        } else {
            // Optional Remote vLLM GPU Server configuration
            if (config.remoteConfigured && !editingRemote) {
                Text(
                    "${config.hostLabel} · ${config.model}" +
                        if (config.hasApiKey) tr(" · Key saved", " · المفتاح محفوظ", " · 已保存密钥") else "",
                    style = HearthType.label,
                    color = HearthColors.textPrimary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    HearthButton(
                        tr("Test connection", "اختبار الاتصال", "测试连接"),
                        {
                            runRemote {
                                val health = client.testConnection()
                                val count = health.models.size
                                if (health.matchedModel) {
                                    tr(
                                        "Connected in ${health.latencyMs} ms · ${config.model} ready.",
                                        "تم الاتصال خلال ${health.latencyMs} مللي ثانية · ${config.model} جاهز.",
                                        "连接成功（${health.latencyMs} ms）· ${config.model} 已就绪。",
                                    )
                                } else {
                                    tr(
                                        "Server reachable (${health.latencyMs} ms, $count models), but '${config.model}' wasn't listed: ${health.models.take(3).joinToString()}",
                                        "الخادم متاح (${health.latencyMs} مللي ثانية)، لكن '${config.model}' غير مدرج: ${health.models.take(3).joinToString()}",
                                        "服务器可连接（${health.latencyMs} ms），但未列出 '${config.model}'：${health.models.take(3).joinToString()}",
                                    )
                                }
                            }
                        },
                        enabled = !remoteBusy,
                        compact = true,
                    )
                    HearthButton(
                        tr("Edit", "تعديل", "编辑"),
                        {
                            baseUrl = config.baseUrl
                            modelName = config.model
                            apiKeyInput = ""
                            editingRemote = true
                        },
                        variant = HearthButtonVariant.Secondary,
                        enabled = !remoteBusy,
                        compact = true,
                    )
                    HearthButton(
                        tr("Remove", "إزالة", "移除"),
                        {
                            runRemote {
                                credentials.removeUnlimitedSvg()
                                baseUrl = ""
                                modelName = UnlimitedSvgConfig.DEFAULT_MODEL
                                apiKeyInput = ""
                                editingRemote = true
                                tr(
                                    "Remote vLLM server removed.",
                                    "تمت إزالة خادم vLLM البعيد.",
                                    "已移除远程 vLLM 服务器。",
                                )
                            }
                        },
                        variant = HearthButtonVariant.Quiet,
                        enabled = !remoteBusy,
                        compact = true,
                    )
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    HearthChip(
                        tr("Local vLLM :10000", "خادم vLLM محلي :10000", "本地 vLLM :10000"),
                        selected = baseUrl == UnlimitedSvgConfig.LOCAL_VLLM_PRESET,
                        onClick = {
                            baseUrl = UnlimitedSvgConfig.LOCAL_VLLM_PRESET
                            if (modelName.isBlank()) modelName = UnlimitedSvgConfig.DEFAULT_MODEL
                        },
                    )
                    HearthChip(
                        tr("LAN template", "قالب الشبكة", "局域网模板"),
                        selected = baseUrl.startsWith("http://192.168."),
                        onClick = {
                            baseUrl = "http://192.168.1.100:10000/v1"
                            if (modelName.isBlank()) modelName = UnlimitedSvgConfig.DEFAULT_MODEL
                        },
                    )
                }
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it.take(256) },
                    modifier = Modifier.fillMaxWidth().hearthTag("settings.unlimited_svg.url"),
                    label = { Text(tr("Server base URL (ends with /v1)", "عنوان الخادم (ينتهي بـ /v1)", "服务器地址（以 /v1 结尾）")) },
                    placeholder = { Text("http://192.168.1.100:10000/v1") },
                    singleLine = true,
                    enabled = !remoteBusy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    shape = HearthShapes.field,
                )
                OutlinedTextField(
                    value = modelName,
                    onValueChange = { modelName = it.take(128) },
                    modifier = Modifier.fillMaxWidth().hearthTag("settings.unlimited_svg.model"),
                    label = { Text(tr("Served model name", "اسم النموذج", "模型名称")) },
                    placeholder = { Text(UnlimitedSvgConfig.DEFAULT_MODEL) },
                    singleLine = true,
                    enabled = !remoteBusy,
                    shape = HearthShapes.field,
                )
                RemoteServerNotice(language, baseUrl, config.baseUrl, config.hasApiKey)
                OutlinedTextField(
                    value = apiKeyInput,
                    onValueChange = { apiKeyInput = it.take(256) },
                    modifier = Modifier.fillMaxWidth().hearthTag("settings.unlimited_svg.key"),
                    label = {
                        Text(
                            if (config.hasApiKey && canReuseServerKey(config.baseUrl, baseUrl.trim().trimEnd('/')))
                                tr("API key (optional · leave blank to keep saved)", "مفتاح API (اختياري · اتركه فارغًا للإبقاء على المحفوظ)", "API 密钥（可选 · 留空保持已保存）")
                            else
                                tr("API key (optional for local vLLM)", "مفتاح API (اختياري لخادم vLLM المحلي)", "API 密钥（本地 vLLM 可选）")
                        )
                    },
                    singleLine = true,
                    enabled = !remoteBusy,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    shape = HearthShapes.field,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    HearthButton(
                        tr("Save & Test", "حفظ واختبار", "保存并测试"),
                        {
                            runRemote {
                                val keyToSave = if (apiKeyInput.isNotBlank()) apiKeyInput else null
                                credentials.saveUnlimitedSvg(baseUrl, modelName, keyToSave)
                                apiKeyInput = ""
                                editingRemote = false
                                val health = client.testConnection()
                                tr(
                                    "Saved & connected in ${health.latencyMs} ms.",
                                    "تم الحفظ والاتصال خلال ${health.latencyMs} مللي ثانية.",
                                    "已保存并连接（${health.latencyMs} ms）。",
                                )
                            }
                        },
                        enabled = baseUrl.isNotBlank() && !remoteBusy,
                        compact = true,
                    )
                    HearthButton(
                        tr("Save only", "حفظ فقط", "仅保存"),
                        {
                            runRemote {
                                val keyToSave = if (apiKeyInput.isNotBlank()) apiKeyInput else null
                                credentials.saveUnlimitedSvg(baseUrl, modelName, keyToSave)
                                apiKeyInput = ""
                                editingRemote = false
                                tr(
                                    "Remote Unlimited-SVG server saved.",
                                    "تم حفظ خادم Unlimited-SVG البعيد.",
                                    "已保存远程 Unlimited-SVG 服务器。",
                                )
                            }
                        },
                        variant = HearthButtonVariant.Secondary,
                        enabled = baseUrl.isNotBlank() && !remoteBusy,
                        compact = true,
                    )
                    if (config.remoteConfigured) {
                        HearthButton(
                            tr("Cancel", "إلغاء", "取消"),
                            {
                                baseUrl = config.baseUrl
                                modelName = config.model
                                apiKeyInput = ""
                                editingRemote = false
                            },
                            variant = HearthButtonVariant.Quiet,
                            enabled = !remoteBusy,
                            compact = true,
                        )
                    }
                }
            }
            remoteNotice?.let { msg ->
                Text(
                    msg,
                    style = HearthType.caption,
                    color = if (remoteNoticeError) HearthColors.warning else HearthColors.textPrimary,
                )
            }
        }
    }
}
